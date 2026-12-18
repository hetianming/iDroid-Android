# 自研内核：官方 d3be70f + 机型模拟（--device-model）

本目录是 **官方 upstream commit `d3be70f`（即本项目 base 的 iDroid 版本）的完整 kernel 源码**，
只做了最小改动以支持模拟机型。**不是** IpaBox 的整包内核——官方所有 bug 修复都在。

## 相对官方源码的改动（5 个文件）

| 文件 | 改动 |
|---|---|
| `identity.h` | `Identity` 加 `cpufamily` 字段；新增 `set_device_model()` / `model_overridden()` 声明 |
| `identity.cpp` | 机型表（machine→board/target/cpufamily）；`set_device_model()` 校验并记录；`get()` 所有返回路径经 `finish()` 应用覆盖 |
| `main.cpp` | 解析 `--device-model MODEL`；usage 增加该项 |
| `iokit.cpp` | `configure_platform()` 里用 `identity.machine` 覆写平台专家与 dt root 的 `model`/`compatible` 属性——**设置→关于本机型号名称的数据源** |
| `bsd_sysctl.cpp` | `hw.cpufamily` 改读 `identity.get().cpufamily` |

机型表（与 IpaBox v0.20.0 的 `deviceModelDisplayName` 映射一致，均为 10 字节标识符）：

| 标识符 | 机型 | board | cpufamily |
|---|---|---|---|
| iPhone14,7 | iPhone 14（默认） | D27AP | A15 0xDA33D83D |
| iPhone15,2 / 15,3 | iPhone 14 Pro / Max | D73AP / D74AP | A16 0x8765EDEA |
| iPhone16,1 / 16,2 | iPhone 15 Pro / Max | D83AP / D84AP | A17 Pro* |
| iPhone17,1 / 17,2 | iPhone 16 Pro / Max | D93AP / D94AP | A18 Pro* |
| iPhone18,2 | iPhone 17 Pro Max | D84AP | A18 Pro* |

\* A17/A18 无公开 cpufamily 常量，暂用 A16 值（0x8765EDEA）作为最接近值；仅影响性能档位判断，不影响机型名称。

## 重新编译

```sh
NDK=$HOME/android-sdk/ndk/29.0.14206865
cmake -S . -B build -G Ninja -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-33
cmake --build build
# 产物 build/ikernel -> 拷为 app/prebuilt/libikernel-custom.so
```

静态链接（`-static`）、`#include "identity.h"`、编译参数与官方 `scripts/build.sh` 一致。

## 官方更新后如何重新套用

当 base 从 d3be70f 升到新 commit 时：
1. 用新 commit 的 kernel 源码替换本目录（保留本 BUILD.md）
2. 按上表重新施加 5 处改动（新版本函数名/位置可能微调，逻辑不变）
3. 重新编译并更新 `app/prebuilt/libikernel-custom.so`
4. Java 侧无需改：`Kernel.java` 传 `--device-model`，`build.sh` 注入 prebuilt 内核
