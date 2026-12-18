// SPDX-License-Identifier: GPL-3.0-or-later
#ifndef _GNU_SOURCE
#define _GNU_SOURCE  // cpu_set_t / sched_setaffinity below
#endif

// The app's end of the display link (kernel/display_link.h): the panel's pictures arrive as
// AHardwareBuffers the GPU drew into, and each becomes the buffer of a layer over the panel's
// view, which SurfaceFlinger composes or scans out as it is. Nothing
// is copied: not into this process, not into a bitmap.
//
// Java (DisplayLink) says what the layer lies on and where; a thread here serves the link.
#include <android/data_space.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <android/surface_control.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <sched.h>
#include <jni.h>
#include <poll.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/resource.h>
#include <sys/syscall.h>
#include <time.h>
#include <sys/un.h>
#include <unistd.h>

#include "../../kernel/display_link.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "iDroid", __VA_ARGS__)

enum { kBuffers = 16 };
struct Buffer {
  uint64_t id;
  AHardwareBuffer* buffer;
  uint32_t width, height;
};

// The layer, held by the surface it lies on and by each transaction whose end is yet to come
// (ASurfaceControl_acquire is Android 12's; this runs from 10).
struct Layer {
  ASurfaceControl* control;
  int holds;  // guarded by g_lock
};

static void layer_drop(struct Layer* layer) {  // g_lock held
  if (--layer->holds) return;
  ASurfaceControl_release(layer->control);
  free(layer);
}

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
// Changing the connection takes g_lock and then g_client_lock. The per-buffer callback only
// takes g_client_lock, since the compositor can also call it during a transaction.
static pthread_mutex_t g_client_lock = PTHREAD_MUTEX_INITIALIZER;
// Guarded by g_lock.
static ANativeWindow* g_window;      // the host window of g_parent (null when g_parent is a SurfaceView's)
static ASurfaceControl* g_parent;    // what the layer lies on
static int g_parent_owned;           // g_parent is ours (a window host layer), not the view's
static struct Layer* g_layer;
static int g_left, g_top, g_width, g_height;  // the panel's rectangle on the surface
static int32_t g_transform = ANATIVEWINDOW_TRANSFORM_IDENTITY;
static int g_shown = 1;                       // the panel is on
static int g_has_surface;                     // Android currently gave us a Surface (even if layer setup failed)
static float g_alpha = 0;                     // how much the layer shows (Java's boot animation is under it)
static int64_t g_frames;                      // frames the host has sent, all told
static int g_client = -1;                     // the host's connection
static uint32_t g_generation;                 // of g_client
static int g_on_screen;                       // a frame of this client's is the layer's buffer
static int g_layer_shown;                     // the layer's buffer has completed its first transaction
                                              // (since the host last hid it)
static int g_hidden;                          // the host hid the layer until its next frame
static uint32_t g_on_screen_seq;
static uint32_t g_frame_width, g_frame_height;  // of the frame on the screen
static int g_size_changed;                     // the frames' size is not the one last told

// [黑边裁剪 / custom] 在显示层去掉第三方 IPA 上下黑边。
// 铁律：不碰客体启动参数、不改 buffer 内容、只改 setGeometry 的 source 矩形。
// 迟滞策略（custom7 修正）：开启要快、撤销要慢——非对称迟滞。
//   开启：检测到可信黑边立即开启裁剪（App 主界面一出现黑边就能铺满，不会糊着黑边）。
//   撤销：检测失败要连续多次才撤销（视频内容变化/深色画面偶发读不到黑边时不跳回）。
//   改值：新黑边高度要连续一致才采纳（避免逐帧抖动把裁剪值跳走）。
// 之前把"开启"也设成连续多次才生效，导致从无黑边的启动图切到有黑边的主界面时裁剪
// 迟迟开不起来——这正是"前1秒全屏、过后黑边"的根因。任何不确定仍退回不裁剪（安全）。
static int g_crop_valid;                 // 当前是否采用裁剪
static int g_crop_top, g_crop_bottom;    // 当前采用的上下黑边像素高度
static uint32_t g_crop_w, g_crop_h;      // 当前裁剪值对应的 buffer 尺寸
static int64_t g_crop_last_ns;           // 上次检测时间
static int g_crop_fail;                  // 连续检测失败次数（达阈值才撤销裁剪）
static int g_crop_hit;                   // 连续读到一致的新黑边次数（达阈值才采纳/开启）
static int g_crop_next_top, g_crop_next_bottom;  // 候选新黑边值
// [custom11] 当前 buffer 的 acquire fence。apply() 在检测前设置，detect_black_bars 内部
// 读像素前等待它 signal —— 否则 GPU 尚未提交完就 mmap/lock，读到的是旧数据/全黑帧，
// 这正是"时好时坏、有时一次都读不到"的根因。apply 在 g_lock 下单线程执行，此变量安全。
static int g_crop_fence = -1;
// [custom11] 诊断：最近一次三条读回路径各自的原始扫描 (t,b)，-1 表示未走到。
static int g_crop_raw_t = -1, g_crop_raw_b = -1;
static int g_crop_fence_waited = 0;
// [custom12] 历史峰值诊断：诊断文件每 0.6s 覆盖一次，用户抓文件时可能已退回桌面（无黑边），
// 单帧值看不到 App 期间的真实检测。这里累计"自启动以来是否/何时读到过黑边"及最大读数，
// 让任意时刻抓文件都能判断 App 期间检测到底有没有工作。
static int g_crop_peak_top = 0, g_crop_peak_bottom = 0;  // 历史最大黑边读数
static int g_crop_ever_bars = 0;    // 是否曾经检测到可信黑边
static long g_crop_bars_count = 0;  // 累计读到黑边的检测次数
static long g_crop_detect_count = 0;  // 累计检测次数

// 保险开关：该文件存在即禁用裁剪（无需重装 APK 即可回退到官方行为）。
#define CROP_DISABLE_FILE "/data/local/tmp/idroid_no_crop"
#define CROP_INTERVAL_NS  600000000LL   // 每 0.6s 检测一次：App 主界面黑边一出现就能快速裁掉
#define CROP_FAIL_LIMIT   5             // 连续 5 次检测失败（约 3s）才撤销裁剪（撤销要慢、防抖）
#define CROP_HIT_LIMIT    2             // 改值时：连续 2 次读到一致新值才采纳（开启已改为即检即开）
#define CROP_SAME_TOL     12            // 黑边高度差 <=12px 视为同一值（容忍逐帧抖动）

// 两次黑边读数是否视为同一值（抗逐帧 ±few px 抖动）。
static int crop_same(int a, int b) {
  int d = a > b ? a - b : b - a;
  return d <= CROP_SAME_TOL;
}

static struct Buffer g_buffers[kBuffers];
static int g_started;
static float g_rate;      // the pictures a second the layer gets at most (0: not said)
static float g_rate_set;  // what the layer was last told
static ASurfaceControl* g_cursor_control;
static AHardwareBuffer* g_cursor_buffer;
static uint32_t g_cursor_img_w, g_cursor_img_h;
static int32_t g_cursor_x, g_cursor_y, g_cursor_w, g_cursor_h;
static uint32_t g_cursor_panel_w, g_cursor_panel_h;
static int g_cursor_visible;

// The layer's frame rate goes with the next transaction where it changed (g_lock held).
// Prefer Android 12's ASurfaceTransaction_setFrameRateWithChangeStrategy so the panel holds
// iOS's rate (e.g. 120 Hz) even when the picture stands still; fall back to Android 11's call.
// The app's DisplayLink, told when the pictures' size changes (the panel lays out by it, and
// under hardware rendering its frames never reach the view's bitmap to say it themselves).
static JavaVM* g_vm;
static jclass g_display_link;
static jmethodID g_on_frame_size;
static jmethodID g_on_layer_shown;

static int32_t transform_for_quarter_turns(int q) {
  switch (q & 3) {
    case 1:
      return ANATIVEWINDOW_TRANSFORM_ROTATE_270;
    case 2:
      return ANATIVEWINDOW_TRANSFORM_ROTATE_180;
    case 3:
      return ANATIVEWINDOW_TRANSFORM_ROTATE_90;
    default:
      return ANATIVEWINDOW_TRANSFORM_IDENTITY;
  }
}

// Android ADPF (API 33+ / 35+): resolved dynamically so this library still loads on Android 10+.
typedef struct APerformanceHintManager APerformanceHintManager;
typedef struct APerformanceHintSession APerformanceHintSession;
static APerformanceHintManager* (*g_hint_mgr)(void);
static APerformanceHintSession* (*g_hint_create)(APerformanceHintManager*, const int32_t*, size_t, int64_t);
static int (*g_hint_update_target)(APerformanceHintSession*, int64_t);
static int (*g_hint_report_work)(APerformanceHintSession*, int64_t);
static APerformanceHintSession* g_hint_session;
static int64_t g_hint_target_ns = 8333333LL;  // 120 Hz default until iOS reports its rate (g_lock)
static int64_t g_hint_applied_ns;             // the target the session was told (listener thread)
static _Atomic float g_display_rate;          // live presented display refresh rate in Hz (0: unset)

static int64_t mono_ns(void) {
  struct timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

static void hint_init_for_tid(int32_t tid) {
  static int looked;
  if (!looked) {
    looked = 1;
    g_hint_mgr = (APerformanceHintManager* (*)(void))dlsym(RTLD_DEFAULT, "APerformanceHint_getManager");
    g_hint_create = (APerformanceHintSession* (*)(APerformanceHintManager*, const int32_t*, size_t, int64_t))
        dlsym(RTLD_DEFAULT, "APerformanceHint_createSession");
    g_hint_update_target = (int (*)(APerformanceHintSession*, int64_t))
        dlsym(RTLD_DEFAULT, "APerformanceHint_updateTargetWorkDuration");
    g_hint_report_work = (int (*)(APerformanceHintSession*, int64_t))
        dlsym(RTLD_DEFAULT, "APerformanceHint_reportActualWorkDuration");
  }
  if (!g_hint_mgr || !g_hint_create || g_hint_session) return;
  APerformanceHintManager* mgr = g_hint_mgr();
  if (!mgr) return;
  int64_t target = g_rate > 10.0f ? (int64_t)(1000000000.0 / g_rate) : g_hint_target_ns;
  g_hint_target_ns = target;
  int64_t initial = display_clamp_period_ns(
      target, display_refresh_period_ns(atomic_load_explicit(&g_display_rate, memory_order_relaxed)));
  g_hint_session = g_hint_create(mgr, &tid, 1, initial);
  if (g_hint_session) {
    g_hint_applied_ns = initial;
    LOGI("display link: ADPF hint session active (target %lld ns)", (long long)initial);
  } else {
    // A rate of -1: the power HAL has no hint sessions, for this process or any other.
    int64_t (*rate)(APerformanceHintManager*) = (int64_t (*)(APerformanceHintManager*))
        dlsym(RTLD_DEFAULT, "APerformanceHint_getPreferredUpdateRateNanos");
    LOGI("display link: ADPF hint session refused (preferred rate %lld ns)", rate ? (long long)rate(mgr) : 0LL);
  }
}

// This revision uses the Android 13+ work-duration session API and omits the
// Android 16 workload-increase hint (APerformanceHint_notifyWorkloadIncrease).
// The layer's frame rate goes with the next transaction where it changed (g_lock held).
// Prefer Android 12's ASurfaceTransaction_setFrameRateWithChangeStrategy so the panel holds
// iOS's rate (e.g. 120 Hz) even when the picture stands still; fall back to Android 11's call.
static void set_rate(ASurfaceTransaction* t) {
  static void (*set_strategy)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t, int8_t);
  static void (*set_compat)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t);
  static int looked;
  if (!looked) {
    looked = 1;
    set_strategy = (void (*)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t, int8_t))
        dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setFrameRateWithChangeStrategy");
    set_compat = (void (*)(ASurfaceTransaction*, ASurfaceControl*, float, int8_t))
        dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setFrameRate");
  }
  if (!g_layer || g_rate == g_rate_set) return;
  if (set_strategy) {
    set_strategy(t, g_layer->control, g_rate, 0 /* ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT */,
                 1 /* ANATIVEWINDOW_CHANGE_FRAME_RATE_ALWAYS */);
    g_rate_set = g_rate;
  } else if (set_compat) {
    set_compat(t, g_layer->control, g_rate, 0 /* ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT */);
    g_rate_set = g_rate;
  }
}

// Returns an errno value on failure. Sending a fence must not block SurfaceFlinger's callback.
static int send_released(int fd, uint32_t seq, int fence) {
  struct DisplayPacket p = {kDisplayReleased, seq, fence >= 0 ? kDisplayReleaseFence : 0, 0, 0};
  struct iovec iov = {&p, sizeof p};
  struct msghdr msg = {.msg_iov = &iov, .msg_iovlen = 1};
  _Alignas(struct cmsghdr) char control[CMSG_SPACE(sizeof(int))] = {0};
  if (fence >= 0) {
    msg.msg_control = control;
    msg.msg_controllen = sizeof control;
    struct cmsghdr* c = CMSG_FIRSTHDR(&msg);
    c->cmsg_level = SOL_SOCKET;
    c->cmsg_type = SCM_RIGHTS;
    c->cmsg_len = CMSG_LEN(sizeof(int));
    memcpy(CMSG_DATA(c), &fence, sizeof fence);
  }
  ssize_t sent;
  do sent = sendmsg(fd, &msg, MSG_NOSIGNAL | MSG_DONTWAIT);
  while (sent < 0 && errno == EINTR);
  if (sent < 0) return errno;
  return sent == (ssize_t)sizeof p ? 0 : EIO;
}

typedef void (*SetBufferWithRelease)(ASurfaceTransaction*, ASurfaceControl*, AHardwareBuffer*, int,
                                     void*, ASurfaceTransaction_OnBufferRelease);

static SetBufferWithRelease buffer_release_api(void) {  // g_lock held
  static SetBufferWithRelease set;
  static int looked;
  if (!looked) {
    looked = 1;
    set = (SetBufferWithRelease)dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setBufferWithRelease");
  }
  return set;
}

static void send_showing(void) {  // g_lock held
  if (g_client < 0) return;
  const uint32_t flags = (!g_layer && !g_has_surface) ? kDisplayShowingHidden : 0u;
  struct DisplayPacket p = {kDisplayShowing, g_layer != NULL, buffer_release_api() != NULL, kDisplayVersion, flags};
  ssize_t sent;
  do sent = send(g_client, &p, sizeof p, MSG_NOSIGNAL | MSG_DONTWAIT);
  while (sent < 0 && errno == EINTR);
  if (sent != (ssize_t)sizeof p) shutdown(g_client, SHUT_RDWR);
}

static struct DisplayRefreshState g_display_state;  // active display refresh selection state (g_client_lock)
static int64_t g_display_sent_ns;                   // last kDisplayRefresh period sent on g_client (g_client_lock)
static int64_t g_frame_times[kDisplayFlowFrames];          // recent frame arrival timestamps (g_client_lock)
static int g_frame_idx;                             // next slot in g_frame_times (g_client_lock)

static int frames_flowing_locked(int64_t now_ns) {  // g_client_lock held
  const int64_t newest = g_frame_times[(g_frame_idx + kDisplayFlowFrames - 1) % kDisplayFlowFrames];
  const int64_t oldest = g_frame_times[g_frame_idx];
  return display_frames_flowing(oldest, newest, now_ns);
}

static void send_display_refresh_locked(void) {  // g_client_lock held
  const int64_t period_ns = display_refresh_period_ns(atomic_load_explicit(&g_display_rate, memory_order_relaxed));
  if (g_client < 0 || period_ns <= 0 || period_ns == g_display_sent_ns) return;
  struct DisplayPacket p = display_make_refresh_packet(period_ns);
  ssize_t sent;
  do sent = send(g_client, &p, sizeof p, MSG_NOSIGNAL | MSG_DONTWAIT);
  while (sent < 0 && errno == EINTR);
  if (sent == (ssize_t)sizeof p) {
    g_display_sent_ns = period_ns;
  } else if (!(sent < 0 && errno == EAGAIN)) {
    shutdown(g_client, SHUT_RDWR);
  }
}

static void send_display_refresh(void) {
  pthread_mutex_lock(&g_client_lock);
  send_display_refresh_locked();
  pthread_mutex_unlock(&g_client_lock);
}

struct FrameRelease {
  uint32_t generation, seq;
  int forward_fence;
  int fence;
};

// The generation check also covers a worker completing after the socket has been replaced.
static int acknowledge(const struct FrameRelease* frame, int fence) {
  int error = 0;
  pthread_mutex_lock(&g_client_lock);
  if (frame->generation == g_generation && g_client >= 0) {
    error = send_released(g_client, frame->seq, fence);
    if (error && error != EAGAIN && !(fence >= 0 && error == ETOOMANYREFS))
      shutdown(g_client, SHUT_RDWR);
  }
  pthread_mutex_unlock(&g_client_lock);
  return error;
}

// A successful or terminal ACK has nothing left for a worker to do.
static int release_now(const struct FrameRelease* frame) {
  const int fence = frame->fence;
  if (fence >= 0 && !frame->forward_fence) return 0;
  const int error = acknowledge(frame, fence);
  return error != EAGAIN && !(fence >= 0 && error == ETOOMANYREFS);
}

// The host can only have the image reader's in-flight frames waiting for release.
// Callbacks enqueue without waiting for a fence. A single worker polls the whole
// set, so an earlier unsignalled fence cannot delay a later ready buffer.
enum { kDeferredReleases = 32 };
static struct {
  int used;
  struct FrameRelease frame;
} g_deferred[kDeferredReleases];  // guarded by g_client_lock
static int g_release_wake = -1;   // published when the worker starts; lives with the link

static void clear_deferred(int slot) {  // g_client_lock held
  if (g_deferred[slot].frame.fence >= 0) close(g_deferred[slot].frame.fence);
  g_deferred[slot].used = 0;
}

static void* release_worker(void* unused) {
  (void)unused;
  const short failed = POLLERR | POLLHUP | POLLNVAL;
  int peer = -1;
  uint32_t generation = 0;
  for (;;) {
    struct pollfd fds[2 + kDeferredReleases] = {{g_release_wake, POLLIN, 0}, {-1, POLLRDHUP, 0}};
    int slots[kDeferredReleases];
    int count = 0;
    pthread_mutex_lock(&g_client_lock);
    if (peer >= 0 && (g_client < 0 || generation != g_generation)) {
      close(peer);
      peer = -1;
    }
    for (int i = 0; i < kDeferredReleases; ++i) {
      if (!g_deferred[i].used) continue;
      struct FrameRelease* frame = &g_deferred[i].frame;
      if (g_client < 0 || frame->generation != g_generation) {
        clear_deferred(i);
        continue;
      }
      slots[count] = i;
      fds[2 + count++] = (struct pollfd){frame->fence, POLLIN, 0};
      if (frame->fence < 0) fds[1].events |= POLLOUT;
    }
    if (count && peer < 0) {
      generation = g_generation;
      peer = fcntl(g_client, F_DUPFD_CLOEXEC, 0);
      if (peer < 0) {
        shutdown(g_client, SHUT_RDWR);
        for (int i = 0; i < count; ++i) clear_deferred(slots[i]);
        count = 0;
      }
    }
    fds[1].fd = peer;
    pthread_mutex_unlock(&g_client_lock);

    int ready;
    do ready = poll(fds, (nfds_t)(2 + count), -1);
    while (ready < 0 && errno == EINTR);
    if (fds[0].revents & POLLIN) {
      eventfd_t value;
      eventfd_read(g_release_wake, &value);
    }
    pthread_mutex_lock(&g_client_lock);
    if (peer >= 0 && (ready < 0 || (fds[1].revents & (failed | POLLRDHUP)))) {
      if (generation == g_generation && g_client >= 0) shutdown(g_client, SHUT_RDWR);
      for (int i = 0; i < count; ++i) clear_deferred(slots[i]);
      close(peer);
      peer = -1;
    } else if (generation == g_generation && g_client >= 0) {
      for (int i = 0; i < count; ++i) {
        const int slot = slots[i];
        struct FrameRelease* frame = &g_deferred[slot].frame;
        const short events = fds[2 + i].revents;
        if (events & failed) {
          shutdown(g_client, SHUT_RDWR);
          clear_deferred(slot);
        } else if ((events & POLLIN) || (frame->fence < 0 && (fds[1].revents & POLLOUT))) {
          if (frame->fence >= 0) {
            close(frame->fence);
            frame->fence = -1;
          }
          int error = send_released(g_client, frame->seq, -1);
          if (error == EAGAIN) continue;
          if (error) shutdown(g_client, SHUT_RDWR);
          clear_deferred(slot);
        }
      }
    }
    pthread_mutex_unlock(&g_client_lock);
  }
}

// Takes ownership of the fence even when the socket has already gone away.
static void defer_release(const struct FrameRelease* frame) {
  pthread_mutex_lock(&g_client_lock);
  if (frame->generation == g_generation && g_client >= 0) {
    if (g_release_wake < 0) {
      g_release_wake = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
      if (g_release_wake >= 0) {
        pthread_t worker;
        if (pthread_create(&worker, NULL, release_worker, NULL) == 0) {
          pthread_detach(worker);
        } else {
          close(g_release_wake);
          g_release_wake = -1;
        }
      }
    }
    for (int i = 0; g_release_wake >= 0 && i < kDeferredReleases; ++i) {
      if (g_deferred[i].used) continue;
      g_deferred[i].frame = *frame;
      g_deferred[i].used = 1;
      int result;
      do result = eventfd_write(g_release_wake, 1);
      while (result < 0 && errno == EINTR);
      if (result < 0 && errno != EAGAIN) shutdown(g_client, SHUT_RDWR);
      pthread_mutex_unlock(&g_client_lock);
      return;
    }
    shutdown(g_client, SHUT_RDWR);
  }
  pthread_mutex_unlock(&g_client_lock);
  if (frame->fence >= 0) close(frame->fence);
}

static void on_buffer_release(void* context, int fence) {
  struct FrameRelease* frame = context;
  if (!frame) {
    if (fence >= 0) close(fence);
    return;
  }
  frame->fence = fence;
  if (release_now(frame)) {
    if (fence >= 0) close(fence);
  } else {
    defer_release(frame);
  }
  free(frame);
}

// A skipped frame or a legacy transaction already has its fence.
static void release_frame(uint32_t generation, uint32_t seq, int fence, int forward) {
  const struct FrameRelease request = {.generation = generation, .seq = seq,
                                       .forward_fence = forward, .fence = fence};
  if (release_now(&request)) {
    if (fence >= 0) close(fence);
    return;
  }
  defer_release(&request);
}

// The app's end of a link notification: invokes a static void DisplayLink method from a
// thread of its own (this one may not be the main one).
static void tell_java(jmethodID method) {
  JNIEnv* env = NULL;
  if (!g_vm || !g_display_link || !method) return;
  if ((*g_vm)->GetEnv(g_vm, (void**)&env, JNI_VERSION_1_6) != JNI_OK) {
    if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != JNI_OK) return;
    (*env)->CallStaticVoidMethod(env, g_display_link, method);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    (*g_vm)->DetachCurrentThread(g_vm);
    return;
  }
  (*env)->CallStaticVoidMethod(env, g_display_link, method);
  if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

// A transaction's end: the frame it replaced is off the screen once its release fence
// signals. The context is the frame replaced.
struct Shown {
  uint32_t generation;
  uint32_t replaced_seq;
  int replaced;
  struct Layer* layer;  // held
};

static void on_complete(void* context, ASurfaceTransactionStats* stats) {
  struct Shown* shown = context;
  if (shown->replaced) {
    int fence = ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, shown->layer->control);
    release_frame(shown->generation, shown->replaced_seq, fence, 0);
  }
  int notify_shown = 0;
  pthread_mutex_lock(&g_lock);
  if (shown->layer == g_layer && shown->generation == g_generation && g_on_screen && !g_hidden && !g_layer_shown) {
    g_layer_shown = 1;
    notify_shown = 1;
  }
  layer_drop(shown->layer);
  pthread_mutex_unlock(&g_lock);
  free(shown);
  if (notify_shown) tell_java(g_on_layer_shown);
}

// Two frames in one refresh followed by an empty refresh look like a stop. During a
// drag at matched high rates allow one refresh for a commit, through the flick at
// the same rate. Other flicks get half a refresh. Keep the compositor's default
// queue policy: a faster guest (144 on a 120 Hz screen) would fill a FIFO.
static pthread_mutex_t g_pace = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_committed = PTHREAD_COND_INITIALIZER;
static int64_t g_pace_end, g_wait_ns, g_commit_deadline;
static int g_drag, g_matched;
static uintptr_t g_ticket, g_pending;  // late commits must not unblock a newer transaction
static void (*g_on_commit)(ASurfaceTransaction*, void*, ASurfaceTransaction_OnCommit);

static void pace(int64_t period_ns, int64_t duration_ns, int drag) {
  pthread_mutex_lock(&g_pace);
  const int64_t now = mono_ns();
  // A flick at the same rate continues the live drag, including its pending commit.
  const int lift = !drag && g_drag && now < g_pace_end && period_ns == g_wait_ns;
  const int matched = (drag && period_ns) || lift;
  const int64_t wait_ns = matched ? period_ns : period_ns / 2;
  // Each MOVE extends the drag. Keep the previous frame's ticket and the listener's
  // original deadline across those renewals. A stop or a new pace cancels the wait.
  if (!wait_ns || matched != g_matched || wait_ns != g_wait_ns || now >= g_pace_end) {
    g_pending = 0;
    pthread_cond_signal(&g_committed);
  }
  g_drag = drag && period_ns;
  g_matched = matched;
  g_wait_ns = wait_ns;
  g_pace_end = wait_ns ? now + duration_ns : 0;
  pthread_mutex_unlock(&g_pace);
}

static void on_commit(void* context, ASurfaceTransactionStats* stats) {
  (void)stats;
  pthread_mutex_lock(&g_pace);
  if (g_pending == (uintptr_t)context) {
    g_pending = 0;
    pthread_cond_signal(&g_committed);
  }
  pthread_mutex_unlock(&g_pace);
}

// Leave buffer handles and acquire fences to recvmsg. Never discard the last frame.
static int next_is_frame(int fd) {
  struct DisplayPacket next;
  return recv(fd, &next, sizeof next, MSG_PEEK | MSG_DONTWAIT) == sizeof next &&
         next.magic == kDisplayFrame;
}

// Listener only. Neither the UI nor the release callbacks need to wait for a commit.
static int superseded(int fd) {
  pthread_mutex_lock(&g_pace);
  if (!g_pace_end) {
    pthread_mutex_unlock(&g_pace);
    return 0;
  }
  const int64_t now = mono_ns();
  // At matching rates a frame that arrives during the wait is the next tick,
  // not backlog. Coalesce only frames already queued before the wait.
  const int matched = g_matched;
  const int queued = matched && next_is_frame(fd);
  if (g_pending && now < g_pace_end) {
    // Charge time spent drawing the next frame against the wait. A slow page transition
    // must not start a fresh refresh-long timeout after the previous frame's deadline.
    int64_t limit = g_commit_deadline < g_pace_end ? g_commit_deadline : g_pace_end;
    if (now >= limit) g_pending = 0;
    struct timespec until = {limit / 1000000000, limit % 1000000000};
    while (g_pending) {
      if (pthread_cond_timedwait_monotonic_np(&g_committed, &g_pace, &until) != 0) {
        g_pending = 0;  // one timeout per transaction, even when draining a burst
        break;
      }
    }
  }
  if (mono_ns() >= g_pace_end) g_pace_end = 0;
  int pacing = g_pace_end != 0;
  pthread_mutex_unlock(&g_pace);
  return pacing && (matched ? queued : next_is_frame(fd));
}

static int32_t clamp_i32(int32_t v, int32_t lo, int32_t hi) {
  return v < lo ? lo : (v > hi ? hi : v);
}

// Positions and shows or hides the hardware cursor layer (g_lock held).
static void set_cursor_state(ASurfaceTransaction* t) {
  if (!g_cursor_control) return;
  const int can_show = g_layer && g_shown && g_on_screen && g_alpha > 0 &&
                       g_cursor_visible && g_width > 0 && g_height > 0 &&
                       g_cursor_panel_w > 0 && g_cursor_panel_h > 0 &&
                       g_cursor_w > 0 && g_cursor_h > 0 &&
                       g_cursor_img_w > 0 && g_cursor_img_h > 0;
  if (!can_show) {
    ASurfaceTransaction_setVisibility(t, g_cursor_control, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
    return;
  }
  const double sx = (double)g_width / g_cursor_panel_w;
  const double sy = (double)g_height / g_cursor_panel_h;
  const double dl = g_left + (double)g_cursor_x * sx;
  const double dt = g_top + (double)g_cursor_y * sy;
  const double dr = g_left + (double)(g_cursor_x + g_cursor_w) * sx;
  const double db = g_top + (double)(g_cursor_y + g_cursor_h) * sy;
  const double pl = g_left < 0 ? 0.0 : (double)g_left;
  const double pt = g_top < 0 ? 0.0 : (double)g_top;
  const double pr = (double)(g_left + g_width);
  const double pb = (double)(g_top + g_height);
  const double cl = dl < pl ? pl : dl;
  const double ct = dt < pt ? pt : dt;
  const double cr = dr > pr ? pr : dr;
  const double cb = db > pb ? pb : db;
  const double dw = dr - dl;
  const double dh = db - dt;
  if (cr <= cl || cb <= ct || dw <= 0.0 || dh <= 0.0) {
    ASurfaceTransaction_setVisibility(t, g_cursor_control, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
    return;
  }
  const int32_t iw = (int32_t)g_cursor_img_w;
  const int32_t ih = (int32_t)g_cursor_img_h;
  const int32_t sl = clamp_i32((int32_t)(((cl - dl) / dw) * iw + 0.5), 0, iw);
  const int32_t st = clamp_i32((int32_t)(((ct - dt) / dh) * ih + 0.5), 0, ih);
  const int32_t sr = clamp_i32((int32_t)(((cr - dl) / dw) * iw + 0.5), 0, iw);
  const int32_t sb = clamp_i32((int32_t)(((cb - dt) / dh) * ih + 0.5), 0, ih);
  const int32_t dst_l = (int32_t)(cl + 0.5);
  const int32_t dst_t = (int32_t)(ct + 0.5);
  const int32_t dst_r = (int32_t)(cr + 0.5);
  const int32_t dst_b = (int32_t)(cb + 0.5);
  if (sr <= sl || sb <= st || dst_r <= dst_l || dst_b <= dst_t) {
    ASurfaceTransaction_setVisibility(t, g_cursor_control, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
    return;
  }
  ARect source = {sl, st, sr, sb};
  ARect dest = {dst_l, dst_t, dst_r, dst_b};
  ASurfaceTransaction_setGeometry(t, g_cursor_control, &source, &dest, ANATIVEWINDOW_TRANSFORM_IDENTITY);
  ASurfaceTransaction_setZOrder(t, g_cursor_control, 2);
  ASurfaceTransaction_setVisibility(t, g_cursor_control, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
  ASurfaceTransaction_setBufferAlpha(t, g_cursor_control, g_alpha);
}

// Called on a new layer or a new image (g_lock held). Until there is a cursor
// image, leave the cursor out of the panel's per-frame transactions entirely.
static void attach_cursor_image(void) {
  if (!g_layer || !g_parent || !g_cursor_buffer) return;
  if (!g_cursor_control) g_cursor_control = ASurfaceControl_create(g_parent, "iDroid cursor");
  if (!g_cursor_control) return;
  ASurfaceTransaction* t = ASurfaceTransaction_create();
  ASurfaceTransaction_setBuffer(t, g_cursor_control, g_cursor_buffer, -1);
  ASurfaceTransaction_setBufferTransparency(t, g_cursor_control,
                                            ASURFACE_TRANSACTION_TRANSPARENCY_TRANSLUCENT);
  set_cursor_state(t);
  ASurfaceTransaction_apply(t);
  ASurfaceTransaction_delete(t);
}

// Shows or hides the layer, and how much (g_lock held, g_layer there).
static void set_shown(ASurfaceTransaction* t) {
  int visible = g_shown && g_on_screen && !g_hidden && g_alpha > 0;
  ASurfaceTransaction_setVisibility(t, g_layer->control,
                                    visible ? ASURFACE_TRANSACTION_VISIBILITY_SHOW : ASURFACE_TRANSACTION_VISIBILITY_HIDE);
  if (visible) ASurfaceTransaction_setBufferAlpha(t, g_layer->control, g_alpha);
  set_cursor_state(t);
}

// 采样一行：绝大多数采样列接近纯黑即算黑边行。
// 容忍少量非黑列（圆角/异形/状态栏图标），阈值低以免误伤深色 UI。
static int crop_row_dark(const uint8_t* row, uint32_t w, uint32_t ncols, size_t bpp) {
  uint32_t dark = 0;
  for (uint32_t i = 0; i < ncols; ++i) {
    uint32_t x = (uint32_t)(((uint64_t)(i + 1) * (w - 1)) / (ncols + 1));
    const uint8_t* p = row + (size_t)x * bpp;
    if (p[0] <= 16 && p[1] <= 16 && p[2] <= 16) ++dark;
  }
  // 至少 3/4 的列接近黑才算黑边行。
  return dark * 4 >= ncols * 3;
}

// [custom10 核心] 三态采样结果：
//   1 = 检测到可信黑边（*top/*bottom 有效）
//   0 = 明确无黑边（画面内容顶到底都非黑，桌面/设置界面就是这样 → 可安全撤销裁剪）
//  -1 = 读回不确定（GPU 未提交的全黑帧 / 数据不可信 → 绝不能当"无黑边"去撤销裁剪）
#define CROP_SAMPLE_BARS  1
#define CROP_SAMPLE_CLEAN 0   // 明确读到非黑内容
#define CROP_SAMPLE_DIRTY  -1  // 全黑/过场/不可信

// 把原始扫描到的 (t,b) 归一化为三态 + 对称补全，采样逻辑 CPU/GPU 共用。
// 关键修复：iOS letterbox 黑边上下对称。实测诊断 top=18 bottom=0 —— 顶部命中而底部
// 因 home indicator/圆角/深色内容读不到。旧逻辑"t>=6 即成功"直接采纳 (18,0)，导致
// 底部黑边永远裁不掉。这里对单侧命中做对称补全：一侧 >=6、另一侧 <6 时用命中侧补齐。
static int crop_normalize_bars(uint32_t t, uint32_t b, uint32_t limit,
                               int* top, int* bottom) {
  LOGI("crop-diag: scanned top=%u bottom=%u limit=%u", t, b, limit);
  // 全黑过场帧（GPU 尚未提交的 buffer 常整片读成 0）：不可信，判为 DIRTY 而非"无黑边"。
  // 这一条是"反复跳"的元凶：旧代码把它们当 detected=0 累积 5 次就把裁剪撤销。
  if (t >= limit || b >= limit || (int)t + (int)b >= (int)limit)
    return CROP_SAMPLE_DIRTY;
  uint32_t tt = t, bb = b;
  if (tt >= 6 && bb < 6) bb = tt;   // 对称补全：顶部命中、底部没读到 → 底部补同值
  if (bb >= 6 && tt < 6) tt = bb;   // 反之亦然
  if (tt < 6 && bb < 6) return CROP_SAMPLE_CLEAN;  // 两侧都干净 → 明确无黑边
  *top = (int)tt;
  *bottom = (int)bb;
  return CROP_SAMPLE_BARS;
}

// 纯采样：从已映射的线性像素里找上下黑边高度。base/stride 由调用方备好。
static int crop_sample_bars(const uint8_t* base, size_t stride, uint32_t width, uint32_t height,
                            size_t bpp, int* top, int* bottom) {
  const uint32_t cols = width < 16 ? width : 16;
  uint32_t limit = height * 45 / 100;  // 最多检测 45%，过场全黑帧会被归一化为 DIRTY
  uint32_t t = 0, b = 0;
  for (uint32_t y = 0; y < limit; ++y) {
    if (!crop_row_dark(base + (size_t)y * stride, width, cols, bpp)) break;
    t = y + 1;
  }
  for (uint32_t y = 0; y < limit; ++y) {
    if (!crop_row_dark(base + (size_t)(height - 1 - y) * stride, width, cols, bpp)) break;
    b = y + 1;
  }
  return crop_normalize_bars(t, b, limit, top, bottom);
}

// 路径 A（GPU 读回）：客体 swapchain buffer 几乎都是 GPU-only（无 CPU_READ bit），
// AHardwareBuffer_lock 必失败。这里把 buffer 通过 EGL_ANDROID_image_native_buffer
// 绑成 GL 纹理，再用 glReadPixels 读回像素。所有 EGL/GLES 符号动态解析，so 不新增
// DT_NEEDED（依赖列表与官方基底一致）。任何一步失败都安全降级。
typedef void* EGLDisplay_t;
typedef void* EGLConfig_t;
typedef void* EGLContext_t;
typedef void* EGLSurface_t;
typedef void* EGLImage_t;

static EGLDisplay_t (*p_eglGetDisplay)(int);
static int (*p_eglInitialize)(EGLDisplay_t, int*, int*);
static int (*p_eglChooseConfig)(EGLDisplay_t, const int*, EGLConfig_t*, int, int*);
static EGLContext_t (*p_eglCreateContext)(EGLDisplay_t, EGLConfig_t, EGLContext_t, const int*);
static EGLSurface_t (*p_eglCreatePbufferSurface)(EGLDisplay_t, EGLConfig_t, const int*);
static int (*p_eglMakeCurrent)(EGLDisplay_t, EGLSurface_t, EGLSurface_t, EGLContext_t);
static EGLImage_t (*p_eglCreateImageKHR)(EGLDisplay_t, EGLContext_t, unsigned, void*, const int*);
static int (*p_eglDestroyImageKHR)(EGLDisplay_t, EGLImage_t);
static void (*p_glGenTextures)(int, unsigned*);
static void (*p_glBindTexture)(unsigned, unsigned);
static void (*p_glTexParameteri)(unsigned, unsigned, int);
static void (*p_glGenFramebuffers)(int, unsigned*);
static void (*p_glBindFramebuffer)(unsigned, unsigned);
static void (*p_glFramebufferTexture2D)(unsigned, unsigned, unsigned, unsigned, int);
static unsigned (*p_glCheckFramebufferStatus)(unsigned);
static void (*p_glReadPixels)(int, int, int, int, unsigned, unsigned, void*);
static void (*p_glDeleteTextures)(int, const unsigned*);
static void (*p_glDeleteFramebuffers)(int, const unsigned*);
static void (*p_glEGLImageTargetTexture2DOES)(unsigned, void*);

static EGLDisplay_t g_egl_dpy;      // 0 = 未初始化, (EGLDisplay_t)-1 = 初始化失败
static EGLContext_t g_egl_ctx;
static EGLSurface_t g_egl_surf;

// 一次性解析 EGL/GLES 符号并建好离屏 context（在调用线程上 makeCurrent）。
static int crop_egl_init(void) {
  if (g_egl_dpy == (EGLDisplay_t)-1) return 0;
  if (g_egl_dpy) return 1;
  // iDroid app 自身不直接用 GL，进程里通常没加载 EGL/GLES。主动 dlopen 系统库
  // （运行时加载，不写入 so 的 DT_NEEDED，官方依赖列表保持不变）。
  void* hEGL = dlopen("libEGL.so", RTLD_NOW | RTLD_LOCAL);
  void* hGLES = dlopen("libGLESv2.so", RTLD_NOW | RTLD_LOCAL);
  if (!hEGL || !hGLES) {
    LOGI("crop-diag: dlopen EGL/GLES failed (%s) -> no GPU readback",
         hEGL ? "GLES" : "EGL");
    g_egl_dpy = (EGLDisplay_t)-1;
    return 0;
  }
  p_eglGetDisplay = (EGLDisplay_t (*)(int))dlsym(hEGL, "eglGetDisplay");
  p_eglInitialize = (int (*)(EGLDisplay_t, int*, int*))dlsym(hEGL, "eglInitialize");
  p_eglChooseConfig = (int (*)(EGLDisplay_t, const int*, EGLConfig_t*, int, int*))dlsym(hEGL, "eglChooseConfig");
  p_eglCreateContext = (EGLContext_t (*)(EGLDisplay_t, EGLConfig_t, EGLContext_t, const int*))dlsym(hEGL, "eglCreateContext");
  p_eglCreatePbufferSurface = (EGLSurface_t (*)(EGLDisplay_t, EGLConfig_t, const int*))dlsym(hEGL, "eglCreatePbufferSurface");
  p_eglMakeCurrent = (int (*)(EGLDisplay_t, EGLSurface_t, EGLSurface_t, EGLContext_t))dlsym(hEGL, "eglMakeCurrent");
  p_eglCreateImageKHR = (EGLImage_t (*)(EGLDisplay_t, EGLContext_t, unsigned, void*, const int*))dlsym(hEGL, "eglCreateImageKHR");
  p_eglDestroyImageKHR = (int (*)(EGLDisplay_t, EGLImage_t))dlsym(hEGL, "eglDestroyImageKHR");
  p_glGenTextures = (void (*)(int, unsigned*))dlsym(hGLES, "glGenTextures");
  p_glBindTexture = (void (*)(unsigned, unsigned))dlsym(hGLES, "glBindTexture");
  p_glTexParameteri = (void (*)(unsigned, unsigned, int))dlsym(hGLES, "glTexParameteri");
  p_glGenFramebuffers = (void (*)(int, unsigned*))dlsym(hGLES, "glGenFramebuffers");
  p_glBindFramebuffer = (void (*)(unsigned, unsigned))dlsym(hGLES, "glBindFramebuffer");
  p_glFramebufferTexture2D = (void (*)(unsigned, unsigned, unsigned, unsigned, int))dlsym(hGLES, "glFramebufferTexture2D");
  p_glCheckFramebufferStatus = (unsigned (*)(unsigned))dlsym(hGLES, "glCheckFramebufferStatus");
  p_glReadPixels = (void (*)(int, int, int, int, unsigned, unsigned, void*))dlsym(hGLES, "glReadPixels");
  p_glDeleteTextures = (void (*)(int, const unsigned*))dlsym(hGLES, "glDeleteTextures");
  p_glDeleteFramebuffers = (void (*)(int, const unsigned*))dlsym(hGLES, "glDeleteFramebuffers");
  p_glEGLImageTargetTexture2DOES = (void (*)(unsigned, void*))dlsym(hGLES, "glEGLImageTargetTexture2DOES");
  if (!p_eglGetDisplay || !p_eglInitialize || !p_eglChooseConfig || !p_eglCreateContext ||
      !p_eglCreatePbufferSurface || !p_eglMakeCurrent || !p_eglCreateImageKHR ||
      !p_glGenTextures || !p_glBindTexture || !p_glTexParameteri || !p_glGenFramebuffers ||
      !p_glBindFramebuffer || !p_glFramebufferTexture2D || !p_glReadPixels ||
      !p_glEGLImageTargetTexture2DOES) {
    LOGI("crop-diag: EGL/GLES symbols missing -> no GPU readback");
    g_egl_dpy = (EGLDisplay_t)-1;
    return 0;
  }
  // EGL_DEFAULT_DISPLAY = 0
  g_egl_dpy = p_eglGetDisplay(0);
  int major, minor;
  if (!g_egl_dpy || !p_eglInitialize(g_egl_dpy, &major, &minor)) {
    LOGI("crop-diag: eglInitialize failed");
    g_egl_dpy = (EGLDisplay_t)-1;
    return 0;
  }
  // ES2 config, pbuffer surface（eglChooseConfig 的属性数组）
  const int cfg[] = {0x3033 /*SURFACE_TYPE*/, 0x0001 /*PBUFFER_BIT*/,
                     0x3040 /*RENDERABLE_TYPE*/, 0x0004 /*ES2_BIT*/,
                     0x3024 /*RED*/, 8, 0x3023 /*GREEN*/, 8, 0x3022 /*BLUE*/, 8,
                     0x3021 /*ALPHA*/, 8, 0x3038 /*NONE*/};
  EGLConfig_t config = 0;
  int n = 0;
  if (!p_eglChooseConfig(g_egl_dpy, cfg, &config, 1, &n) || n < 1) {
    LOGI("crop-diag: eglChooseConfig failed");
    g_egl_dpy = (EGLDisplay_t)-1;
    return 0;
  }
  const int ctxAttr[] = {0x3098 /*CLIENT_VERSION*/, 2, 0x3038};
  g_egl_ctx = p_eglCreateContext(g_egl_dpy, config, 0, ctxAttr);
  const int pb[] = {0x3057 /*WIDTH*/, 16, 0x3056 /*HEIGHT*/, 16, 0x3038};
  g_egl_surf = p_eglCreatePbufferSurface(g_egl_dpy, config, pb);
  if (!g_egl_ctx || !g_egl_surf ||
      !p_eglMakeCurrent(g_egl_dpy, g_egl_surf, g_egl_surf, g_egl_ctx)) {
    LOGI("crop-diag: egl context/surface/makeCurrent failed");
    g_egl_dpy = (EGLDisplay_t)-1;
    return 0;
  }
  LOGI("crop-diag: EGL readback context ready (ES %d.%d)", major, minor);
  return 1;
}

// [custom10] 三态 GPU 读回：1=黑边 / 0=明确无黑边 / -1=不确定(失败或全黑帧)。
static int crop_gpu_read(AHardwareBuffer* buffer, uint32_t width, uint32_t height,
                         int* top, int* bottom) {
  if (!crop_egl_init()) return -1;
  // EGL_NATIVE_BUFFER_ANDROID = 0x3140, EGL_NO_CONTEXT = 0
  EGLImage_t img = p_eglCreateImageKHR(g_egl_dpy, 0, 0x3140, buffer, 0);
  if (!img) {
    LOGI("crop-diag: eglCreateImageKHR failed -> no GPU readback");
    return -1;
  }
  int rc = -1;
  unsigned tex = 0, fbo = 0;
  p_glGenTextures(1, &tex);
  p_glBindTexture(0x0DE1 /*TEXTURE_2D*/, tex);
  p_glTexParameteri(0x0DE1, 0x2801 /*MIN_FILTER*/, 0x2600 /*NEAREST*/);
  p_glTexParameteri(0x0DE1, 0x2800 /*MAG_FILTER*/, 0x2600 /*NEAREST*/);
  p_glTexParameteri(0x0DE1, 0x2802 /*WRAP_S*/, 0x812F /*CLAMP*/);
  p_glTexParameteri(0x0DE1, 0x2803 /*WRAP_T*/, 0x812F /*CLAMP*/);
  p_glEGLImageTargetTexture2DOES(0x0DE1, img);
  p_glGenFramebuffers(1, &fbo);
  p_glBindFramebuffer(0x8D40 /*FRAMEBUFFER*/, fbo);
  p_glFramebufferTexture2D(0x8D40, 0x8CE0 /*COLOR_ATTACH*/, 0x0DE1, tex, 0);
  if (p_glCheckFramebufferStatus(0x8D40) != 0x8CD5 /*COMPLETE*/) {
    LOGI("crop-diag: FBO incomplete -> no GPU readback");
    rc = -1;
  } else {
    const uint32_t cols = width < 16 ? width : 16;
    uint32_t limit = height * 45 / 100;
    // 只采样若干列：逐列 glReadPixels 太慢，改为整行读回 1 像素行缓冲的精简做法——
    // 这里一次性读回每条待检行的 cols 个采样点（用 GL_RGBA/UNSIGNED_BYTE）。
    // 为控制开销，从顶/底各取一个小的行集合：先粗读每行 1 个像素判断，命中再精读。
    // 简化：顶 limit 行、底 limit 行各读一条窄带（cols 个点分布在整宽），这里
    // 直接读每条检测行最左端 1 像素不足以可靠；改为读整行首个像素组。
    // 采用：对 y=0..limit-1，只读 row 中间一个像素，太弱；故一次性读回 limit 行 ×
    // 若干采样列的整幅窄条内存，再在 CPU 侧扫描。
    const uint32_t sampCols = 16;
    uint8_t* topBuf = malloc((size_t)limit * sampCols * 4);
    uint8_t* botBuf = malloc((size_t)limit * sampCols * 4);
    if (topBuf && botBuf) {
      // 读顶部 limit 行：glReadPixels 原点在左下，故顶部对应 y = height-limit。
      // 一次读整个宽度代价高，这里读每条采样列所在的窄区域不可行（不连续），
      // 于是读回整个 (limit x width) 的分条：改为逐列读 sampCols 次，每次 limit 行。
      // 权衡开销：sampCols * 2 次 glReadPixels，每次 limit*1 像素，共 32 次小读取。
      // 先读顶部：对每列 i，glReadPixels(x_i, height-limit, 1, limit, ...)
      uint32_t xpos[16];
      for (uint32_t i = 0; i < sampCols; ++i)
        xpos[i] = (uint32_t)(((uint64_t)(i + 1) * (width - 1)) / (sampCols + 1));
      for (uint32_t i = 0; i < sampCols; ++i) {
        p_glReadPixels((int)xpos[i], (int)(height - limit), 1, (int)limit,
                       0x1908 /*RGBA*/, 0x1401 /*UNSIGNED_BYTE*/,
                       topBuf + (size_t)i * limit * 4);
      }
      for (uint32_t i = 0; i < sampCols; ++i) {
        p_glReadPixels((int)xpos[i], 0, 1, (int)limit,
                       0x1908, 0x1401, botBuf + (size_t)i * limit * 4);
      }
      // 扫描：glReadPixels 行序自下而上。顶部区读的是 y=height-limit..height-1，
      // 数组里 row0 对应 y=height-limit（上），row(limit-1) 对应最顶。
      uint32_t t = 0;
      for (uint32_t y = 0; y < limit; ++y) {
        // 顶部往下第 y 行 = 数组 row (limit-1-y)
        uint32_t r = limit - 1 - y;
        uint32_t dark = 0;
        for (uint32_t i = 0; i < sampCols; ++i) {
          const uint8_t* p = topBuf + (size_t)i * limit * 4 + (size_t)r * 4;
          if (p[0] <= 16 && p[1] <= 16 && p[2] <= 16) ++dark;
        }
        if (dark * 4 < sampCols * 3) break;
        t = y + 1;
      }
      // 底部区读的是 y=0..limit-1，数组 row0 对应最底，往上递增。
      uint32_t b = 0;
      for (uint32_t y = 0; y < limit; ++y) {
        uint32_t dark = 0;
        for (uint32_t i = 0; i < sampCols; ++i) {
          const uint8_t* p = botBuf + (size_t)i * limit * 4 + (size_t)y * 4;
          if (p[0] <= 16 && p[1] <= 16 && p[2] <= 16) ++dark;
        }
        if (dark * 4 < sampCols * 3) break;
        b = y + 1;
      }
      LOGI("crop-diag: GPU scan top=%u bottom=%u limit=%u cols=%u", t, b, limit, cols);
      // [custom10] 与 CPU 路径共用三态归一化（含对称补全），不再"t>=6 即成功"。
      rc = crop_normalize_bars(t, b, limit, top, bottom);
    } else {
      LOGI("crop-diag: GPU readback OOM");
      rc = -1;
    }
    free(topBuf);
    free(botBuf);
  }
  p_glBindFramebuffer(0x8D40, 0);
  p_glDeleteFramebuffers(1, &fbo);
  p_glDeleteTextures(1, &tex);
  p_eglDestroyImageKHR(g_egl_dpy, img);
  if (rc) LOGI("crop: GPU DETECTED top=%d bottom=%d", *top, *bottom);
  return rc;
}

// 路径 B：AHardwareBuffer_lock，多种 usage 兜底。返回映射基址，调用方负责 unlock。
static uint8_t* crop_map_lock(AHardwareBuffer* buffer, uint64_t desc_usage) {
  const uint64_t tries[] = {
      AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN,
      AHARDWAREBUFFER_USAGE_CPU_READ_RARELY,
      desc_usage,
      0,
  };
  for (unsigned i = 0; i < sizeof(tries) / sizeof(tries[0]); ++i) {
    void* mapped = NULL;
    if (AHardwareBuffer_lock(buffer, tries[i], -1, NULL, &mapped) == 0 && mapped) {
      LOGI("crop-diag: lock OK usage[%u]=0x%llx", i, (unsigned long long)tries[i]);
      return (uint8_t*)mapped;
    }
  }
  return NULL;
}

// [黑边裁剪 / custom8] 路径 0（首选）：dmabuf mmap 直接读像素。
// 客体 swapchain buffer 是 GPU-only（无 CPU_READ），AHardwareBuffer_lock 必失败；
// EGLImage + glReadPixels 在部分设备/usage 下会失败或读到 GPU 未提交的旧数据。
// dmabuf fd 直接 mmap 是最底层的一条路：不依赖 EGL，也不需要 CPU_READ flag，
// 对 GPU-only buffer 同样有效。AHardwareBuffer_getNativeHandle 是 API 33+，
// 这里用 dlsym 动态解析，低版本安全降级到下面的 GPU/lock 路径。
static uint8_t* crop_map_dmabuf(AHardwareBuffer* buffer, const AHardwareBuffer_Desc* desc,
                                size_t bpp, size_t* out_len) {
  typedef const int* (*get_native_handle_fn)(const AHardwareBuffer*);
  static get_native_handle_fn get_nh;
  static int looked;
  if (!looked) {
    looked = 1;
    get_nh = (get_native_handle_fn)dlsym(RTLD_DEFAULT, "AHardwareBuffer_getNativeHandle");
  }
  if (!get_nh) {
    LOGI("crop-diag: no AHardwareBuffer_getNativeHandle (API<33) -> skip dmabuf");
    return NULL;
  }
  const int* nh = get_nh(buffer);
  // native_handle_t 布局: [0]=version [1]=numFds [2]=numInts [3..]=fds, then ints.
  // graphic/dmabuf buffer 的第一个 fd（data[0]=nh[3]）就是 dmabuf。
  if (!nh || nh[1] < 1) {
    LOGI("crop-diag: native handle has no dmabuf fd (numFds=%d)", nh ? nh[1] : -1);
    return NULL;
  }
  const int fd = nh[3];
  if (fd < 0) return NULL;
  const size_t len = (size_t)desc->stride * bpp * desc->height;
  if (!len) return NULL;
  void* p = mmap(NULL, len, PROT_READ, MAP_SHARED, fd, 0);
  if (p == MAP_FAILED) {
    LOGI("crop-diag: dmabuf mmap failed fd=%d len=%zu (%s)", fd, len, strerror(errno));
    return NULL;
  }
  LOGI("crop-diag: dmabuf mmap OK fd=%d len=%zu stride=%u fmt=%d",
       fd, len, desc->stride, desc->format);
  *out_len = len;
  return (uint8_t*)p;
}

// [黑边裁剪 / custom9] 诊断/配置文件路径。
// native 显示线程是普通 app 进程，写不了 /data/local/tmp（root-only），之前文件一直没生成。
// 改用 app 私有 files 目录（/data/user/0/<pkg>/files/，app 100% 有权读写），包名从
// /proc/self/cmdline 取，避免硬编码。MT 管理器等 root 文件管理器可进该目录查看。
static void crop_file_path(const char* name, char* out, size_t cap) {
  char pkg[128] = {0};
  FILE* cl = fopen("/proc/self/cmdline", "rb");
  if (cl) {
    size_t n = fread(pkg, 1, sizeof(pkg) - 1, cl);
    fclose(cl);
    pkg[n] = 0;  // cmdline 以 NUL 分隔，第一段即包名
  }
  if (!pkg[0]) snprintf(pkg, sizeof(pkg), "dev.idroid.panel.custom1");
  snprintf(out, cap, "/data/user/0/%s/files/%s", pkg, name);
}

// 诊断状态：写 app files 目录，同时打 logcat（抓 logcat 也能看）。
static void crop_write_status(const char* stage, uint32_t w, uint32_t h,
                              int detected, int top, int bottom, const char* via) {
  char path[256];
  crop_file_path("idroid_crop_status", path, sizeof(path));
  FILE* f = fopen(path, "w");
  if (f) {
    fprintf(f, "stage=%s buf=%ux%u transform=%d detected=%d top=%d bottom=%d "
               "valid=%d crop_top=%d crop_bottom=%d via=%s "
               "fence=%d waited=%d raw_t=%d raw_b=%d "
               "ever_bars=%d peak=%d/%d bars=%ld detects=%ld\n",
            stage, w, h, g_transform, detected, top, bottom,
            g_crop_valid, g_crop_top, g_crop_bottom, via ? via : "-",
            g_crop_fence, g_crop_fence_waited, g_crop_raw_t, g_crop_raw_b,
            g_crop_ever_bars, g_crop_peak_top, g_crop_peak_bottom,
            g_crop_bars_count, g_crop_detect_count);
    fclose(f);
  }
}

// 手动强制裁剪值：app files 目录 idroid_crop_force，内容 "top bottom"（像素）。
// 存在即跳过检测、直接按给定值裁剪。root 文件管理器进 app files 目录创建，或 adb:
//   adb shell 'echo "10 10" > /data/user/0/dev.idroid.panel.custom1/files/idroid_crop_force'
static int crop_read_force(int* top, int* bottom) {
  char path[256];
  crop_file_path("idroid_crop_force", path, sizeof(path));
  FILE* f = fopen(path, "r");
  if (!f) return 0;
  int t = -1, b = -1;
  if (fscanf(f, "%d %d", &t, &b) != 2 || t < 0 || b < 0 || t > 1000 || b > 1000) {
    fclose(f);
    return 0;
  }
  fclose(f);
  *top = t;
  *bottom = b;
  return 1;
}

// [custom11] 等待 buffer 的 acquire fence signal，确保 GPU 已把这一帧写进 buffer。
// 不等就 mmap/lock，读到的常常是"上一帧/全黑/未初始化"数据 —— 检测时好时坏的确定性根因。
// 用短超时（默认 20ms），避免异常 fence 卡住显示线程导致掉帧。
static void crop_wait_fence(void) {
  g_crop_fence_waited = 0;
  int fd = g_crop_fence;
  if (fd < 0) return;
  struct pollfd pfd = {fd, POLLIN, 0};
  int r;
  do { r = poll(&pfd, 1, 20); } while (r < 0 && errno == EINTR);
  g_crop_fence_waited = (r > 0);
  LOGI("crop-diag: fence=%d poll=%d waited=%d", fd, r, g_crop_fence_waited);
}

// [custom10] 三态检测结果：
//   1 = 可信黑边（写出 *top/*bottom）
//   0 = 明确无黑边（干净内容顶到底，可安全撤销）
//  -1 = 不确定（GPU 未提交/全黑过场/格式不支持 → 保持现状，绝不撤销）
// 聚合原则：任一条路径读到黑边即返回 1；否则只要有一条明确 CLEAN 就返回 0；
// 全部 DIRTY/失败才返回 -1。这样偶发的"全黑帧"不会再把已开启的裁剪撤销掉。
static int detect_black_bars_once(AHardwareBuffer* buffer, uint32_t width, uint32_t height,
                                  int* top, int* bottom) {
  *top = *bottom = 0;
  crop_wait_fence();  // [custom11] 关键：先等 GPU 提交完再读像素
  if (!buffer || width < 32 || height < 64) {
    LOGI("crop-diag: bad args buf=%p %ux%u", buffer, width, height);
    return -1;
  }
  AHardwareBuffer_Desc desc = {0};
  AHardwareBuffer_describe(buffer, &desc);
  size_t bpp = 0;
  switch (desc.format) {
    case 1: case 2: bpp = 4; break;  // RGBA8888 / RGBX8888
    case 3: bpp = 3; break;          // RGB888
    case 4: bpp = 2; break;          // RGB565
    default: break;
  }
  LOGI("crop-diag: fmt=%d desc=%ux%u stride=%u usage=0x%llx want=%ux%u bpp=%zu",
       desc.format, desc.width, desc.height, desc.stride,
       (unsigned long long)desc.usage, width, height, bpp);
  if (!bpp || desc.width < width || desc.height < height || desc.stride < (uint32_t)width) {
    LOGI("crop-diag: SKIP format/stride check failed");
    return -1;
  }
  int saw_clean = 0;  // 是否至少有一条路径明确读到无黑边内容
  // [custom8 首选] dmabuf mmap：对 GPU-only buffer 也有效，不依赖 EGL/GPU 提交时机。
  size_t dm_len = 0;
  uint8_t* dm = crop_map_dmabuf(buffer, &desc, bpp, &dm_len);
  if (dm) {
    const size_t dm_stride = (size_t)desc.stride * bpp;
    int r = crop_sample_bars(dm, dm_stride, width, height, bpp, top, bottom);
    g_crop_raw_t = *top; g_crop_raw_b = *bottom;  // [custom11] 诊断：dmabuf 路径结果
    munmap(dm, dm_len);
    if (r == CROP_SAMPLE_BARS) {
      LOGI("crop: DETECTED %ux%u top=%d bottom=%d (dmabuf)", width, height, *top, *bottom);
      return 1;
    }
    if (r == CROP_SAMPLE_CLEAN) saw_clean = 1;
    LOGI("crop-diag: dmabuf %s -> try GPU fallback",
         r == CROP_SAMPLE_CLEAN ? "clean(no bars)" : "dirty");
  }
  // 兜底 1：GPU 读回（EGLImage + glReadPixels），同样三态。
  int gr = crop_gpu_read(buffer, width, height, top, bottom);
  if (gr == CROP_SAMPLE_BARS) {
    LOGI("crop: DETECTED %ux%u top=%d bottom=%d (GPU)", width, height, *top, *bottom);
    return 1;
  }
  if (gr == CROP_SAMPLE_CLEAN) saw_clean = 1;
  // 兜底 2：CPU lock（buffer 恰好带 CPU_READ 时可用）。
  const size_t stride = (size_t)desc.stride * bpp;
  uint8_t* base = crop_map_lock(buffer, desc.usage);
  if (!base) {
    LOGI("crop-diag: dmabuf+GPU+lock all inconclusive -> keep state (safe)");
    return saw_clean ? 0 : -1;
  }
  int cr = crop_sample_bars(base, stride, width, height, bpp, top, bottom);
  AHardwareBuffer_unlock(buffer, NULL);
  if (cr == CROP_SAMPLE_BARS) {
    LOGI("crop: DETECTED %ux%u top=%d bottom=%d (CPU)", width, height, *top, *bottom);
    return 1;
  }
  if (cr == CROP_SAMPLE_CLEAN) saw_clean = 1;
  return saw_clean ? 0 : -1;
}

// [custom11] 一个检测点内连续尝试 3 次：单次读回常撞上 GPU 未提交/转场帧，
// 3 次里只要有一次读到可信黑边就采纳 —— 用冗余换稳定，不再依赖"运气"。
// 优先级：BARS(1) > CLEAN(0) > DIRTY(-1)。只要任一次是 BARS 就立即返回。
static int detect_black_bars(AHardwareBuffer* buffer, uint32_t width, uint32_t height,
                             int* top, int* bottom) {
  g_crop_detect_count++;  // [custom12] 累计检测次数
  g_crop_raw_t = g_crop_raw_b = -1;
  int saw_clean = 0;
  for (int attempt = 0; attempt < 3; ++attempt) {
    int t = 0, b = 0;
    int r = detect_black_bars_once(buffer, width, height, &t, &b);
    if (r == CROP_SAMPLE_BARS) {
      *top = t; *bottom = b;
      g_crop_raw_t = t; g_crop_raw_b = b;
      // [custom12] 累计历史峰值：不管当前在桌面还是 App，抓文件都能看到 App 期间读到过多少。
      g_crop_ever_bars = 1;
      g_crop_bars_count++;
      if (t > g_crop_peak_top) g_crop_peak_top = t;
      if (b > g_crop_peak_bottom) g_crop_peak_bottom = b;
      LOGI("crop: DETECTED on attempt %d top=%d bottom=%d", attempt, t, b);
      return 1;
    }
    if (r == CROP_SAMPLE_CLEAN) saw_clean = 1;
    // [custom11] 诊断：记录每次尝试的原始读数（raw_t/raw_b 取最后一次）
    g_crop_raw_t = t; g_crop_raw_b = b;
    if (attempt < 2) {
      struct timespec ts = {0, 4 * 1000 * 1000};  // 4ms 让出，等 GPU 提交
      nanosleep(&ts, NULL);
    }
  }
  LOGI("crop: 3 attempts done saw_clean=%d (no bars)", saw_clean);
  return saw_clean ? 0 : -1;
}

// Places the layer and shows or hides it (g_lock held). With a buffer, a frame of it.
static void apply(AHardwareBuffer* buffer, uint32_t width, uint32_t height, int fence, uint32_t seq,
                  uint32_t flags) {
  if (!g_layer) return;
  ASurfaceTransaction* t = ASurfaceTransaction_create();
  if (buffer) {
    pthread_mutex_lock(&g_pace);
    const int64_t now = g_pace_end ? mono_ns() : 0;
    uintptr_t ticket = now < g_pace_end ? ++g_ticket : 0;
    if (ticket) g_commit_deadline = now + g_wait_ns;
    g_pending = ticket;
    pthread_mutex_unlock(&g_pace);
    if (ticket) g_on_commit(t, (void*)ticket, on_commit);
    SetBufferWithRelease set = buffer_release_api();
    if (set) {
      struct FrameRelease* frame = malloc(sizeof *frame);
      *frame = (struct FrameRelease){.generation = g_generation, .seq = seq,
                                     .forward_fence = (flags & kDisplayReleaseFences) != 0};
      set(t, g_layer->control, buffer, fence, frame, on_buffer_release);
      if (!g_on_screen || g_hidden) {  // the first frame, or the first since the host hid the layer
        struct Shown* shown = calloc(1, sizeof *shown);
        if (shown) {
          shown->generation = g_generation;
          shown->layer = g_layer;
          ++g_layer->holds;
          ASurfaceTransaction_setOnComplete(t, shown, on_complete);
        }
      }
    } else {
      ASurfaceTransaction_setBuffer(t, g_layer->control, buffer, fence);
      struct Shown* shown = calloc(1, sizeof *shown);
      shown->generation = g_generation;
      shown->replaced = g_on_screen;
      shown->replaced_seq = g_on_screen_seq;
      shown->layer = g_layer;
      ++g_layer->holds;
      ASurfaceTransaction_setOnComplete(t, shown, on_complete);
    }
    ASurfaceTransaction_setBufferTransparency(t, g_layer->control, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
    ASurfaceTransaction_setBufferDataSpace(t, g_layer->control, ADATASPACE_SRGB);

    // [黑边裁剪 / custom] 低频检测黑边：尺寸变化或每隔约 0.6 秒才读一次像素，
    // 避免每帧读回造成卡顿。禁用文件存在时一律不裁剪。
    // 非对称迟滞（custom7）：检测到黑边立即开启；连续 CROP_FAIL_LIMIT 次失败才撤销；
    // 新黑边值要连续 CROP_HIT_LIMIT 次一致才采纳；尺寸变化/旋转时旧值失效立即重建。
    int size_changed = (width != g_crop_w || height != g_crop_h);
    int64_t now_ns = mono_ns();
    int ft = 0, fb = 0;
    g_crop_fence = fence;  // [custom11] 供 detect_black_bars 内等 GPU 提交
    // [custom13 根因修复] 旋转态(transform != IDENTITY, 如 ROTATE_270=7)下：
    // 黑边随画面转到左右，不再是上下；继续裁 top/bottom 会把画面推歪(状态栏时间/电池内缩)，
    // 且检测上下只会读到 CLEAN 导致误撤销。旋转态一律禁用裁剪、source 用完整 buffer。
    if (g_transform != ANATIVEWINDOW_TRANSFORM_IDENTITY) {
      if (g_crop_valid) { g_crop_valid = 0; g_crop_fail = g_crop_hit = 0; }
      crop_write_status("rotated-off", width, height, -1, 0, 0, "rotated");
    } else if (access(CROP_DISABLE_FILE, F_OK) == 0) {
      g_crop_valid = 0;
      g_crop_fail = g_crop_hit = 0;
      crop_write_status("disabled", width, height, 0, 0, 0, "kill-switch");
    } else if (crop_read_force(&ft, &fb)) {
      // [custom8] 手动强制值优先：自动检测在这台设备仍读不到像素时，写
      // /data/local/tmp/idroid_crop_force ("top bottom") 即可强制裁剪并验证链路。
      g_crop_top = ft, g_crop_bottom = fb;
      g_crop_valid = 1;
      g_crop_fail = g_crop_hit = 0;
      g_crop_w = width, g_crop_h = height;
      g_crop_last_ns = now_ns;
      crop_write_status("forced", width, height, 1, ft, fb, "force-file");
    } else if (size_changed) {
      // 尺寸变了：旧裁剪值不适用，清掉迟滞状态，用这一帧立即重建。
      g_crop_valid = 0;
      g_crop_fail = g_crop_hit = 0;
      int ct = 0, cb = 0;
      // [custom9] 去掉 g_transform==IDENTITY 限制：source 裁剪在 buffer 坐标上做，
      // 与显示变换无关；方向锁/传感器让 quarter_turns 非0时旧代码直接跳过检测，
      // 是裁剪始终不开的可疑根因。横竖屏都检测。
      int detected = detect_black_bars(buffer, width, height, &ct, &cb);
      if (detected == CROP_SAMPLE_BARS) {
        g_crop_top = ct, g_crop_bottom = cb;
        g_crop_valid = 1;
        LOGI("crop: %ux%u size change, blackbars top=%d bottom=%d", width, height, ct, cb);
      }
      g_crop_w = width, g_crop_h = height;
      g_crop_last_ns = now_ns;
      crop_write_status("sizechange", width, height, detected, ct, cb, "auto");
    } else if (now_ns - g_crop_last_ns >= CROP_INTERVAL_NS) {
      int ct = 0, cb = 0;
      // [custom9] 去掉 g_transform==IDENTITY 限制：source 裁剪在 buffer 坐标上做，
      // 与显示变换无关；方向锁/传感器让 quarter_turns 非0时旧代码直接跳过检测，
      // 是裁剪始终不开的可疑根因。横竖屏都检测。
      int detected = detect_black_bars(buffer, width, height, &ct, &cb);
      if (detected == CROP_SAMPLE_BARS) {
        g_crop_fail = 0;  // 检测到黑边：失败链断掉
        if (g_crop_valid && crop_same(ct, g_crop_top) && crop_same(cb, g_crop_bottom)) {
          // 与当前采用值一致：只是正常波动，保持现状（不刷新数值，避免矮几像素的跳）。
          g_crop_hit = 0;
        } else if (g_crop_valid) {
          // 值明显变了：连续一致若干次才采纳，避免一次异常读数把裁剪值跳走。
          if (g_crop_hit > 0 && crop_same(ct, g_crop_next_top) && crop_same(cb, g_crop_next_bottom)) {
            if (++g_crop_hit >= CROP_HIT_LIMIT) {
              g_crop_top = ct, g_crop_bottom = cb;
              g_crop_hit = 0;
              LOGI("crop: %ux%u blackbars adjusted top=%d bottom=%d", width, height, ct, cb);
            }
          } else {
            g_crop_next_top = ct, g_crop_next_bottom = cb;
            g_crop_hit = 1;
          }
        } else {
          // 未裁剪时：检测到可信黑边就"立即"开启，不等连续N次。
          g_crop_top = ct, g_crop_bottom = cb;
          g_crop_valid = 1;
          g_crop_hit = 0;
          LOGI("crop: %ux%u enabled immediately top=%d bottom=%d", width, height, ct, cb);
        }
      } else if (detected == CROP_SAMPLE_CLEAN) {
        // [custom10] 只有"明确读到无黑边内容"（桌面/设置界面）才累积撤销。
        // 全黑过场帧 / GPU 未提交帧返回 -1，走下面分支，不再误撤销 —— 这是"反复跳"的根治。
        g_crop_hit = 0;
        if (g_crop_valid && ++g_crop_fail >= CROP_FAIL_LIMIT) {
          g_crop_valid = 0;
          g_crop_fail = 0;
          LOGI("crop: %ux%u cleared after %d consecutive CLEAN(no-bars) detects", width, height, CROP_FAIL_LIMIT);
        }
      } else {
        // detected == -1：读回不确定。保持现状，连失败计数都不动。
        g_crop_hit = 0;
        LOGI("crop: %ux%u detect inconclusive -> keep state (valid=%d)", width, height, g_crop_valid);
      }
      g_crop_last_ns = now_ns;
      crop_write_status("periodic", width, height, detected, ct, cb, "auto");
    }

    // [custom13] 只在竖屏(IDENTITY)且裁剪有效时裁掉上下黑边；旋转态绝不裁，避免推歪画面/状态栏。
    int do_crop = g_crop_valid && (g_transform == ANATIVEWINDOW_TRANSFORM_IDENTITY);
    ARect source = {0, do_crop ? g_crop_top : 0, (int32_t)width,
                    (int32_t)height - (do_crop ? g_crop_bottom : 0)};
    ARect dest = {g_left, g_top, g_left + g_width, g_top + g_height};
    if (g_width > 0 && g_height > 0)
      ASurfaceTransaction_setGeometry(t, g_layer->control, &source, &dest, g_transform);
    g_on_screen = 1;
    g_hidden = 0;
    g_on_screen_seq = seq;
    if (width != g_frame_width || height != g_frame_height) g_size_changed = 1;
    g_frame_width = width, g_frame_height = height;
  }
  set_shown(t);
  ASurfaceTransaction_setZOrder(t, g_layer->control, 1);
  set_rate(t);
  ASurfaceTransaction_apply(t);
  ASurfaceTransaction_delete(t);
}

static void forget_buffers(void) {
  for (int i = 0; i < kBuffers; ++i) {
    if (g_buffers[i].buffer) AHardwareBuffer_release(g_buffers[i].buffer);
    g_buffers[i].buffer = NULL;
  }
}

static void serve(int fd) {
  pthread_mutex_lock(&g_lock);
  pthread_mutex_lock(&g_client_lock);
  g_client = fd;
  ++g_generation;
  g_display_sent_ns = 0;
  memset(g_frame_times, 0, sizeof g_frame_times);
  g_frame_idx = 0;
  pthread_mutex_unlock(&g_client_lock);
  g_on_screen = 0;
  g_layer_shown = 0;
  g_hidden = 0;
  send_showing();
  send_display_refresh();
  pthread_mutex_unlock(&g_lock);
  LOGI("display link: the host is here");
  for (;;) {
    struct DisplayPacket p;
    _Alignas(struct cmsghdr) char control[CMSG_SPACE(sizeof(int) * 4)];
    struct iovec iov = {&p, sizeof p};
    struct msghdr msg = {0};
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control;
    msg.msg_controllen = sizeof control;
    ssize_t n = recvmsg(fd, &msg, MSG_CMSG_CLOEXEC);
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) break;
    int fence = -1;
    size_t descriptors = 0;
    for (struct cmsghdr* c = CMSG_FIRSTHDR(&msg); c; c = CMSG_NXTHDR(&msg, c)) {
      if (c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) continue;
      int count = (int)((c->cmsg_len - CMSG_LEN(0)) / sizeof(int));
      descriptors += count;
      for (int i = 0; i < count; ++i) {
        int got;
        memcpy(&got, CMSG_DATA(c) + i * sizeof(int), sizeof got);
        if (fence < 0) fence = got; else close(got);
      }
    }
    if (n != (ssize_t)sizeof p || (msg.msg_flags & (MSG_TRUNC | MSG_CTRUNC))) {
      if (fence >= 0) close(fence);
      break;
    }
    uint64_t id = (uint64_t)p.b << 32 | p.a;
    if (p.magic == kDisplayBuffer) {
      if (fence >= 0) close(fence);
      AHardwareBuffer* buffer = NULL;
      if (AHardwareBuffer_recvHandleFromUnixSocket(fd, &buffer) != 0 || !buffer) break;
      pthread_mutex_lock(&g_lock);
      int slot = -1;
      for (int i = 0; i < kBuffers; ++i)
        if (g_buffers[i].buffer && g_buffers[i].id == id) slot = i;
      for (int i = 0; slot < 0 && i < kBuffers; ++i)
        if (!g_buffers[i].buffer) slot = i;
      if (slot < 0) slot = (int)(id % kBuffers);
      if (g_buffers[slot].buffer && g_buffers[slot].id == id) {
        // The same buffer again (the host forgets what this end knows while the panel has no
        // surface): the handle held stays. Both carry the buffer's id, which SurfaceFlinger
        // caches the layer's buffers by; releasing the held one would uncache the id while the
        // new handle is sent as cached, and each frame in it would be lost ("invalid buffer id").
        AHardwareBuffer_release(buffer);
        g_buffers[slot].width = p.c, g_buffers[slot].height = p.d;
      } else {
        if (g_buffers[slot].buffer) AHardwareBuffer_release(g_buffers[slot].buffer);
        g_buffers[slot] = (struct Buffer){id, buffer, p.c, p.d};
      }
      pthread_mutex_unlock(&g_lock);
    } else if (p.magic == kDisplayFrame) {
      if (descriptors != ((p.d & kDisplayAcquireFence) != 0)) {
        if (fence >= 0) close(fence);
        break;
      }
      if (id == 0) {
        // The host hides the layer: the panel link's pictures under it show. Its frame stays,
        // released when the next one replaces it. The panel draws the link's pictures again
        // (DisplayLink.onScreen), and is told when the next frame is on the glass, as for the first.
        if (fence >= 0) close(fence);
        pthread_mutex_lock(&g_lock);
        g_hidden = 1;
        g_layer_shown = 0;
        apply(NULL, 0, 0, -1, 0, 0);
        pthread_mutex_unlock(&g_lock);
        continue;
      }
      int skip = superseded(fd);
      int64_t t0 = mono_ns();
      pthread_mutex_lock(&g_lock);
      struct Buffer* b = NULL;
      for (int i = 0; i < kBuffers; ++i)
        if (g_buffers[i].buffer && g_buffers[i].id == id) b = &g_buffers[i];
      int resized = 0;
      const int had_frame = b && g_layer;
      if (had_frame) ++g_frames;
      if (had_frame && !skip) {
        apply(b->buffer, b->width, b->height, fence, p.c, p.d);
        resized = g_size_changed;
        g_size_changed = 0;
        pthread_mutex_unlock(&g_lock);
      } else {
        uint32_t generation = g_generation;
        pthread_mutex_unlock(&g_lock);
        release_frame(generation, p.c, fence, (p.d & kDisplayReleaseFences) != 0);
      }
      // ADPF, every call of it made here on the listener: it created the session, it retargets
      // the panel's rate, and it reports the work this frame took (the copy's apply, or the
      // release handed off). Android 13's updateTargetWorkDuration clears the same sample
      // vectors that reportActualWorkDuration appends to (native/android/performance_hint.cpp),
      // so a setter calling in from the panel's thread would race this one.
      int64_t want;
      pthread_mutex_lock(&g_lock);
      want = display_clamp_period_ns(
          g_hint_target_ns,
          display_refresh_period_ns(atomic_load_explicit(&g_display_rate, memory_order_relaxed)));
      pthread_mutex_unlock(&g_lock);
      // Record active frame flow and retry any EAGAIN-deferred kDisplayRefresh once the socket drains.
      pthread_mutex_lock(&g_client_lock);
      if (had_frame) {
        g_frame_times[g_frame_idx] = t0;
        g_frame_idx = (g_frame_idx + 1) % kDisplayFlowFrames;
      }
      send_display_refresh_locked();
      pthread_mutex_unlock(&g_client_lock);
      if (g_hint_session && want != g_hint_applied_ns && g_hint_update_target &&
          g_hint_update_target(g_hint_session, want) == 0)
        g_hint_applied_ns = want;
      if (g_hint_session && g_hint_report_work) {
        int64_t dt = mono_ns() - t0;
        if (dt > 0) g_hint_report_work(g_hint_session, dt);
      }
      if (resized) tell_java(g_on_frame_size);
    } else {
      if (fence >= 0) close(fence);
      break;
    }
  }
  pthread_mutex_lock(&g_lock);
  pthread_mutex_lock(&g_client_lock);
  g_client = -1;
  ++g_generation;
  g_display_sent_ns = 0;
  memset(g_frame_times, 0, sizeof g_frame_times);
  g_frame_idx = 0;
  // Wake the release worker if it holds a duplicate of this socket.
  shutdown(fd, SHUT_RDWR);
  pthread_mutex_unlock(&g_client_lock);
  pace(0, 0, 0);
  if (g_layer && g_on_screen) {
    SetBufferWithRelease set = buffer_release_api();
    if (set) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      set(t, g_layer->control, NULL, -1, NULL, on_buffer_release);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
  }
  g_on_screen = 0;
  g_layer_shown = 0;
  g_hidden = 0;
  // The size stays: it is the guest's panel, which a new host draws the same, and a panel laid
  // out while no frame is coming (the app coming back to the front) reads it. The next frame is
  // news either way.
  g_size_changed = 1;
  forget_buffers();
  apply(NULL, 0, 0, -1, 0, 0);  // the layer hides: what is under it shows
  pthread_mutex_unlock(&g_lock);
  close(fd);
  LOGI("display link: the host is gone");
}

// Pins the calling thread to the performance clusters (every cpufreq policy faster than
// the slowest by 10%), when there are at least four of those CPUs; a homogeneous host is
// left alone. The mask is intersected with the thread's inherited affinity.
static void pin_to_perf_cores(void) {
  struct { long khz; cpu_set_t mask; } pols[16];
  int npol = 0;
  long min_khz = 0, max_khz = 0;
  DIR* d = opendir("/sys/devices/system/cpu/cpufreq");
  if (!d) return;
  struct dirent* e;
  while ((e = readdir(d)) != NULL && npol < 16) {
    if (strncmp(e->d_name, "policy", 6) != 0) continue;
    char path[256], buf[256];
    snprintf(path, sizeof path, "/sys/devices/system/cpu/cpufreq/%s/cpuinfo_max_freq", e->d_name);
    FILE* f = fopen(path, "r");
    if (!f) continue;
    long khz = 0;
    if (fscanf(f, "%ld", &khz) != 1) khz = 0;
    fclose(f);
    if (khz <= 0) continue;
    snprintf(path, sizeof path, "/sys/devices/system/cpu/cpufreq/%s/related_cpus", e->d_name);
    f = fopen(path, "r");
    if (!f) continue;
    size_t n = fread(buf, 1, sizeof buf - 1, f);
    fclose(f);
    buf[n] = '\0';
    pols[npol].khz = khz;
    CPU_ZERO(&pols[npol].mask);
    const char* p = buf;
    while (*p) {
      while (*p == ' ' || *p == ',' || *p == '\t' || *p == '\n' || *p == '\r') ++p;
      if (!*p) break;
      char* end = NULL;
      long a = strtol(p, &end, 10);
      if (end == p) break;
      p = end;
      long b = (*p == '-') ? strtol(p + 1, &end, 10) : a;
      if (end > p) p = end;
      for (long c = a; c <= b && c >= 0 && c < CPU_SETSIZE; ++c) CPU_SET((int)c, &pols[npol].mask);
    }
    if (CPU_COUNT(&pols[npol].mask) == 0) continue;
    if (min_khz == 0 || khz < min_khz) min_khz = khz;
    if (khz > max_khz) max_khz = khz;
    ++npol;
  }
  closedir(d);
  if (npol < 2 || max_khz <= min_khz + min_khz / 10) return;
  cpu_set_t want;
  CPU_ZERO(&want);
  for (int i = 0; i < npol; ++i)
    if (pols[i].khz > min_khz + min_khz / 20) CPU_OR(&want, &want, &pols[i].mask);
  if (CPU_COUNT(&want) < 4) return;
  cpu_set_t cur, eff;
  if (sched_getaffinity(0, sizeof cur, &cur) != 0) return;
  CPU_AND(&eff, &want, &cur);
  if (CPU_COUNT(&eff) > 0) sched_setaffinity(0, sizeof eff, &eff);
}

static void* listen_main(void* arg) {
  (void)arg;
  setpriority(PRIO_PROCESS, 0, -8);
  pin_to_perf_cores();
  pthread_mutex_lock(&g_lock);
  hint_init_for_tid((int32_t)syscall(SYS_gettid));
  pthread_mutex_unlock(&g_lock);
  struct sockaddr_un sa = {0};
  sa.sun_family = AF_UNIX;
  const size_t n = strlen(IDROID_DISPLAY_LINK_NAME);
  memcpy(sa.sun_path + 1, IDROID_DISPLAY_LINK_NAME, n);
  int ls = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
  if (ls < 0 || bind(ls, (struct sockaddr*)&sa, (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + n)) != 0 ||
      listen(ls, 1) != 0) {
    LOGI("display link: cannot listen: %s", strerror(errno));
    if (ls >= 0) close(ls);
    return NULL;
  }
  for (;;) {
    int fd = accept4(ls, NULL, NULL, SOCK_CLOEXEC);
    if (fd < 0) {
      if (errno == EINTR) continue;
      break;
    }
    serve(fd);
  }
  close(ls);
  return NULL;
}

// The surface the layer lies on (null: none), from the panel's view.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setSurface(JNIEnv* env, jclass cls, jobject surface,
                                                                   jobject parent) {
  if (g_vm == NULL) (*env)->GetJavaVM(env, &g_vm);
  if (g_display_link == NULL) g_display_link = (jclass)(*env)->NewGlobalRef(env, cls);
  if (g_on_frame_size == NULL) {
    g_on_frame_size = (*env)->GetStaticMethodID(env, cls, "onFrameSize", "()V");
    if (g_on_frame_size == NULL) (*env)->ExceptionClear(env);  // no such method: the panel stays as it is
  }
  if (g_on_layer_shown == NULL) {
    g_on_layer_shown = (*env)->GetStaticMethodID(env, cls, "onLayerShown", "()V");
    if (g_on_layer_shown == NULL) (*env)->ExceptionClear(env);
  }
  pthread_mutex_lock(&g_lock);
  // The parent the layer lies on: the view's own control (Android 14's bridge from
  // SurfaceView.getSurfaceControl()), else a host layer of ours on the window.
  ANativeWindow* new_window = NULL;
  ASurfaceControl* new_parent = NULL;
  int new_owned = 0;
  if (surface) {
    if (parent) {
      ASurfaceControl* (*from_java)(JNIEnv*, jobject) = dlsym(RTLD_DEFAULT, "ASurfaceControl_fromJava");
      if (from_java) new_parent = from_java(env, parent);
    }
    if (!new_parent) {
      new_window = ANativeWindow_fromSurface(env, surface);
      if (new_window) new_parent = ASurfaceControl_createFromWindow(new_window, "iDroid panel host");
      if (new_parent) new_owned = 1;
      else if (new_window) { ANativeWindow_release(new_window); new_window = NULL; }
    }
  }
  if (g_layer && new_parent) {
    // Move the live buffer-bearing layer onto the new output parent atomically so an
    // active or idle frame keeps its buffer ownership and fences across display switches.
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    if (new_owned) {
      ASurfaceTransaction_setVisibility(t, new_parent, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
      ASurfaceTransaction_setZOrder(t, new_parent, 1);
    }
    ASurfaceTransaction_reparent(t, g_layer->control, new_parent);
    if (g_cursor_control) ASurfaceTransaction_reparent(t, g_cursor_control, new_parent);
    if (g_parent && g_parent_owned) ASurfaceTransaction_reparent(t, g_parent, NULL);
    g_rate_set = 0;  // a new display surface may target a different refresh rate
    set_shown(t);
    set_rate(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
    if (g_parent) ASurfaceControl_release(g_parent);
    if (g_window) ANativeWindow_release(g_window);
    g_parent = new_parent;
    g_window = new_window;
    g_parent_owned = new_owned;
  } else {
    if (g_layer) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      SetBufferWithRelease set = buffer_release_api();
      if (set && g_on_screen) set(t, g_layer->control, NULL, -1, NULL, on_buffer_release);
      if (g_cursor_control) {
        ASurfaceTransaction_setVisibility(t, g_cursor_control, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
        ASurfaceTransaction_reparent(t, g_cursor_control, NULL);
        ASurfaceControl_release(g_cursor_control);
        g_cursor_control = NULL;
      }
      ASurfaceTransaction_reparent(t, g_layer->control, NULL);
      if (g_parent && g_parent_owned) ASurfaceTransaction_reparent(t, g_parent, NULL);
      if (!set && g_on_screen && g_client >= 0) {
        // Removing the layer is the transaction that releases its last buffer.
        struct Shown* shown = malloc(sizeof *shown);
        *shown = (struct Shown){g_generation, g_on_screen_seq, 1, g_layer};
        ++g_layer->holds;
        ASurfaceTransaction_setOnComplete(t, shown, on_complete);
      }
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
      layer_drop(g_layer);
      g_layer = NULL;
    } else if (g_parent && g_parent_owned) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      ASurfaceTransaction_reparent(t, g_parent, NULL);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
    if (g_parent) {
      ASurfaceControl_release(g_parent);
      g_parent = NULL;
    }
    if (g_window) {
      ANativeWindow_release(g_window);
      g_window = NULL;
    }
    g_parent_owned = 0;
    g_on_screen = 0;
    g_layer_shown = 0;
    g_hidden = 0;
    if (new_parent) {
      ASurfaceControl* control = ASurfaceControl_create(new_parent, "iDroid panel");
      if (control) {
        g_layer = calloc(1, sizeof *g_layer);
        g_layer->control = control;
        g_layer->holds = 1;
        g_parent = new_parent;
        g_window = new_window;
        g_parent_owned = new_owned;
        attach_cursor_image();
        if (new_owned) {
          ASurfaceTransaction* t = ASurfaceTransaction_create();
          ASurfaceTransaction_setVisibility(t, g_parent, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
          ASurfaceTransaction_setZOrder(t, g_parent, 1);
          ASurfaceTransaction_apply(t);
          ASurfaceTransaction_delete(t);
        }
      } else {
        ASurfaceControl_release(new_parent);
        if (new_window) ANativeWindow_release(new_window);
      }
    } else if (new_window) {
      ANativeWindow_release(new_window);
    }
    g_rate_set = 0;  // a new layer has no rate yet
  }
  g_has_surface = (surface != NULL);
  pace(0, 0, 0);
  send_showing();
  if (!g_started) {
    g_on_commit = dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setOnCommit");
    g_started = 1;
    pthread_t t;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    pthread_create(&t, &attr, listen_main, NULL);
    pthread_attr_destroy(&attr);
  }
  pthread_mutex_unlock(&g_lock);
}

JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setPacing(JNIEnv* env, jclass cls, jlong period_ns,
                                                                   jlong duration_ns, jboolean drag) {
  (void)env;
  (void)cls;
  if (g_on_commit) pace(period_ns, duration_ns, drag);
}

// How many pictures a second the host sends at most.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setFrameRate(JNIEnv* env, jclass cls, jfloat hz) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  g_rate = hz;
  // Only recorded here: the listener applies a changed target before the next frame it
  // reports (g_hint_applied_ns), so the session's calls stay on that one thread.
  if (hz > 10.0f) g_hint_target_ns = (int64_t)(1000000000.0 / hz);
  if (g_layer && g_rate != g_rate_set) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    set_rate(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  pthread_mutex_unlock(&g_lock);
}

// The panel's rectangle on the surface, in its pixels, and whether the panel is on.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setPanel(JNIEnv* env, jclass cls, jint left, jint top,
                                                                   jint width, jint height, jint quarter_turns,
                                                                   jboolean on) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  g_left = left, g_top = top, g_width = width, g_height = height;
  int32_t new_transform = transform_for_quarter_turns(quarter_turns);
  // [黑边裁剪 / custom] 旋转方向变了则黑边方向也变：清掉裁剪值与迟滞状态，
  // 并把 g_crop_w 置 0 强制下一帧 apply 走 size_changed 分支立即重新检测（横竖屏都重建）。
  if (new_transform != g_transform) {
    g_crop_w = 0;
    g_crop_valid = 0;
    g_crop_fail = g_crop_hit = 0;
  }
  g_transform = new_transform;
  g_shown = on;
  if (!on) pace(0, 0, 0);
  if (g_layer) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    if (g_on_screen && g_width > 0 && g_height > 0) {
      // [custom13] 与 apply() 一致：仅竖屏且裁剪有效才裁；旋转态 source 用完整 buffer。
      int do_crop = g_crop_valid && (g_transform == ANATIVEWINDOW_TRANSFORM_IDENTITY);
      ARect source = {0, do_crop ? g_crop_top : 0, (int32_t)g_frame_width,
                      (int32_t)g_frame_height - (do_crop ? g_crop_bottom : 0)};
      ARect dest = {g_left, g_top, g_left + g_width, g_top + g_height};
      ASurfaceTransaction_setGeometry(t, g_layer->control, &source, &dest, g_transform);
    }
    set_shown(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  pthread_mutex_unlock(&g_lock);
}

// How much the layer shows, from 0 (hidden) to 1: the panel fades in over the boot animation.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setAlpha(JNIEnv* env, jclass cls, jfloat alpha) {
  (void)env;
  (void)cls;
  if (alpha < 0) alpha = 0;
  if (alpha > 1) alpha = 1;
  pthread_mutex_lock(&g_lock);
  if (alpha != g_alpha) {
    g_alpha = alpha;
    if (g_layer) {
      ASurfaceTransaction* t = ASurfaceTransaction_create();
      set_shown(t);
      ASurfaceTransaction_apply(t);
      ASurfaceTransaction_delete(t);
    }
  }
  pthread_mutex_unlock(&g_lock);
}

// How many frames the host has sent: the panel tells from them when iOS's screen moves.
JNIEXPORT jlong JNICALL Java_dev_idroid_panel_DisplayLink_frameCount(JNIEnv* env, jclass cls) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  int64_t n = g_frames;
  pthread_mutex_unlock(&g_lock);
  return n;
}

// The size of the picture the host's frames carry, as the last one said it, in one read: width
// in the high half, height in the low, and 0 where none has come. Under hardware rendering no
// frame reaches PanelView's bitmap, so this is what its layout reads the panel's shape from.
JNIEXPORT jlong JNICALL Java_dev_idroid_panel_DisplayLink_frameSizeNative(JNIEnv* env, jclass cls) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  jlong size = (jlong)g_frame_width << 32 | (jlong)g_frame_height;
  pthread_mutex_unlock(&g_lock);
  return size;
}

// Whether the layer's first transaction has completed on SurfaceFlinger.
JNIEXPORT jboolean JNICALL Java_dev_idroid_panel_DisplayLink_onScreenNative(JNIEnv* env, jclass cls) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  jboolean shown = g_layer_shown ? JNI_TRUE : JNI_FALSE;
  pthread_mutex_unlock(&g_lock);
  return shown;
}

JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setCursorImage(
    JNIEnv* env, jclass cls, jint width, jint height, jbyteArray rgba) {
  (void)cls;
  if (!rgba || width <= 0 || height <= 0 || width > 1024 || height > 1024) return;
  const jsize need = width * height * 4;
  if ((*env)->GetArrayLength(env, rgba) < need) return;
  jbyte* bytes = (*env)->GetByteArrayElements(env, rgba, NULL);
  if (!bytes) return;

  // Allocate a fresh buffer for each bitmap change so rapid cursor changes never overwrite
  // a buffer SurfaceFlinger has not yet finished presenting.
  AHardwareBuffer* buf = NULL;
  AHardwareBuffer_Desc desc = {
      .width = (uint32_t)width,
      .height = (uint32_t)height,
      .layers = 1,
      .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
      .usage = AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
               AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY,
  };
  int copied = 0;
  if (AHardwareBuffer_allocate(&desc, &buf) == 0 && buf) {
    AHardwareBuffer_Desc info = {0};
    AHardwareBuffer_describe(buf, &info);
    void* mapped = NULL;
    if (AHardwareBuffer_lock(buf, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &mapped) == 0 &&
        mapped) {
      const size_t row_bytes = (size_t)width * 4;
      const size_t dst_stride = (size_t)info.stride * 4;
      const uint8_t* src = (const uint8_t*)bytes;
      uint8_t* dst = (uint8_t*)mapped;
      for (jint y = 0; y < height; ++y) {
        memcpy(dst + (size_t)y * dst_stride, src + (size_t)y * row_bytes, row_bytes);
      }
      AHardwareBuffer_unlock(buf, NULL);
      copied = 1;
    }
    if (!copied) {
      AHardwareBuffer_release(buf);
      buf = NULL;
    }
  }
  (*env)->ReleaseByteArrayElements(env, rgba, bytes, JNI_ABORT);
  if (!copied) return;

  pthread_mutex_lock(&g_lock);
  if (g_cursor_buffer) AHardwareBuffer_release(g_cursor_buffer);
  g_cursor_buffer = buf;
  g_cursor_img_w = (uint32_t)width;
  g_cursor_img_h = (uint32_t)height;
  attach_cursor_image();
  pthread_mutex_unlock(&g_lock);
}

JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setCursorPos(
    JNIEnv* env, jclass cls, jint x, jint y, jint w, jint h, jint panel_w, jint panel_h,
    jboolean visible) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_lock);
  g_cursor_x = x;
  g_cursor_y = y;
  g_cursor_w = w;
  g_cursor_h = h;
  g_cursor_panel_w = panel_w > 0 ? (uint32_t)panel_w : 0;
  g_cursor_panel_h = panel_h > 0 ? (uint32_t)panel_h : 0;
  g_cursor_visible = visible ? 1 : 0;
  if (g_cursor_control) {
    ASurfaceTransaction* t = ASurfaceTransaction_create();
    set_cursor_state(t);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  pthread_mutex_unlock(&g_lock);
}

// Whether a system listens at the panel link's socket (Kernel.panelAnswers): it takes the
// connection, or its queue is full (EAGAIN: a nonblocking connect to a Unix socket never
// waits for one). The socket is in the app's private directory; a peer that answers is
// checked to be this app's user all the same.
JNIEXPORT jboolean JNICALL Java_dev_idroid_panel_DisplayLink_listeningNative(JNIEnv* env, jclass cls,
                                                                            jstring path) {
  (void)cls;
  struct sockaddr_un addr = {.sun_family = AF_UNIX};
  const char* chars = (*env)->GetStringUTFChars(env, path, NULL);
  if (!chars) return JNI_FALSE;
  const size_t n = strlen(chars);
  const int fits = n < sizeof addr.sun_path;
  if (fits) memcpy(addr.sun_path, chars, n + 1);
  (*env)->ReleaseStringUTFChars(env, path, chars);
  if (!fits) return JNI_FALSE;
  int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
  if (fd < 0) return JNI_FALSE;
  jboolean answers = JNI_FALSE;
  if (connect(fd, (struct sockaddr*)&addr, sizeof addr) == 0) {
    struct ucred peer;
    socklen_t len = sizeof peer;
    if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &peer, &len) == 0 && peer.uid == getuid()) answers = JNI_TRUE;
  } else if (errno == EAGAIN) {
    answers = JNI_TRUE;
  }
  close(fd);
  return answers;
}

// Live presented refresh rate of the physical Android display (bounded by its active mode),
// used to relax ADPF targets under thermal or power caps without reacting to idle LTPO dips.
JNIEXPORT void JNICALL Java_dev_idroid_panel_DisplayLink_setDisplayRefreshRate(
    JNIEnv* env, jclass cls, jint display_id, jfloat mode_hz, jfloat live_hz, jboolean capped) {
  (void)env;
  (void)cls;
  pthread_mutex_lock(&g_client_lock);
  int switched = 0;
  const float hz = display_update_refresh_state(&g_display_state, display_id, mode_hz, live_hz,
                                                capped ? 1 : 0, frames_flowing_locked(mono_ns()),
                                                &switched);
  if (switched) {
    memset(g_frame_times, 0, sizeof g_frame_times);
    g_frame_idx = 0;
  }
  if (display_refresh_period_ns(hz) > 0) {
    atomic_store_explicit(&g_display_rate, hz, memory_order_relaxed);
    send_display_refresh_locked();
  }
  pthread_mutex_unlock(&g_client_lock);
}
