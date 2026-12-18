// SPDX-License-Identifier: GPL-3.0-or-later

#include "identity.h"

#include <fcntl.h>
#include <unistd.h>

#include <cstdio>
#include <initializer_list>
#include <cstdlib>
#include <cstring>

#include "path.h"

namespace idroid::identity {
namespace {

Identity g_id;
bool g_loaded = false;
unsigned g_scale = 3;

// [custom] simulated device model (--device-model). Applied at the end of get().
bool g_model_override_set = false;
char g_model_override[32];

// [custom] Apple model identifier -> (board, target_type, cpufamily).
// CPAC.. values are the real hw.cpufamily constants: A15 0xda33d83d, A16 0x8765edea,
// A17/A18 use the A16 family value as the closest known one (no published constant).
struct ModelInfo { const char* machine; const char* board; const char* target; uint32_t cpufamily; };
static const ModelInfo kModels[] = {
    {"iPhone14,7",  "D27AP", "D27", 0xda33d83du},  // iPhone 14 (A15) - default
    {"iPhone15,2",  "D73AP", "D73", 0x8765edeau},  // iPhone 14 Pro (A16)
    {"iPhone15,3",  "D74AP", "D74", 0x8765edeau},  // iPhone 14 Pro Max (A16)
    {"iPhone16,1",  "D83AP", "D83", 0x8765edeau},  // iPhone 15 Pro (A17 Pro)
    {"iPhone16,2",  "D84AP", "D84", 0x8765edeau},  // iPhone 15 Pro Max (A17 Pro)
    {"iPhone17,1",  "D93AP", "D93", 0x8765edeau},  // iPhone 16 Pro (A18 Pro)
    {"iPhone17,2",  "D94AP", "D94", 0x8765edeau},  // iPhone 16 Pro Max (A18 Pro)
    {"iPhone18,2",  "D84AP", "D84", 0x8765edeau},  // iPhone 17 Pro Max
};

void set(char* dst, size_t cap, const char* v) { snprintf(dst, cap, "%s", v); }

void apply(const char* k, const char* v) {
  if (!*v) return;
  if (!strcmp(k, "machine")) set(g_id.machine, sizeof g_id.machine, v);
  else if (!strcmp(k, "board")) set(g_id.board, sizeof g_id.board, v);
  else if (!strcmp(k, "target_type")) set(g_id.target_type, sizeof g_id.target_type, v);
  else if (!strcmp(k, "hostname")) set(g_id.hostname, sizeof g_id.hostname, v);
  else if (!strcmp(k, "os_build")) set(g_id.os_build, sizeof g_id.os_build, v);
  else if (!strcmp(k, "os_version")) set(g_id.os_version, sizeof g_id.os_version, v);
  else if (!strcmp(k, "kern_version")) set(g_id.kern_version, sizeof g_id.kern_version, v);
  else if (!strcmp(k, "panel_width")) g_id.panel_width = static_cast<uint32_t>(atoi(v));
  else if (!strcmp(k, "panel_height")) g_id.panel_height = static_cast<uint32_t>(atoi(v));
  else if (!strcmp(k, "panel_ppi")) g_id.panel_ppi = static_cast<uint32_t>(atoi(v));
}

// [custom] Apply the recorded override to g_id after the identity file is read.
void apply_model_override() {
  if (!g_model_override_set) return;
  for (const auto& m : kModels) {
    if (!strcmp(m.machine, g_model_override)) {
      set(g_id.machine, sizeof g_id.machine, m.machine);
      set(g_id.board, sizeof g_id.board, m.board);
      set(g_id.target_type, sizeof g_id.target_type, m.target);
      g_id.cpufamily = m.cpufamily;
      return;
    }
  }
}

}  // namespace

// [custom] Validates the identifier against the known-model table and records it.
bool set_device_model(const char* model) {
  if (!model || !*model) return false;
  for (const auto& m : kModels) {
    if (!strcmp(m.machine, model)) {
      snprintf(g_model_override, sizeof g_model_override, "%s", model);
      g_model_override_set = true;
      return true;
    }
  }
  return false;
}

// [custom] Whether a model override is active.
bool model_overridden() { return g_model_override_set; }

const Identity& get() {
  if (g_loaded) return g_id;
  g_loaded = true;
  // [custom] All returns go through finish() so --device-model applies on every path.
  auto finish = [&]() -> const Identity& {
    apply_model_override();
    if (!g_id.panel_width || !g_id.panel_height || !g_id.panel_ppi) {
      Identity phone;
      g_id.panel_width = phone.panel_width, g_id.panel_height = phone.panel_height, g_id.panel_ppi = phone.panel_ppi;
    }
    return g_id;
  };
  char hp[path::kMax];
  if (path::resolve("/System/Library/Caches/idroid/identity", true, hp) != 0) return finish();
  int fd = open(hp, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return finish();
  char buf[2048];
  ssize_t n = read(fd, buf, sizeof buf - 1);
  close(fd);
  if (n <= 0) return finish();
  buf[n] = 0;
  for (char* line = buf; line && *line;) {
    char* nl = strchr(line, '\n');
    if (nl) *nl = 0;
    if (char* eq = strchr(line, '=')) {
      *eq = 0;
      apply(line, eq + 1);
    }
    line = nl ? nl + 1 : nullptr;
  }
  return finish();
}

unsigned display_scale() { return g_scale; }

bool configure_display(const char* spec) {
  if (!phone()) return false;
  // PhoneDisplay rounds to even points from the stock aspect through 21:9. Its WIDTHS are
  // these (PhoneDisplayTest and tests/host/identitytest.cpp check both sides).
  unsigned w, h, scale;
  if (sscanf(spec, "%4ux%4u@%1u", &w, &h, &scale) != 3) return false;
  for (unsigned points : {320u, 346u, 360u, 390u, 406u, 460u, 520u}) {
    if ((scale == 2 || scale == 3) && w == points * scale && h % (2 * scale) == 0 &&
        h >= 2 * ((points * 422 + 195) / 390) * scale && h <= 2 * ((points * 7 + 3) / 6) * scale) {
      char mode[32];
      snprintf(mode, sizeof mode, "%ux%u@%u", w, h, scale);
      if (strcmp(spec, mode)) continue;
      g_id.panel_width = w;
      g_id.panel_height = h;
      g_id.panel_ppi = (460 * w + 585) / 1170;
      g_scale = scale;
      return true;
    }
  }
  return false;
}

bool phone() { return strncmp(get().machine, "iPhone", 6) == 0; }
bool watch() { return strncmp(get().machine, "Watch", 5) == 0; }
bool mac() { return strncmp(get().machine, "Mac", 3) == 0; }

bool ios() { return phone() || strncmp(get().machine, "iPad", 4) == 0; }

}  // namespace idroid::identity
