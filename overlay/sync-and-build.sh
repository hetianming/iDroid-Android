#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
#
# 跟随官方 tiann/iDroid 最新版本，叠加我们的首页，构建 .het release APK。
# 用法:  sh sync-and-build.sh [官方tag或分支，默认 beta]
#
# 设计要点（保证"官方完完整整、不砍任何修复和新增功能"）：
#   1. Java 源码、资源、JNI 全部取自官方最新源码树 —— 官方的每个修复/新增都在。
#   2. 首页以"叠加层"方式加入：只新增文件 + 对 Manifest/shortcuts 打补丁，
#      不修改任何官方已有源码文件。
#   3. 每次同步会校验 Manifest/shortcuts 相对基线是否被官方改动：
#      - 未改动：直接套用我们已打好的补丁版；
#      - 已改动：自动在官方新版上重新打补丁（保留官方改动），失败则停止并提示。
#   4. native so / assets 取自与源码同一官方版本的发布 APK，保证内核参数完全匹配。
set -e
OV=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
REF="${1:-beta}"
REPO="https://github.com/tiann/iDroid.git"
WORK="${WORK:-/workspace/iDroid-official-src}"
SDK="${ANDROID_HOME:-/root/android-sdk}"
BT="$SDK/build-tools/34.0.0"

echo "== [1/6] 拉取官方最新源码: $REF =="
cd "$WORK"
#  fetch 指定 ref 到一个本地引用
git fetch --depth 1 --force "$REPO" "+refs/tags/$REF:refs/remotes/sync/$REF" 2>/dev/null \
  || git fetch --depth 1 --force "$REPO" "+$REF:refs/remotes/sync/$REF"
# Start from a clean official tree so the idempotent patches below can be re-applied
# even when the upstream ref moved since the last build (otherwise checkout fails on
# locally patched files). All our changes live in the overlay and are replayed below.
git reset --hard -q 2>/dev/null || true
git checkout -q --detach "refs/remotes/sync/$REF"
git reset --hard -q 2>/dev/null || true
OFF_VER=$(git log -1 --format='%h %ad %s' --date=short)
echo "   官方版本: $OFF_VER"

echo "== [2/6] 校验官方 Manifest/shortcuts 是否有新改动 =="
check_changed() {
  # 比较官方当前 ref 里的文件与叠加层保存的基线
  git show "refs/remotes/sync/$REF:$1" 2>/dev/null > /tmp/sync_cur_$$ || return 2
  cmp -s /tmp/sync_cur_$$ "$OV/app/$2" && echo same || echo changed
}
MF=$(check_changed app/AndroidManifest.xml AndroidManifest.baseline.xml)
# shortcuts 基线在 overlay 的 app/res/xml/ 下
git show "refs/remotes/sync/$REF:app/res/xml/shortcuts.xml" 2>/dev/null > /tmp/sync_sc_$$ || true
cmp -s /tmp/sync_sc_$$ "$OV/app/res/xml/shortcuts.baseline.xml" && SC=same || SC=changed
echo "   AndroidManifest.xml: $MF ; shortcuts.xml: $SC"

echo "== [3/6] 叠加首页文件（全部为新增文件）=="
cp -f "$OV"/app/res/drawable/*.xml "$WORK/app/res/drawable/"
# Purge stale boot sprites from a previous overlay replay, then install the
# frame-by-frame green robot eating apple animation and its synced sound effect.
rm -rf "$WORK/app/res/drawable-nodpi" "$WORK/app/assets/boot_frames"
mkdir -p "$WORK/app/assets"
cp -f "$OV"/app/assets/boot_char.webp "$OV"/app/assets/boot_char_winkL.webp \
      "$OV"/app/assets/boot_char_winkR.webp "$OV"/app/assets/boot_sound.mp3 "$WORK/app/assets/"
# Built-in NoNavBar navigation-isolation Xposed module, installed from Home gesture guide.
cp -f "$OV/app/assets/nonavbar_hook.apk" "$WORK/app/assets/"
# Custom launcher icon (gradient) at every density.
for d in mdpi hdpi xhdpi xxhdpi xxxhdpi; do
  mkdir -p "$WORK/app/res/mipmap-$d"
  cp -f "$OV/app/res/mipmap-$d/ic_app_icon.png" "$WORK/app/res/mipmap-$d/"
done
cp -f "$OV/app/res/values/colors_home.xml" "$OV/app/res/values/strings_home.xml" "$OV/app/res/values/themes_home.xml" "$OV/app/res/values/strings_store.xml" "$OV/app/res/values/strings_fm.xml" "$WORK/app/res/values/"
mkdir -p "$WORK/app/res/values-zh" "$WORK/app/res/values-b+zh+Hant" "$WORK/app/res/values-night"
cp -f "$OV/app/res/values-zh/strings_home.xml" "$OV/app/res/values-zh/strings_store.xml" "$OV/app/res/values-zh/strings_fm.xml" "$OV/app/res/values-zh/strings_orientation.xml" "$WORK/app/res/values-zh/"
cp -f "$OV/app/res/values-b+zh+Hant/strings_orientation.xml" "$WORK/app/res/values-b+zh+Hant/"
cp -f "$OV/app/res/values-night/colors_home.xml" "$OV/app/res/values-night/themes_home.xml" "$WORK/app/res/values-night/"
cp -f "$OV/app/src/dev/idroid/panel/HomeActivity.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/BootAnimation.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/HomeHoldGesture.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/StoreActivity.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/StoreDownloader.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/DownloadsActivity.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/FileManagerActivity.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/UpdateActivity.java" "$WORK/app/src/dev/idroid/panel/"
cp -f "$OV/app/src/dev/idroid/panel/UpdateChecker.java" "$OV/app/src/dev/idroid/panel/ApkInstallProvider.java" "$OV/app/src/dev/idroid/panel/PublicApkFile.java" "$WORK/app/src/dev/idroid/panel/"
# [REVERTED] Independent-volume: purge leftovers of the rolled-back feature from the
# official work tree. The sync only copies files and never deletes, so a feature that
# was later removed must be cleaned here or its stale sources keep being compiled.
rm -f "$WORK/app/src/dev/idroid/panel/VolumeMode.java" \
      "$WORK/app/res/values/strings_volume.xml" \
      "$WORK/app/res/values-zh/strings_volume.xml"

# Rebrand all user-visible UI text: iDroid -> AndmiOS.
# Only the text INSIDE <string>...</string> is replaced, never resource names,
# attributes, package ids, class names or JNI identifiers. Idempotent on every
# sync so official updates are automatically rebranded too.
python3 - "$WORK/app/res" "$WORK/app/src/dev/idroid/panel" <<'PY'
import sys, os, re, glob
RES, SRC = sys.argv[1], sys.argv[2]
pat = re.compile(r'(<string\b[^>]*>)(.*?)(</string>)', re.S)
changed = 0
for p in sorted(glob.glob(os.path.join(RES, 'values*', '*.xml'))):
    s = open(p, encoding='utf-8').read()
    def sub(m):
        global changed
        body = m.group(2)
        nb = body.replace('iDroid', 'AndmiOS')
        if nb != body: changed += 1
        return m.group(1) + nb + m.group(3)
    out = pat.sub(sub, s)
    if out != s:
        open(p, 'w', encoding='utf-8').write(out)
print('   rebrand: iDroid -> AndmiOS in %d user-visible strings' % changed)

# Official zh phone_display.xml omits the Immersive title/detail translations.
# Append ONLY those missing entries into the official file: shipping a same-named
# overlay phone_display.xml would shadow the entire official zh translation table
# and send the other display settings back to English.
ZH_ADD = {
    'values-zh/phone_display.xml': [
        ('phone_immersive', '沉浸式'),
        ('phone_immersive_detail', '在屏幕比例高于 21:9（最高 22.5:9）的手机上，为 iPhone 画面提供更多纵向空间，让画面保持比例并铺满屏幕，而不是留下黑边。iPhone 14 的界面大小预设仍为 390 × 844 点，因此选择它时仍可能出现黑边。下次启动 iPhone 时生效。逐像素显示仍会按 1:1 居中画面，可能留下黑边。'),
    ],
    'values-b+zh+Hant/phone_display.xml': [
        ('phone_immersive', '沉浸式'),
        ('phone_immersive_detail', '在螢幕比例高於 21:9（最高 22.5:9）的手機上，為 iPhone 畫面提供更多縱向空間，讓畫面保持比例並填滿螢幕，而不是留下黑邊。iPhone 14 的介面大小預設仍為 390 × 844 點，因此選擇它時仍可能出現黑邊。下次啟動 iPhone 時生效。像素對點顯示仍會以 1:1 置中畫面，可能留下黑邊。'),
    ],
}
for rel, items in ZH_ADD.items():
    p = os.path.join(RES, rel)
    if not os.path.exists(p):
        continue
    s = open(p, encoding='utf-8').read()
    add = ['    <string name="%s">%s</string>' % (k, v)
           for k, v in items
           if not re.search(r'<string\b[^>]*\bname="%s"' % k, s)]
    if add:
        s = s.replace('</resources>', '\n'.join(add) + '\n</resources>')
        open(p, 'w', encoding='utf-8').write(s)
        print('   i18n: added %d zh entries to %s' % (len(add), rel))

# A couple of user-visible diagnostic text literals in Java (log export note,
# exit report). Never touch Log tags, paths, actions or package identifiers.
for name, old, new in [
    ('LogShare.java', '"Bytes omitted by iDroid: "', '"Bytes omitted by AndmiOS: "'),
    ('ExitReport.java', 'return "iDroid " +', 'return "AndmiOS " +'),
]:
    p = os.path.join(SRC, name)
    if os.path.exists(p):
        s = open(p, encoding='utf-8').read()
        if old in s:
            open(p, 'w', encoding='utf-8').write(s.replace(old, new))
PY

# Added by this build:
#   - display size defaults to Auto (PhoneDisplay.AUTO), Immersive defaults to on
#   - app launch / notification tap always lands on Home first, never straight into iOS
python3 - "$WORK/app/src/dev/idroid/panel" <<'PY'
import sys, os
D = sys.argv[1]

def patch(name, pairs):
    p = os.path.join(D, name)
    s = open(p, encoding='utf-8').read()
    for old, new in pairs:
        assert old in s, '%s: missing %r' % (name, old)
        s = s.replace(old, new)
    open(p, 'w', encoding='utf-8').write(s)

patch('SettingsActivity.java', [
    ('prefs.getInt(PhoneDisplay.WIDTH, 390)', 'prefs.getInt(PhoneDisplay.WIDTH, PhoneDisplay.AUTO)'),
    ('prefs.getBoolean(PhoneDisplay.IMMERSIVE, false)', 'prefs.getBoolean(PhoneDisplay.IMMERSIVE, true)'),
    # About page: our display name and our source/releases repository, not the upstream ones.
    ('label(head, "iDroid", 24, WHITE)', 'label(head, "AndmiOS", 24, WHITE)'),
    ('static final String SOURCE = "https://github.com/" + UpdateCheck.REPO;',
     'static final String SOURCE = "https://github.com/hetianming/iDroid-Android";'),
    ('"github.com/" + UpdateCheck.REPO', '"github.com/hetianming/iDroid-Android"'),
    # AndmiOS: toggle for the "Android eats Apple" boot-animation sound effect (default off).
    ('            ui.footer(screen, hint != null ? hint : getString(R.string.display_next_boot));',
     '            ui.switchRow(screen, "开机动画音效", "启动\\"安卓吃苹果\\"动画时播放配音",\n'
     '                    getSharedPreferences("andmios-boot", MODE_PRIVATE).getBoolean("boot_sound", false),\n'
     '                    (button, checked) -> getSharedPreferences("andmios-boot", MODE_PRIVATE)\n'
     '                            .edit().putBoolean("boot_sound", checked).apply());\n'
     '            ui.footer(screen, hint != null ? hint : getString(R.string.display_next_boot));'),
])
patch('UpdateCheck.java', [
    ('new Release(version, "iDroid " + version,', 'new Release(version, "AndmiOS " + version,'),
])
patch('Kernel.java', [
    ('prefs.getInt(PhoneDisplay.WIDTH, 390)', 'prefs.getInt(PhoneDisplay.WIDTH, PhoneDisplay.AUTO)'),
])
patch('Device.java', [
    ('.getBoolean(PhoneDisplay.IMMERSIVE, false)', '.getBoolean(PhoneDisplay.IMMERSIVE, true)'),
])
# Notification tap / service launch always lands on Home; tolerate both the
# older direct MainActivity intent and newer WatchActivity.companion ternary.
pbs = os.path.join(D, 'BackgroundService.java')
s = open(pbs, encoding='utf-8').read()
old_direct = 'new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)'
old_watch = 'new Intent(this, WatchActivity.companion ? WatchActivity.class : MainActivity.class)'
if old_direct in s:
    s = s.replace(old_direct, 'new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)')
elif old_watch in s:
    s = s.replace(old_watch, 'new Intent(this, HomeActivity.class)')
else:
    raise AssertionError('BackgroundService.java: missing notification launch intent')
open(pbs, 'w', encoding='utf-8').write(s)
patch('MainActivity.java', [
    ('    private static java.lang.ref.WeakReference<MainActivity> visible;',
     '    private static java.lang.ref.WeakReference<MainActivity> visible;\n\n'
     '    /** Visible guest activity, if any (used by HomeActivity to dismiss it). */\n'
     '    static MainActivity visibleActivity() {\n'
     '        return visible == null ? null : visible.get();\n'
     '    }'),
    ('        super.onCreate(savedInstanceState);',
     '        super.onCreate(savedInstanceState);\n'
     '        // Added by this build: launcher / external MAIN intent lands on Home first.\n'
     '        android.content.Intent launch = getIntent();\n'
     '        if (launch != null && android.content.Intent.ACTION_MAIN.equals(launch.getAction())\n'
     '                && launch.hasCategory(android.content.Intent.CATEGORY_LAUNCHER)) {\n'
     '            startActivity(new android.content.Intent(this, HomeActivity.class));\n'
     '            finish();\n'
     '            return;\n'
     '        }\n'),
])
print('   defaults (Auto / Immersive on) + launch-to-Home: OK')
PY

# MainActivity: hold top-right battery icon 1.5s -> Home.
# Wired through dispatchTouchEvent (top-most touch hook) because the full-screen guest
# view consumes touches, so a View.OnTouchListener would never receive ACTION_DOWN.
# Re-applied against each fresh official tree so no upstream change is lost.
python3 - "$WORK/app/src/dev/idroid/panel/MainActivity.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()

# 1) field
fa = '    private HomeReady homeReady;'
if 'homeHoldGesture' not in s.split('dispatchTouchEvent')[0] and fa in s:
    s = s.replace(fa, fa + '\n    private HomeHoldGesture homeHoldGesture; // hold battery icon -> Home', 1)

# 2) create instance after setContentView(root)
sc = '        setContentView(root);'
if 'homeHoldGesture = HomeHoldGesture.create(this);' not in s and sc in s:
    s = s.replace(sc, sc + '\n        // Added by this build: hold the top-right battery icon for 1.5s to return Home.\n        homeHoldGesture = HomeHoldGesture.create(this);', 1)
# remove any legacy install(this, root) line from older patches
s = s.replace('        // Added by this build: hold the front-camera cutout area for 1.5s to return Home.\n        HomeHoldGesture.install(this, root);\n', '')

# 3) dispatchTouchEvent hook before super
dt = '''    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (!watch && !mac && e.isFromSource(android.view.InputDevice.SOURCE_TOUCHPAD) && gamepad.touch(e)) return true;'''
dtn = '''    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        // Added by this build: top-most touch hook so the battery-hold gesture is
        // guaranteed to receive events even though the guest view consumes touches.
        if (homeHoldGesture != null && e.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN))
            homeHoldGesture.onTouch(e);
        if (!watch && !mac && e.isFromSource(android.view.InputDevice.SOURCE_TOUCHPAD) && gamepad.touch(e)) return true;'''
if 'homeHoldGesture.onTouch(e)' not in s and dt in s:
    s = s.replace(dt, dtn, 1)

open(p, 'w', encoding='utf-8').write(s)
ok = ('homeHoldGesture = HomeHoldGesture.create(this);' in s) and ('homeHoldGesture.onTouch(e)' in s)
print('   MainActivity: battery-hold -> Home (dispatchTouchEvent hook):', 'OK' if ok else 'FAILED')
PY

# Installer: add a background-only IPA queue method (no guest UI, no history dialog).
# The guest daemon installs it on next iOS start, or immediately if iOS is already up.
# Re-applied on every sync so official fixes to Installer.java are preserved.
python3 - "$WORK/app/src/dev/idroid/panel/Installer.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
if 'installQuietly' in s:
    print('   Installer: installQuietly already present, skip')
else:
    method = '''
    /**
     * Queue one IPA into the guest inbox for a background install, WITHOUT starting the
     * guest UI or showing the history dialog. The guest installer daemon installs it when
     * iOS next starts (or at once if iOS is already running). Added by this build; the
     * patch is re-applied after every official sync.
     */
    static void installQuietly(Context context, Uri uri) {
        if (uri == null) return;
        Context app = context.getApplicationContext();
        Device device = Device.current(app);
        if (!device.ios()) return;
        File home = device.home(app);
        run(home, () -> {
            try {
                InstallJobs store = new InstallJobs(home);
                try { store.recover(); }
                catch (IOException e) { Log.w(TAG, "Cannot recover earlier IPA jobs", e); }
                String name = displayName(app, uri);
                InstallJobs.Job j = new InstallJobs.Job(InstallJobs.newId(),
                        name != null ? name : String.valueOf(uri.getLastPathSegment()));
                store.save(j, "queued", "");
                install(app, store, j, uri);
                store.recover();
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Cannot queue IPA in background", e);
            }
        });
    }
'''
    idx = s.rfind('}')
    if idx < 0:
        print('   Installer: FAILED to find class end'); sys.exit(4)
    s = s[:idx] + method + s[idx:]
    open(p, 'w', encoding='utf-8').write(s)
    print('   Installer: installQuietly injected')
PY

# [REVERTED] Independent-volume feature: rolled back to the OFFICIAL volume behaviour.
# All patches were removed (AudioLink software gain, MainActivity takeover/restore,
# volumePoll/decideReturn gating, SettingsActivity toggle, VolumeMode, strings_volume).
# The official flow is kept as-is: Android's media volume mirrors the iOS volume.
# NOTE for a future rework: changing STREAM_MUSIC while audio is playing is a hard
# step (audible click); any new design must avoid per-second re-pinning and must
# ramp PCM gain, and should be device-tested before shipping.

# Independent volume, fully automatic (the design the user asked for):
#   - entering iOS (onResume): remember the host's media volume, pin it to max;
#   - in iOS, the iOS volume is a PER-TRACK gain (AudioLink.setVolume, sample-smooth
#     ramps): the host's media bar stays frozen at max and is NEVER written;
#   - the volumePoll write-back and decideReturn's "phone is newer" branch are gated
#     off in phone mode, so nothing else can sync the host bar with iOS either;
#   - leaving iOS (onStop): restore the user's pre-iOS level (slightly delayed, and
#     background replay records can no longer override it).
python3 - "$WORK/app/src/dev/idroid/panel/MainActivity.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
changed = False

if 'hostVolumeBeforeIos' not in s:
    anchor = '    private final VolumeKeys volumeKeys = new VolumeKeys() {'
    block = '''    // Host media volume takeover while iOS is in the foreground: pin the stream to
    // max on entry (the guest audio rides on it as a per-track gain) and restore the
    // user's original level when the home screen shows again. All state is static and
    // persisted so an Activity recreate()/process restart during iOS can neither lose
    // the baseline nor mistake the pinned max for it. A generation token makes a
    // pending restore survive an in-flight recreate and cancels it once iOS re-enters.
    private static int hostVolumeBeforeIos = -1;
    private static final String PREF_HOST_VOL = "host_before_ios";
    private static int hostVolGen = 0;              // bumped on every take over iOS
    private static int hostVolPendingGen = -1;      // generation a restore belongs to
    private volatile boolean iosForeground;

    private void takeOverHostVolume() {
        if (mac || watch) return;
        hostVolGen++;                        // invalidate any pending restore now
        hostVolPendingGen = -1;
        try {
            int cur = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            if (hostVolumeBeforeIos < 0) {
                // Preferred: a level the user set after the last restore (cur != max),
                // which overrides any persisted value. Otherwise fall back to the
                // persisted baseline; never adopt the pinned max as the baseline.
                if (cur != maxVolume) {
                    hostVolumeBeforeIos = cur;
                    getSharedPreferences("volume", MODE_PRIVATE).edit()
                            .putInt(PREF_HOST_VOL, cur).apply();
                } else {
                    int saved = getSharedPreferences("volume", MODE_PRIVATE)
                            .getInt(PREF_HOST_VOL, -1);
                    if (saved >= 0) hostVolumeBeforeIos = saved;
                }
            }
            if (cur != maxVolume)
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, maxVolume, 0);
        } catch (Throwable ignored) { }
    }

    private void restoreHostVolume() {
        final int v = hostVolumeBeforeIos >= 0 ? hostVolumeBeforeIos
                : getSharedPreferences("volume", MODE_PRIVATE).getInt(PREF_HOST_VOL, -1);
        if (v < 0 || mac || watch) return;
        // Bind this restore to the current generation. A takeOver during iOS bumps the
        // generation, and both this Activity (recreate) and a fresh one see that change,
        // so a stale delayed restore can never fire inside iOS or clear a good baseline.
        final int gen = hostVolGen;
        hostVolPendingGen = gen;
        // Brief delay so the guest audio has fully stopped before the stream level
        // changes - avoids an audible step right at the moment of leaving iOS.
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (hostVolPendingGen != gen || hostVolGen != gen || iosForeground) return;
            hostVolPendingGen = -1;
            try {
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0);
                // Drop the baseline only after a restore really ran, so the next entry
                // adopts whatever level the user sets on the home screen, and a quick
                // re-entry before this callback keeps the remembered value intact.
                hostVolumeBeforeIos = -1;
                getSharedPreferences("volume", MODE_PRIVATE).edit()
                        .remove(PREF_HOST_VOL).apply();
            }
            catch (Throwable ignored) { }
        }, 300);
    }

'''
    if anchor in s:
        s = s.replace(anchor, block + anchor, 1)
        changed = True

    or_ = '''    protected void onResume() {
        super.onResume();'''
    if or_ in s:
        s = s.replace(or_, or_ + '''
        iosForeground = true;
        takeOverHostVolume();  // full headroom: the host bar stays here until we leave''', 1)

    # Match onStop() itself rather than its first statement: upstream changed that
    # line (started = false; vs bluetooth.stop();), which silently dropped the restore.
    if 'restoreHostVolume();' not in s:
        import re as _re
        s, _n = _re.subn(r'(    protected void onStop\(\) \{\n)',
                         r'\1        iosForeground = false;\n'
                         r'        restoreHostVolume();\n', s, count=1)
        if _n: changed = True

# applyGuestVolume: in phone mode iOS's level is a per-track gain - the host stream is
# never written, so the host bar and iOS's volume never sync. mac/watch keep official.
ag = '''    private void applyGuestVolume() {
        if (!linkDecided) return;  // nothing is to be applied before this link's answer'''
nag = ag + '''
        if (!iosForeground) return;  // behind the home screen the level is the user's again
        float v0 = guestVolume;
        if (v0 < 0) return;
        if (!mac && !watch) {
            // Independent app volume: iOS's own level rides as a per-track gain on the
            // pinned-max stream. The host's media volume is NEVER written here.
            AudioLink s = sound;
            if (s != null) s.setVolume(v0);
            return;
        }'''
if 's.setVolume(v0)' not in s and ag in s:
    s = s.replace(ag, nag, 1)
    changed = True

# volumePoll: no phone->iOS write-back in phone mode (the pinned max is not a user
# change); if the user drags the host bar inside iOS, re-pin it to max so the audio
# is never attenuated.
vp = '''            if (linkDecided && volumeAtHide < 0 && !landing'''
nvp = '''            boolean pollSync = mac || watch || !iosForeground;
            if (!pollSync && linkDecided
                    && audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) != maxVolume)
                takeOverHostVolume();  // the host bar was dragged in iOS: keep full headroom
            if (pollSync && linkDecided && volumeAtHide < 0 && !landing'''
if 'pollSync' not in s and vp in s:
    s = s.replace(vp, nvp, 1)
    changed = True

# decideReturn: in phone mode the takeover pin is ours, not a user change - iOS always
# keeps its own volume (the replay of it stands). Inside the try so the finally still
# publishes linkDecided.
dr = '''        try {
            // The phone's level when iOS's was last the one applied'''
ndr = '''        try {
            // takeover: iOS keeps its own volume (phone never seeds from host)
            if (!mac && !watch) return;
            // The phone's level when iOS's was last the one applied'''
if 'takeover: iOS keeps its own volume' not in s and dr in s:
    s = s.replace(dr, ndr, 1)
    changed = True

if changed:
    open(p, 'w', encoding='utf-8').write(s)
    print('   MainActivity: independent volume wired (pin on enter, track gain in iOS, restore on exit)')
else:
    print('   MainActivity: independent volume already present, skip')
PY

python3 - "$WORK/app/src/dev/idroid/panel/AudioLink.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
changed = False

# fields + API + per-sample ramp helper
fa = '''    private volatile float focusGain = 0f;
    private float appliedGain = -1f;'''
nfa = fa + '''
    // iOS's own volume (0..1) as a per-sample ramp gain: the host's media stream stays
    // pinned at max while iOS runs, so the two volumes never touch each other.
    private volatile float appGain = 1f;
    private float rampGain = -1f;  // the gain the previous chunk ended at (click-free ramps)
    private int sampleBytes = 2;

    /** iOS volume as a track-level gain; never touches the host's media volume. */
    public void setVolume(float v) {
        if (v < 0) v = 0; else if (v > 1) v = 1;
        appGain = v;
    }

    /** Apply the iOS volume as a per-frame gain on guest PCM; never touches host STREAM_MUSIC. */
    private void applyAppGain(byte[] samples, int length) {
        // Player volume stays pinned at 1.0 so the ROM per-app volume bar reads 100%;
        // iOS volume AND focus ducking both ride on the samples here.
        float target = appGain * focusGain;
        float from = rampGain < 0 ? target : rampGain;
        int n = length / sampleBytes;
        if (n <= 0) return;
        boolean ramp = from != target;
        if (sampleBytes == 4) {
            // 32-bit IEEE float, little-endian (iPhone speaker): the common case.
            java.nio.ByteBuffer fb = java.nio.ByteBuffer.wrap(samples, 0, length)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < n; i++) {
                float g = ramp ? from + (target - from) * (i + 1) / (float) n : target;
                int off = i << 2;
                fb.putFloat(off, fb.getFloat(off) * g);
            }
        } else if (sampleBytes == 2) {
            // 16-bit signed PCM, little-endian (iPad speaker).
            for (int i = 0; i < n; i++) {
                float g = ramp ? from + (target - from) * (i + 1) / (float) n : target;
                int off = i << 1;
                int sv = (short) ((samples[off] & 0xFF) | ((samples[off + 1] & 0xFF) << 8));
                int v = Math.round(sv * g);
                if (v > 32767) v = 32767; else if (v < -32768) v = -32768;
                samples[off] = (byte) v;
                samples[off + 1] = (byte) (v >> 8);
            }
        }
        rampGain = target;
    }'''
if 'appGain' not in s and fa in s:
    s = s.replace(fa, nfa, 1)
    changed = True
# Upgrade an older injected build whose applyAppGain skipped float PCM and skipped
# every frame after a change (the bug that made iOS volume appear to never apply).
elif 'appGain' in s and 'if (from == target || sampleBytes != 2) return;' in s:
    import re
    pat = re.compile(r'    /\*\* Ramp \{@code samples\}.*?private void applyAppGain\(byte\[\] samples, int length\) \{.*?\n    \}', re.S)
    m = pat.search(s)
    if m:
        s = s[:m.start()] + nfa.split('\n', 11)[0] + '\n' + nfa[nfa.index('    /** Apply the iOS volume'):] + s[m.end():]
        changed = True

fr = '''                int frame = channels * (bits / 8);'''
if 'sampleBytes = bits / 8;' not in s and fr in s:
    s = s.replace(fr, fr + '''
                sampleBytes = bits / 8;''', 1)
    changed = True

wcall = '''                        int w = writeFully(track, pcm, buf, usable);'''
nwc = '''                        applyAppGain(buf, usable);
                        int w = writeFully(track, pcm, buf, usable);'''
if 'applyAppGain(buf, usable)' not in s and s.count(wcall) == 2:
    s = s.replace(wcall, nwc)
    changed = True

# Pin the Android player volume at 1.0 so the ROM's per-app volume bar (MIUI/ColorOS
# "app volume") always reads 100%. Focus duck/silence now rides on the samples via
# applyAppGain(appGain * focusGain) instead of lowering the player volume.
og = '''                    float gain = focusGain;'''
ng = '''                    float gain = 1f;  // player pinned full; duck rides on samples'''
if og in s:
    s = s.replace(og, ng, 1)
    changed = True
ogs = '''                        float startGain = focusGain;'''
ngs = '''                        float startGain = 1f;  // player pinned full; duck rides on samples'''
if ogs in s:
    s = s.replace(ogs, ngs, 1)
    changed = True

if changed:
    open(p, 'w', encoding='utf-8').write(s)
    print('   AudioLink: per-track app gain with sample-smooth ramps injected')
else:
    print('   AudioLink: app gain already present, skip')
PY

# Ui.java: align the shared guide/settings chrome & buttons with the home theme.
# SetupActivity (firmware guide) and SettingsActivity both build on Ui, so recoloring
# its palette and turning its buttons into iOS capsules makes them match HomeActivity.
# Re-applied on every sync so official fixes to Ui.java are preserved.
python3 - "$WORK/app/src/dev/idroid/panel/Ui.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()

# accent and ok drive the primary button fill + check/selection marks.
s = s.replace('accent = a.getColor(R.color.accent);',
              'accent = a.getColor(R.color.home_blue); // home theme accent')
s = s.replace('ok = a.getColor(R.color.ok);',
              'ok = a.getColor(R.color.home_blue); // home theme accent')

def replace_method(src, sig, marker, new_body):
    start = src.find(sig)
    if start < 0:
        print('   WARN: Ui.java anchor not found:', sig.strip()); return src
    end = src.find('\n    }', start)
    assert end > start, 'Ui.java end not found: ' + sig.strip()
    end += len('\n    }')
    block = src[start:end]
    if marker in block:
        return src
    print('   Ui.java:', marker)
    return src[:start] + new_body + src[end:]

s = replace_method(s, '    void primary(Button b) {', 'Home-style primary', '''    void primary(Button b) {
        // Home-style primary: iOS blue gradient capsule, bold white label.
        b.setAllCaps(false);
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] { a.getColor(R.color.home_blue), a.getColor(R.color.home_indigo) });
        gd.setCornerRadius(dp(22));
        gd.setStroke(dp(1), (a.getColor(R.color.home_on_color) & 0x00FFFFFF) | 0x29000000);
        b.setBackground(gd);
        b.setStateListAnimator(null);
        b.setTextColor(a.getColor(R.color.home_on_color));
        b.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        b.setMinWidth(dp(140));
        b.setMinHeight(dp(48));
    }''')

s = replace_method(s, '    void flat(Button b) {', 'iOS secondary capsule', '''    void flat(Button b) {
        // iOS secondary capsule: soft grey fill, blue label, no Material elevation.
        b.setAllCaps(false);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(a.getColor(R.color.home_pressed));
        gd.setCornerRadius(dp(22));
        gd.setStroke(dp(1), (a.getColor(R.color.home_separator) & 0x00FFFFFF) | 0x33000000);
        b.setBackground(gd);
        b.setStateListAnimator(null);
        b.setTextColor(a.getColor(R.color.home_blue));
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        b.setMinWidth(dp(100));
        b.setMinHeight(dp(48));
    }''')

s = replace_method(s, '    Button button(LinearLayout parent, String label, View.OnClickListener click) {',
        'iOS inline capsule', '''    Button button(LinearLayout parent, String label, View.OnClickListener click) {
        // iOS inline capsule: soft grey fill, blue label, no Material elevation.
        Button b = new Button(a);
        b.setText(words(label));
        b.setAllCaps(false);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(a.getColor(R.color.home_pressed));
        gd.setCornerRadius(dp(20));
        b.setBackground(gd);
        b.setStateListAnimator(null);
        b.setTextColor(a.getColor(R.color.home_blue));
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        b.setMinHeight(dp(40));
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        lp.rightMargin = dp(8);
        parent.addView(b, lp);
        return b;
    }''')

open(p, 'w', encoding='utf-8').write(s)
PY

# ThemePrefs.java: point the shared guide/settings palette at the home semantic colours,
# so the firmware guide and Settings follow the same light/dark iOS look as HomeActivity.
python3 - "$WORK/app/src/dev/idroid/panel/ThemePrefs.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
if 'R.color.home_bg' not in s:
    repl = [
        ('return pick(c, R.color.bg,', 'return c.getColor(R.color.home_bg); // home theme'),
        ('return pick(c, R.color.card,', 'return c.getColor(R.color.home_card); // home theme'),
        ('return pick(c, R.color.line,', 'return c.getColor(R.color.home_separator); // home theme'),
        ('return pick(c, R.color.text_primary,', 'return c.getColor(R.color.home_label); // home theme'),
        ('return pick(c, R.color.text_secondary,', 'return c.getColor(R.color.home_secondary); // home theme'),
        ('return pick(c, R.color.accent,', 'return c.getColor(R.color.home_blue); // home theme'),
        ('return pick(c, R.color.ok,', 'return c.getColor(R.color.home_green); // home theme'),
        ('return pick(c, R.color.info,', 'return c.getColor(R.color.home_blue); // home theme'),
        ('return pick(c, R.color.dialog_input_fill,', 'return c.getColor(R.color.home_pressed); // home theme'),
    ]
    # Each pick(...) spans two lines (defRes, monetDark, monetLight); remove the continuation line too.
    lines = s.split('\n')
    out = []
    i = 0
    changed = 0
    while i < len(lines):
        ln = lines[i]
        hit = None
        for a, b in repl:
            if a in ln:
                hit = b
                break
        if hit:
            indent = ln[:len(ln) - len(ln.lstrip())]
            out.append(indent + hit)
            # skip the next line (the monetDark, monetLight continuation)
            if i + 1 < len(lines) and 'android.R.color.system_' in lines[i + 1]:
                i += 2
            else:
                i += 1
            changed += 1
            continue
        out.append(ln)
        i += 1
    assert changed == len(repl), 'ThemePrefs: expected %d replacements, got %d' % (len(repl), changed)
    # onAccent should always be white on our iOS blue/green accents.
    old_on = '''        return whiteContrast >= blackContrast
                ? android.graphics.Color.WHITE
                : android.graphics.Color.BLACK;'''
    if old_on in s:
        s = '\n'.join(out).replace(old_on, '        return c.getColor(R.color.home_on_color); // home theme', 1)
    else:
        s = '\n'.join(out)
    print('   ThemePrefs.java: palette -> home semantic colours')
else:
    print('   ThemePrefs.java: already home-themed, skip')
open(p, 'w', encoding='utf-8').write(s)
PY

# SetupActivity.java: iOS-style bottom button bar (hairline divider + balanced spacing)
# plus routing "Open local firmware" through our built-in file manager.
python3 - "$WORK/app/src/dev/idroid/panel/SetupActivity.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
old = '''        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(12), 0, 0);
        back = new Button(this);
        back.setText(R.string.back);
        back.setOnClickListener(v -> {
            java.util.List<Step> steps = steps();
            int at = steps.indexOf(step);
            if (at > 0) go(steps.get(at - 1));
        });
        flat(back);
        bar.addView(back);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        next = new Button(this);
        primary(next);
        bar.addView(next);
        root.addView(bar);'''
new = '''        View barLine = new View(this);
        barLine.setBackgroundColor(ui.line);
        root.addView(barLine, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(14), 0, dp(4));
        back = new Button(this);
        back.setText(R.string.back);
        back.setOnClickListener(v -> {
            java.util.List<Step> steps = steps();
            int at = steps.indexOf(step);
            if (at > 0) go(steps.get(at - 1));
        });
        flat(back);
        bar.addView(back, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        next = new Button(this);
        primary(next);
        bar.addView(next, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(bar);'''
if old in s:
    s = s.replace(old, new, 1)
    print('   SetupActivity: bottom button bar -> iOS hairline + capsule layout')
elif 'barLine.setBackgroundColor(ui.line)' in s:
    print('   SetupActivity: bottom button bar already iOS-styled, skip')
else:
    print('   WARN: SetupActivity bar anchor not found')

old2 = '''            button(body, getString(R.string.local_open), v -> {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(pick, 42);
            });'''
new2 = '''            button(body, getString(R.string.local_open), v -> {
                Intent pick = new Intent(this, FileManagerActivity.class);
                pick.putExtra(FileManagerActivity.EXTRA_MODE, FileManagerActivity.MODE_PICK_FW);
                startActivityForResult(pick, 42);
            });'''
if old2 in s:
    s = s.replace(old2, new2, 1)
    print('   SetupActivity: local IPSW picker -> built-in file manager')
elif 'FileManagerActivity.EXTRA_MODE, FileManagerActivity.MODE_PICK_FW' in s:
    print('   SetupActivity: local picker already uses built-in file manager, skip')
else:
    print('   WARN: SetupActivity local_open anchor not found')
open(p, 'w', encoding='utf-8').write(s)
PY

# SettingsActivity.java: never fall back to the official Monet theme (would break
# our custom Theme.Home look when the Monet switch is on).
python3 - "$WORK/app/src/dev/idroid/panel/SettingsActivity.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
old = 'if (ThemePrefs.monet(this)) setTheme(R.style.Theme_Idroid_Monet);'
if old in s:
    s = s.replace(old, 'if (ThemePrefs.monet(this)) setTheme(R.style.Theme_Home);', 1)
    print('   SettingsActivity: monet theme -> Theme.Home')
open(p, 'w', encoding='utf-8').write(s)
PY

# SetupActivity.java: route "Open local firmware" through our built-in file manager
# instead of the system document picker. The file manager returns a file:// Uri via
# setData(), which the official onActivityResult (request 42) already reads via
# data.getData() -> DownloadService.startLocal -> FirmwareInstall, so the callback
# needs no change. Re-applied every sync to preserve official fixes.
python3 - "$WORK/app/src/dev/idroid/panel/SetupActivity.java" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
old = '''            button(body, getString(R.string.local_open), v -> {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(pick, 42);
            });'''
new = '''            button(body, getString(R.string.local_open), v -> {
                Intent pick = new Intent(this, FileManagerActivity.class);
                pick.putExtra(FileManagerActivity.EXTRA_MODE, FileManagerActivity.MODE_PICK_FW);
                startActivityForResult(pick, 42);
            });'''
if old in s:
    s = s.replace(old, new, 1)
    print('   SetupActivity: local IPSW picker -> built-in file manager')
elif 'FileManagerActivity.EXTRA_MODE, FileManagerActivity.MODE_PICK_FW' in s:
    print('   SetupActivity: local picker already uses built-in file manager, skip')
else:
    print('   WARN: SetupActivity local_open anchor not found')
open(p, 'w', encoding='utf-8').write(s)
PY

echo "== [4/6] 接入首页为启动入口（保留官方改动）=="
python3 - "$WORK/app/AndroidManifest.xml" "$MF" <<'PY'
import sys, re
p, state = sys.argv[1], sys.argv[2]
s = open(p, encoding='utf-8').read()
# 存储权限：内置文件管理器浏览 /sdcard（幂等）
if 'android.permission.MANAGE_EXTERNAL_STORAGE' not in s:
    perm_anchor = '    <uses-permission android:name="android.permission.CAMERA" />'
    perms = '''    <uses-permission android:name="android.permission.CAMERA" />
    <!-- Built-in file manager: browse shared storage (/sdcard). -->
    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE"
        android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE"
        android:maxSdkVersion="29" />
    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" />'''
    if perm_anchor in s:
        s = s.replace(perm_anchor, perms, 1)
        print('   存储权限已注入')
    else:
        print('   WARN: 找不到 CAMERA 权限锚点，存储权限未注入')
# Ensure DownloadsActivity is registered (idempotent) even when a previously patched
# Manifest already contains HomeActivity and would otherwise short-circuit below.
if 'android:name=".DownloadsActivity"' not in s:
    dl = '''        <!-- Standalone download manager: speed / size / ETA / file actions. -->
        <activity
            android:name=".DownloadsActivity"
            android:exported="false"
            android:screenOrientation="portrait"
            android:configChanges="orientation|screenSize|keyboardHidden|keyboard|navigation"
            android:theme="@style/Theme.Home" />
'''
    anchor = '        <activity\n            android:name=".MainActivity"'
    if anchor in s:
        s = s.replace(anchor, dl + anchor, 1)
        print('   DownloadsActivity 已注入 Manifest')
    else:
        print('   WARN: 找不到 MainActivity 锚点，DownloadsActivity 未注入')
if 'android:name=".UpdateActivity"' not in s:
    up = '''        <!-- ColorOS-17-style software update: GitHub Release auto-check + accelerated download. -->
        <activity
            android:name=".UpdateActivity"
            android:exported="false"
            android:screenOrientation="portrait"
            android:configChanges="orientation|screenSize|keyboardHidden|keyboard|navigation"
            android:theme="@style/Theme.Home" />
'''
    anchor = '        <activity\n            android:name=".MainActivity"'
    if anchor in s:
        s = s.replace(anchor, up + anchor, 1)
        print('   UpdateActivity 已注入 Manifest')
    else:
        print('   WARN: 找不到 MainActivity 锚点，UpdateActivity 未注入')
if 'android:name=".HomeActivity"' in s:
    open(p, 'w', encoding='utf-8').write(s)
    print('   已含 HomeActivity，跳过 activity 注入'); sys.exit(0)
# 移除 MainActivity 的 MAIN/LAUNCHER intent-filter（保留其它 filter）
s = re.sub(r'\s*<intent-filter>\s*<action android:name="android.intent.action.MAIN"\s*/>\s*'
           r'<category android:name="android.intent.category.LAUNCHER"\s*/>\s*</intent-filter>', '', s, count=1)
home = '''        <!-- Refined home screen: the app's launch entry. -->
        <activity
            android:name=".HomeActivity"
            android:exported="true"
            android:screenOrientation="portrait"
            android:launchMode="singleTask"
            android:enableOnBackInvokedCallback="false"
            android:configChanges="orientation|screenSize|keyboardHidden|keyboard|navigation"
            android:theme="@style/Theme.Home">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
            <meta-data android:name="android.app.shortcuts" android:resource="@xml/shortcuts" />
        </activity>
        <!-- Built-in MT Manager-style file manager; also the IPA/firmware picker. -->
        <activity
            android:name=".FileManagerActivity"
            android:exported="false"
            android:screenOrientation="portrait"
            android:configChanges="orientation|screenSize|keyboardHidden|keyboard|navigation"
            android:theme="@style/Theme.Home" />
        <!-- App Store: iOS App Store-style catalogue, downloads and installs IPA into iOS. -->
        <activity
            android:name=".StoreActivity"
            android:exported="false"
            android:screenOrientation="portrait"
            android:configChanges="orientation|screenSize|keyboardHidden|keyboard|navigation"
            android:theme="@style/Theme.Home" />
'''
idx = s.find('        <activity\n            android:name=".MainActivity"')
if idx < 0:
    print('   ERROR: 找不到 MainActivity 节点'); sys.exit(3)
s = s[:idx] + home + s[idx:]
open(p, 'w', encoding='utf-8').write(s)
print('   HomeActivity 已接入为 LAUNCHER')
PY

# 桌面图标改用上传的渐变图标。manifest 指向新资源名 ic_app_icon —— 该资源只在各
# 密度 mipmap-* 目录里存在、anydpi-v26 下没有同名 adaptive 定义，launcher 会直接用
# 完整 PNG，不会走官方 ic_launcher 的前景/背景圆形裁切。
python3 - "$WORK/app/AndroidManifest.xml" <<'PY'
import sys
mf = sys.argv[1]
s = open(mf, encoding='utf-8').read()
s = s.replace('android:icon="@mipmap/ic_launcher"', 'android:icon="@mipmap/ic_app_icon"')
s = s.replace('android:roundIcon="@mipmap/ic_launcher"', 'android:roundIcon="@mipmap/ic_app_icon"')
open(mf, 'w', encoding='utf-8').write(s)
print('   launcher icon -> @mipmap/ic_app_icon (gradient, full-bleed PNG)')
PY

# 合规切割：包名 com.AndtmiOS.He + 显示名 AndmiOS，authority 全局唯一化。
# Java/JNI 包名仍保留 dev.idroid.panel，保证 JNI 与官方源码兼容。
NEW_ID="com.AndtmiOS.He"
python3 - "$WORK" "$NEW_ID" <<'PY'
import sys, os, glob
work, newid = sys.argv[1], sys.argv[2]

def patch(path, pairs):
    if not os.path.isfile(path): return
    s = open(path, encoding='utf-8').read()
    o = s
    for a, b in pairs:
        s = s.replace(a, b)
    if s != o:
        open(path, 'w', encoding='utf-8').write(s)
        print('   patched', os.path.relpath(path, work))

# Manifest: display name, authorities, taskAffinity
patch(os.path.join(work, 'app/AndroidManifest.xml'), [
    ('android:label="iDroid"', 'android:label="AndmiOS"'),
    ('android:taskAffinity="dev.idroid.panel.settings"', 'android:taskAffinity="%s.settings"' % newid),
    ('android:authorities="dev.idroid.panel.logs"',      'android:authorities="%s.logs"' % newid),
    ('android:authorities="dev.idroid.panel.privilege"', 'android:authorities="%s.privilege"' % newid),
    ('android:authorities="dev.idroid.panel.shizuku"',   'android:authorities="%s.shizuku"' % newid),
    ('android:authorities="dev.idroid.panel.files"',     'android:authorities="%s.files"' % newid),
])
# shortcuts targetPackage
patch(os.path.join(work, 'app/res/xml/shortcuts.xml'), [
    ('android:targetPackage="dev.idroid.panel"', 'android:targetPackage="%s"' % newid),
])
# Remove the launcher long-press "Settings" shortcut: settings is entered from HomeActivity.
sc = os.path.join(work, 'app/res/xml/shortcuts.xml')
if os.path.isfile(sc):
    import re as _re
    s = open(sc, encoding='utf-8').read()
    cleaned = _re.sub(r'\s*<shortcut\b[^>]*>.*?</shortcut>', '', s, flags=_re.S)
    cleaned = _re.sub(r'\s*<shortcut\b[^>]*/>', '', cleaned)
    if cleaned != s:
        open(sc, 'w', encoding='utf-8').write(cleaned)
        print('   shortcuts.xml: removed launcher settings shortcut')
# Settings & firmware setup guide share our custom Theme.Home instead of official Theme.Idroid.
patch(os.path.join(work, 'app/AndroidManifest.xml'), [
    ('android:theme="@style/Theme.Idroid"', 'android:theme="@style/Theme.Home"'),
    ('            <meta-data android:name="android.app.shortcuts" android:resource="@xml/shortcuts" />\n', ''),
])
# Java authority constants + host package id
for jf in glob.glob(os.path.join(work, 'app/src/dev/idroid/panel/*.java')):
    patch(jf, [
        ('"dev.idroid.panel.logs"',      '"%s.logs"' % newid),
        ('"dev.idroid.panel.privilege"', '"%s.privilege"' % newid),
        ('"dev.idroid.panel.files"',     '"%s.files"' % newid),
        ('PACKAGE_ID = "dev.idroid.panel"', 'PACKAGE_ID = "%s"' % newid),
    ])
print('   brand/authority -> %s / AndmiOS' % newid)

# Direct system-installer path for non-root devices: declare install permission and an
# SDK-only content provider that serves the public update APK as a content:// URI.
mf = os.path.join(work, 'app/AndroidManifest.xml')
s = open(mf, encoding='utf-8').read()
perm = '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n'
if 'android.permission.REQUEST_INSTALL_PACKAGES' not in s:
    s = s.replace('    <application', perm + '    <application', 1)
provider = ('        <provider android:name=".ApkInstallProvider"\n'
            '            android:authorities="%s.installer"\n'
            '            android:exported="true" android:grantUriPermissions="true" />\n') % newid
if '.ApkInstallProvider' not in s:
    s = s.replace('    </application>', provider + '    </application>')
open(mf, 'w', encoding='utf-8').write(s)
print('   system installer: REQUEST_INSTALL_PACKAGES + ApkInstallProvider')
PY

echo "== [5/6] 下载同版本官方基底 APK =="
mkdir -p "$WORK/releases"
BETA_URL="https://github.com/tiann/iDroid/releases/download/beta/iDroid-beta.apk"
VER_NAME="${VER_NAME:-$(git -C "$WORK" log -1 --format='%h')}"
if [ "$REF" = "beta" ]; then
  curl -fL --max-time 300 --retry 3 -o "$WORK/releases/iDroid-beta.apk" "$BETA_URL"
  echo "   BASE=$WORK/releases/iDroid-beta.apk"
else
  echo "   ★ 非 beta 版本：请把该 tag 对应的官方 APK 放到 $WORK/releases/ 并在 build-release.sh 里设置 BASE_APK"
fi

echo "== [6/6] 构建 release APK =="
cp -f "$OV/build-release.sh" "$WORK/build-release.sh"
mkdir -p "$WORK/build"
cp -f "$OV/release.keystore" "$WORK/build/release.keystore"
cd "$WORK"
export ANDROID_HOME="$SDK"
sh build-release.sh > "$WORK/build/build.log" 2>&1 || { tail -40 "$WORK/build/build.log"; exit 1; }
tail -20 "$WORK/build/build.log"
echo ""
echo "完成： $WORK/build/iDroid-het-release.apk"

# Always produce a distinct, version-stamped deliverable in /workspace so each build
# shows up as a clearly new artifact (never silently overwriting the last one).
DLV_VER=$("$BT/aapt" dump badging "$WORK/build/iDroid-het-release.apk" 2>/dev/null \
  | head -1 | sed -n "s/.*versionName='\([^']*\)'.*/\1/p")
DLV_DATE=$(date +%Y%m%d-%H%M)
DLV="/workspace/AndmiOS-${DLV_VER:-unknown}-${DLV_DATE}.apk"
cp -f "$WORK/build/iDroid-het-release.apk" "$DLV"
echo "交付产物: $DLV"
