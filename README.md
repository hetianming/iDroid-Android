# iDroid 定制版（iDroid-Android）

基于 [tiann/iDroid](https://github.com/tiann/iDroid) 的**第三方定制构建**，跟随官方版本更新（当前基线：官方 beta `0.8-8-gf2adafd`，即 v0.8 之后 8 个提交）。

> iDroid 是一个 ARM64 用户态兼容层（非整机 CPU 模拟），可在安卓手机上运行 iOS。本项目只做定制增强，底层内核/驱动/GPU 全部沿用官方，遵循官方 GPL-3.0 许可。

## 定制功能

- **苹果风格首页**：毛玻璃卡片、苹果 Logo、iOS 系统配色，作为启动入口
- **应用内 IPA 管理**：内置文件浏览器，不调用宿主机文件选择器
- **带进度的 IPA 安装**：安装队列 + 实时进度
- **16 并发下载 / 断点续传 / 息屏下载保活**
- **边缘手势**：上滑回 iOS 桌面、下滑回软件主界面（iOS 后台继续运行）、双击任务栏、左边缘长按 1.5 秒上锁/解锁；双击返回键也可回主界面
- **满屏拉伸、iPad 重力感应、双开包名**（`dev.idroid.panel.custom1`，可与官方版共存）

### 自动更新（GitHub）

每次打开软件自动检测本仓库的最新 Release，发现新版本弹出**玻璃风格卡片**（版本号 / 更新日志 / 大小 + 立即更新 / 跳过 / 稍后）：

1. 检测：GitHub Releases API 多端点竞速（直连 + 国内代理兜底）
2. 下载：断点续传 + 大小/ZIP 完整性双校验，进度条实时显示
3. 安装：**ROOT 静默安装**（`pm install -r`），需授予本应用 ROOT 权限

> 安装更新用的 ROOT 只执行 `pm install`，**不 hook SystemUI、不修改锁屏/状态栏**，不影响系统解锁。首页也有「检查更新」手动入口。

官方 beta 新特性全部保留：横屏启动/旋转、Apple Pencil、位置服务桥接、IOSurface 持久化、Safari 图片修复等。

## 下载 / 安装

- 最新 APK 见 [Releases](../../releases) 或 `releases/` 目录。
- 与官方版同签名体系下的自定义包名，**可直接覆盖旧版 custom 包**；与官方 `dev.idroid.panel` 为双开共存关系。
- 首次运行需按引导安装固件（不重复下载已有固件）。

## 构建

依赖 Android SDK（build-tools 34.0.0、platform android-36）、JDK、`aapt2/d8/apksigner/zipalign`。

```sh
# 修改 build.sh 内 SDK / 官方 APK / 签名路径后执行
sh build.sh
# 产物：/workspace/iDroid-v0.8beta-custom1.apk
```

构建原理：以官方 APK 的 `lib/` 与 `assets/` 为基底（内核、驱动、固件、GPU 全保留），Java 源码用 `javac --release 8` 编译、`d8` 转 dex；Java 包名保持 `dev.idroid.panel`（JNI 符号匹配），安装 ID 通过 `aapt2 --rename-manifest-package` 改为 `dev.idroid.panel.custom1`，`resources.arsc` 保持 Stored 并对齐，最后用专属密钥签名。

## 许可

本项目为对 [tiann/iDroid](https://github.com/tiann/iDroid) 的定制修改，遵循 **GPL-3.0-or-later**。底层 iDroid 内核与库的版权归原作者所有。更新模块参考了开源项目 [hetianming/gunyah-AndunxVM](https://github.com/hetianming/gunyah-AndunxVM)（GPL-3.0），已由 Kotlin 翻译为 Java 并改为本项目的自更新实现。详见 [LICENSE](LICENSE)。
