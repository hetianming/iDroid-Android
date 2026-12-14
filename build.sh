#!/bin/sh
# 基于官方 beta (v0.8 + 8 commits, f2adafd) 源码 + beta 官方 so/assets 重建定制版。
# 官方 beta 新功能全保留：横屏启动/旋转、Apple Pencil、位置桥接、IOSurface 持久化、
# Safari 图片修复、PanelLink 输入优先、thread_info/counter 内核修复等。
# 定制全保留：苹果首页、IPA 管理/安装、16 并发下载、息屏保活、边缘手势、满屏拉伸、
# iPad 重力、双击返回、双开包名、GitHub 自更新（root 静默安装）。
# Java 包名保持 dev.idroid.panel（JNI 符号匹配），安装 ID 用 --rename-manifest-package 改成
# dev.idroid.panel.custom1；与旧版同签名（debug.keystore），可直接覆盖。
set -e
SDK=/root/dev/env/android-sdk
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-36/android.jar"
SRC=/root/.codebuddy/artifact/idroid-v08-custom-beta/app
OFFICIAL=/root/.codebuddy/artifact/iDroid-beta-official.apk
KS=/root/.codebuddy/artifact/idroid-src/build/debug.keystore
OUT=/workspace/iDroid-v0.8beta-custom1.apk
O=/root/.codebuddy/artifact/idroid-v08-custom-beta/build

rm -rf "$O" && mkdir -p "$O/classes" "$O/dex" "$O/gen" "$O/extract"

echo "[1/7] aapt2 compile res"
"$BT/aapt2" compile --dir "$SRC/res" -o "$O/res.zip"

echo "[2/7] aapt2 link (rename manifest package for dual install)"
"$BT/aapt2" link --debug-mode -o "$O/base.apk" -I "$JAR" \
  --manifest "$SRC/AndroidManifest.xml" --java "$O/gen" \
  --version-code 291 --version-name 0.8-beta-custom1 \
  --rename-manifest-package dev.idroid.panel.custom1 "$O/res.zip"

echo "[3/7] javac (beta full source + custom patches + updater)"
javac --release 8 -Xlint:-options -cp "$JAR" -d "$O/classes" \
  $(find "$SRC/src" "$O/gen" -name '*.java')

echo "[4/7] d8 -> classes.dex"
"$BT/d8" --lib "$JAR" --min-api 26 --output "$O/dex" \
  $(find "$O/classes" -name '*.class')

echo "[5/7] 塞入 dex（只追加，不重压 arsc）"
(cd "$O/dex" && zip -q -j ../base.apk classes.dex)

echo "[6/7] 沿用官方 beta so/assets（GPU/驱动/固件/网络/内核新特性全保留）"
(cd "$O/extract" && unzip -q "$OFFICIAL" 'lib/*' 'assets/*')
(cd "$O/extract" && zip -q -r ../base.apk lib assets)

echo "[6b/7] zipalign -p 4（resources.arsc 保持 Stored + 对齐）"
"$BT/zipalign" -f -p 4 "$O/base.apk" "$O/aligned.apk"

echo "[7/7] 用专属密钥签名（与已装 custom 版一致，可覆盖）"
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" "$O/aligned.apk"

echo "=== 完成 ==="
ls -l "$OUT"
