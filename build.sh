#!/bin/sh
# 基于官方正式版 v0.10 (e8f8d3c) 的 so/assets 基底 + 本定制分支 Java 源码重建定制版。
# 官方 0.10 底层全保留：内核/GPU/固件/驱动/网络新特性（CPU 渲染、Sileo、亮度桥接、
# 大量 kernel/kevent/net/gpu 修复、启动性能优化等）全部随基底 so/assets 更新。
# JNI 符号已核对：0.10 与 0.9-214 导出完全一致，定制 Java 兼容。
# 定制全保留：苹果首页（iOS 设置列表风格 UI）、IPA 管理/安装、16 并发下载、息屏保活、
# 边缘手势、满屏拉伸、iPad 重力、双击返回、双开包名、GitHub 自更新（root 静默安装）。
# Java 包名保持 dev.idroid.panel（JNI 符号匹配），安装 ID 用 --rename-manifest-package 改成
# dev.idroid.panel.custom1；用你自己的 release 密钥签名。
# 本次为 release 构建：不带 --debug-mode，android:debuggable 默认为 false。
#
# 可配置项（环境变量，均有合理默认）：
#   ANDROID_HOME       Android SDK 路径，默认 $HOME/android-sdk
#   RELEASE_KEYSTORE   签名密钥库路径（必需，见下方说明）
#   RELEASE_KEYSTORE_PASS  密钥库/密钥密码（必需）
#   OUT_APK            产物路径，默认 releases/iDroid-0.10-140-gd3be70f-custom22.apk
# 生成自己的签名密钥（示例）：
#   keytool -genkeypair -v -keystore release.keystore -alias idroid \
#     -keyalg RSA -keysize 2048 -validity 10000
# 然后：RELEASE_KEYSTORE=/path/release.keystore RELEASE_KEYSTORE_PASS=你的密码 sh build.sh
set -e

# 脚本所在目录，保证在任何 cwd 下都能构建。
ROOT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-36/android.jar"
SRC="$ROOT_DIR/app"
BASE_APK="$ROOT_DIR/releases/iDroid-official-beta-base.apk"
OUT="${OUT_APK:-$ROOT_DIR/releases/iDroid-0.10-140-gd3be70f-custom22.apk}"
O="${BUILD_TMP:-$ROOT_DIR/build/release}"

if [ -z "$RELEASE_KEYSTORE" ] || [ -z "$RELEASE_KEYSTORE_PASS" ]; then
  echo "错误：请先设置 RELEASE_KEYSTORE 和 RELEASE_KEYSTORE_PASS 环境变量（见本脚本顶部说明）。" >&2
  exit 1
fi
KS="$RELEASE_KEYSTORE"
KS_PASS="$RELEASE_KEYSTORE_PASS"

[ -f "$JAR" ] || { echo "错误：找不到 $JAR，请设置 ANDROID_HOME 并安装 platform android-36" >&2; exit 1; }
[ -f "$BASE_APK" ] || { echo "错误：找不到基底 APK $BASE_APK" >&2; exit 1; }

rm -rf "$O" && mkdir -p "$O/classes" "$O/dex" "$O/gen" "$O/extract"

echo "[1/7] aapt2 compile res"
"$BT/aapt2" compile --dir "$SRC/res" -o "$O/res.zip"

echo "[2/7] aapt2 link (release, rename manifest package for dual install)"
"$BT/aapt2" link -o "$O/base.apk" -I "$JAR" \
  --manifest "$SRC/AndroidManifest.xml" --java "$O/gen" \
  --version-code 1123 --version-name 0.10-140-gd3be70f-custom22 \
  --rename-manifest-package dev.idroid.panel.custom1 "$O/res.zip"

echo "[3/7] javac (official source + hidden-api stubs + runtime jars)"
mkdir -p "$O/hidden"
if [ -d "$SRC/hidden-api" ]; then
  javac --release 8 -Xlint:-options -cp "$JAR" -d "$O/hidden" \
    $(find "$SRC/hidden-api" -name '*.java')
fi
RUNTIME_JARS="$(ls "$SRC"/libs/runtime/*.jar 2>/dev/null || true)"
CP="$JAR:$O/hidden"
for rj in $RUNTIME_JARS; do CP="$CP:$rj"; done
javac --release 8 -Xlint:-options -cp "$CP" -d "$O/classes" \
  $(find "$SRC/src" "$O/gen" -name '*.java')

echo "[4/7] d8 -> classes.dex"
find "$O/classes" -name '*.class' > "$O/dex-args.txt"
for rj in $RUNTIME_JARS; do printf '%s\n' "$rj" >> "$O/dex-args.txt"; done
"$BT/d8" --lib "$JAR" --min-api 26 --output "$O/dex" "@$O/dex-args.txt"

echo "[5/7] 塞入 dex（只追加，不重压 arsc）"
(cd "$O/dex" && zip -q -j ../base.apk classes.dex)

echo "[6/7] 沿用官方 beta so/assets（GPU/驱动/固件/网络/内核新特性全保留）"
(cd "$O/extract" && unzip -q "$BASE_APK" 'lib/*' 'assets/*')

# [黑边裁剪 / custom] 用官方同款 NDK 29 + 官方编译参数重编 libidroidpanel.so。
# 源码 = 官方 display.c + 仅叠加 native 层黑边裁剪（只改 setGeometry 的 source 矩形）。
# 其余 so/assets 仍逐字节沿用官方基底，官方功能一点不砍。
# 可用 SKIP_NATIVE_CROP=1 跳过（回退为纯官方 so）。
if [ "${SKIP_NATIVE_CROP:-0}" != "1" ]; then
  NDK="${ANDROID_NDK:-$SDK/ndk/29.0.14206865}"
  CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
  if [ -x "$CC" ] && [ -f "$ROOT_DIR/app/jni/display.c" ]; then
    echo "[6c/7] NDK 重编 libidroidpanel.so（官方源码 + native 黑边裁剪）"
    # [custom50+ 跟进官方beta] 官方 cd74 后把 VideoFrames 的 3 个 JNI(map/reduce/unmap)
    # 编进 video.c，最终与 display.c 一起产出 libidroidpanel.so。若只编 display.c 会丢这
    # 3 个符号，导致 VideoFrames.java 调用崩溃。故这里 display.c + video.c 一起编译。
    JNI_SRCS="$ROOT_DIR/app/jni/display.c"
    if [ -f "$ROOT_DIR/app/jni/video.c" ]; then
      JNI_SRCS="$JNI_SRCS $ROOT_DIR/app/jni/video.c"
    fi
    "$CC" -O2 -Wall -Wextra -shared -fPIC \
      -o "$O/extract/lib/arm64-v8a/libidroidpanel.so" \
      $JNI_SRCS -landroid -lnativewindow -llog -ldl
    echo "  panel so md5: $(md5sum "$O/extract/lib/arm64-v8a/libidroidpanel.so" | cut -d' ' -f1)"
    echo "  panel so JNI 符号:"
    "$SDK/ndk/29.0.14206865/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm" -D "$O/extract/lib/arm64-v8a/libidroidpanel.so" 2>/dev/null | grep ' T Java_' | awk '{print $3}' | sort || true
  else
    echo "  警告：未找到 NDK 29 或 display.c，沿用官方 so（无黑边裁剪）"
  fi
fi

# [aria2 / custom] 注入官方 aria2 1.37 aarch64 静态可执行文件（下载固件可选加速引擎）。
# 与 libikernel.so/libfwprep.so 同为静态可执行文件，从 nativeLibraryDir 直接 exec。
# 默认关闭，官方按需下载器仍是默认；仅在用户主动开启/点击时才用它满速下完整 IPSW。
if [ -f "$ROOT_DIR/app/prebuilt/libaria2c.so" ]; then
  echo "[6d/7] 注入 libaria2c.so（aria2 1.37 官方静态构建，SHA256 cb2bd8be...）"
  cp "$ROOT_DIR/app/prebuilt/libaria2c.so" "$O/extract/lib/arm64-v8a/libaria2c.so"
  chmod 644 "$O/extract/lib/arm64-v8a/libaria2c.so"
else
  echo "  警告：未找到 app/prebuilt/libaria2c.so，跳过 aria2 集成"
fi
# [NoNavBar / v14.1 定制] 内置 LSPosed 模块 APK 到 assets，软件启动/更新时自动安装。
# HookModuleInstaller 从 assets/NoNavBar.apk 读取并 pm install -r 静默安装。
if [ -f "$ROOT_DIR/app/prebuilt/NoNavBar.apk" ]; then
  echo "[6e/7] 注入 NoNavBar 模块 APK 到 assets"
  mkdir -p "$O/extract/assets"
  cp "$ROOT_DIR/app/prebuilt/NoNavBar.apk" "$O/extract/assets/NoNavBar.apk"
else
  echo "  警告：未找到 app/prebuilt/NoNavBar.apk，跳过模块集成"
fi
# [custom20 / 机型模拟] 用 IpaBox(wkbin/IpaBox) 的定制内核替换官方 libikernel.so。
# 该内核基于比我们基线 d3be70f 更新的官方提交(6ed308b，是它的后代)，官方 bug 修复只多不少，
# 不存在“丢官方修复”。它在内核层支持 --device-model：覆写 sysctl+设备树 model+cpufamily，
# 并内置“标识符→型号名称”映射(写 product-name 等 IOKit 属性)，这是官方内核做不到、
# 纯 Java 改文件也无法可靠改“关于本机 型号名称/型号”的关键能力。随本项目 Java/FW 基线配套。
# [custom20 新增] 原厂内核表最高只到 iPhone 17(iPhone18,x)，无 iPhone 18。这里对内核 rodata
# 做了 3 处纯数据等长 patch(每处仅 1 字节，不改任何指令/文件大小，零崩溃风险)，把用户不用的
# 显示名槽位改成 iPhone 18 系列：iPhone15,4->"iPhone 18"、iPhone15,2->"iPhone 18 Pro"、
# iPhone15,3->"iPhone 18 Pro Max"。默认机型 iPhone14,7 未动，不影响默认显示。
if [ -f "$ROOT_DIR/app/prebuilt/libikernel-ipabox.so" ]; then
  echo "[6f/7] 注入 IpaBox 定制内核(支持 --device-model)替换官方 libikernel.so"
  cp "$ROOT_DIR/app/prebuilt/libikernel-ipabox.so" "$O/extract/lib/arm64-v8a/libikernel.so"
  chmod 644 "$O/extract/lib/arm64-v8a/libikernel.so"
  echo "  ipabox ikernel md5: $(md5sum "$O/extract/lib/arm64-v8a/libikernel.so" | cut -d' ' -f1)"
else
  echo "  警告：未找到 app/prebuilt/libikernel-ipabox.so，沿用官方内核(机型模拟无效)"
fi
# [custom21 / 大核高性能模式] 生成 libgpuhost_hp.so：从基底原版 libgpuhost.so 现场 patch
# 两处 CPU 大核门槛（gpu/host/gpu_perf.hpp 的 hw_p_set<4 与 p_set<3），让 2P+6E 机型的帧线程
# 也能 pin 到大核。只改 2 个立即数字节、不改指令/文件大小，默认关、用户在设置里手动开。
# 现场 patch 保证与基底 so 逐字节配套；若基底 so 的机器码变了会 assert 失败并回退预置版。
HP_HOST="$O/extract/lib/arm64-v8a/libgpuhost_hp.so"
if python3 - "$O/extract/lib/arm64-v8a/libgpuhost.so" "$HP_HOST" <<'PY'
import sys
src,dst=sys.argv[1],sys.argv[2]
d=bytearray(open(src,'rb').read())
delta=0x4000  # .text VA 0x21b20 = file off 0x1db20
def patch(off, expect, new, name):
    b=bytes(d[off:off+4])
    assert b==bytes.fromhex(expect), f"{name}: 期望 {expect} 实得 {b.hex()}，基底 so 已变化"
    d[off:off+4]=bytes.fromhex(new)
# 门槛A: VA 0x3e448 cmp x8,#4 -> cmp x8,#2
patch(0x3e448-delta, "1f1100f1", "1f0900f1", "hw_p_set<4")
# 门槛B: VA 0x3e450 cmp x3,#2 -> cmp x3,#1
patch(0x3e450-delta, "7f0800f1", "7f0400f1", "p_set<3")
open(dst,'wb').write(d)
print("  hp host 现场 patch 成功 (2 处立即数)")
PY
then
  chmod 644 "$HP_HOST"
  echo "  hp host md5: $(md5sum "$HP_HOST" | cut -d' ' -f1)"
elif [ -f "$ROOT_DIR/app/prebuilt/libgpuhost_hp.so" ]; then
  echo "  现场 patch 失败，回退预置 hp host"
  cp "$ROOT_DIR/app/prebuilt/libgpuhost_hp.so" "$HP_HOST"
  chmod 644 "$HP_HOST"
else
  echo "  警告：hp host 生成失败，高性能模式将不可用（默认关，不影响正常使用）"
fi

(cd "$O/extract" && zip -q -r ../base.apk lib assets)

echo "[6b/7] zipalign -p 4（resources.arsc 保持 Stored + 对齐）"
"$BT/zipalign" -f -p 4 "$O/base.apk" "$O/aligned.apk"

echo "[7/7] release 签名（你自己的 release 密钥）"
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$OUT" "$O/aligned.apk"

echo "=== 校验 ==="
"$BT/apksigner" verify --print-certs "$OUT" | head -20
echo "--- debuggable 检查（应看不到 android:debuggable）---"
"$BT/aapt2" dump badging "$OUT" | grep -i "debuggable\|application-label\|versionName\|versionCode" | head

echo "=== 完成 ==="
ls -lh "$OUT"
