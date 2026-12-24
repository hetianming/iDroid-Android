# AndmiOS

> 基于 [tiann/iDroid](https://github.com/tiann/iDroid) 的第三方定制构建，在**官方完整源码**之上叠加首页、应用商店、文件管理、独立音量、开机动画与导航隔离等增强。
>
> - **安装包名**：`com.AndtmiOS.He`（显示名 **AndmiOS**）
> - **官方基线**：`0.12.0-193-gb0020f93`（versionCode 1694）
> - **当前交付**：[GitHub Release 下载](https://github.com/hetianming/iDroid-Android/releases/tag/0.12.0-193-gb0020f93-andmios-c1694) · [`releases/AndmiOS-0.12.0-193-gb0020f93-home-20261224-2205.apk`](releases/AndmiOS-0.12.0-193-gb0020f93-home-20261224-2205.apk)
> - **许可**：GPL-3.0，与官方一致，见 [LICENSE](LICENSE)

> ## 核心原则
> **官方功能一点不砍，我们的定制全部保留，重复实现若官方已修复即撤掉用官方的。**
> 所有定制都收敛在 [`overlay/`](overlay/) 与 [`overlay/sync-and-build.sh`](overlay/sync-and-build.sh) 中：每次官方更新，只需拉官方最新源码后重放一次脚本，即可自动得到「官方最新版 + 全部定制」的安装包，不需要人工逐条重新修。

---

## 目录

- [功能总览](#功能总览)
- [功能详解](#功能详解)
  - [1. 首页与启动](#1-首页与启动)
  - [2. 开机动画](#2-开机动画)
  - [3. App Store 与下载管理](#3-app-store-与下载管理)
  - [4. 文件管理与 IPA 安装](#4-文件管理与-ipa-安装)
  - [5. 音量独立调节](#5-音量独立调节)
  - [6. 内置导航隔离模块（NoNavBar）](#6-内置导航隔离模块nonavbar)
  - [7. 手势与默认设置](#7-手势与默认设置)
- [目录结构](#目录结构)
- [跟随官方更新 / 构建](#跟随官方--构建)
- [安装说明](#安装说明)
- [致谢与许可](#致谢与许可)

---

## 功能总览

| 模块 | 说明 |
|---|---|
| 首页 | iOS 风格启动页，纯白苹果 LOGO，应用启动优先进首页；右上角电池长按 1.5s 返回 |
| 开机动画 | 薄荷绿安卓机器人捧被咬红苹果，纯黑无背景、匀速推镜、交替单眼眨眼、保留特效配音 |
| App Store | 精选/应用/搜索/软件源，AltStore / SideStore JSON 源，稳定下载源 |
| 下载管理 | 独立下载管理页，后台下载、暂停/继续、重试、进度与详情 |
| 文件管理 | 内置单栏文件管理，浏览/复制/移动/重命名/删除，长按菜单与批量安装 IPA |
| IPA 安装 | 本地文件、URL 链接、商店、文件管理多渠道；root 静默安装到 iOS |
| 音量 | 宿主媒体音量与 iOS 音量独立：进 iOS 拉满并记忆原值，回首页精确恢复 |
| NoNavBar | 内置 Xposed 模块 v1.9，进 iOS 隐藏宿主导航条/状态栏，回首页恢复，锁屏保留时钟 |
| 默认设置 | 界面大小默认「自动」，Immersive 默认开启，宿主机最近任务仅一张卡片 |

---

## 功能详解

### 1. 首页与启动

- App 启动、通知栏点击**优先进首页**，在首页点「启动 iOS」才进入客体系统。
- 首页保留原版纯白苹果矢量标 `ic_apple_logo`；桌面图标为独立蓝渐变图标，与官方图标不冲突。
- 首页右上角电池区域**长按 1.5 秒**可随时返回首页。
- 首页与 iOS 共用同一个 task（`singleTask`，无独立 `taskAffinity`），宿主机最近任务只显示一张卡片。
- 包名改为 `com.AndtmiOS.He` 并唯一化全部 provider authorities 与 shortcuts；Java/JNI 内部包名仍为 `dev.idroid.panel`，保证与官方 JNI 完全兼容，也可与官方版**双开共存**。

### 2. 开机动画

- 「原神启动」特效之后的安卓吃苹果动画独立设计：只保留**薄荷绿安卓机器人捧被咬红苹果**，纯黑底、无光晕/粒子/背景。
- 采用**匀速电影推镜（由小变大）** + **每秒交替单眼 wink** + 固定微笑，并保留参考视频原音轨特效配音（`assets/boot_sound.mp3`）。
- 素材为 `boot_char.webp` / `boot_char_winkL.webp` / `boot_char_winkR.webp`，`BootAnimation.draw()` 带异常兜底，任何单帧异常只跳过该帧，不会杀死宿主进程连坐客体。

### 3. App Store 与下载管理

- 内置 App Store：精选、应用、搜索、软件源四个标签；支持添加 AltStore / SideStore 格式 JSON 源，内置稳定源默认启用。
- 独立「下载管理」页：后台下载、暂停/继续、重试、删除，显示进度、速度与文件路径，下载完成后可直接安装到 iOS。

### 4. 文件管理与 IPA 安装

- 内置单栏文件管理，支持浏览内部存储、隐藏文件、复制/移动/重命名/新建文件夹/删除、长按操作菜单与多选。
- Android 11+ 通过 root 执行 `appops set` 静默授予「所有文件访问」，失败再回退系统设置引导。
- 可点按 `.ipa` 安装、选择多个 IPA 批量加入安装队列，也可选 `.ipsw` / `.zip` 固件进入固件安装流程；root 环境下静默安装到 iOS。

### 5. 音量独立调节

- 进 iOS 时把宿主 `STREAM_MUSIC` 拉满提供余量，并记忆用户原音量（静态变量 + SP 持久化 + generation 令牌防 recreate 竞态）。
- iOS 内音量作为每音轨增益 `appGain × focusGain`，**不写宿主音量**，因此 iOS 音量与宿主音量互不干扰。
- 回首页 300ms 后精确恢复记忆值；若期间快速重进 iOS，记忆值不会被误清。

### 6. 内置导航隔离模块（NoNavBar）

- 修复适配版 `NoNavBar.iDroid-AndmiOS-v1.9.apk` 已内置为 `assets/nonavbar_hook.apk`。
- 首页「手势指南」弹窗（iOS UIAlertController 风格）中提供一键安装按钮，root 静默安装并自动处理旧版签名冲突。
- 模块进入 iOS 前台时隐藏宿主导航条与状态栏，返回首页自动恢复；**锁屏时不隐藏状态栏，保留锁屏时钟与通知**。
- 适配 `com.AndtmiOS.He` 与官方 `dev.idroid.panel` 双包名，作用域需勾选「系统界面」+「AndmiOS」。独立包见 `NoNavBar.iDroid-AndmiOS-v1.9.apk`。

### 7. 手势与默认设置

- 原生 iOS 手势完整保留；首页手势指南内置模块说明与启用步骤。
- 界面大小默认 `PhoneDisplay.AUTO(-1)`（自动），Immersive 默认开启；可在「设置」中修改。

---

## 目录结构

```
.
├── app/                  # 完整官方源码 + 已应用的全部定制（可直接构建）
├── overlay/              # 定制叠加层（跟随官方更新的权威来源）
│   ├── sync-and-build.sh # 一键同步官方最新版并重放全部定制、构建交付包
│   ├── build-release.sh  # release 打包与签名脚本
│   └── app/              # 定制 Java / 资源 / assets / 内置 hook
├── releases/             # 交付安装包
├── gpu/ kernel/ guest/   # 官方 GPU、内核、客体相关源码（原样保留）
├── LICENSE               # GPL-3.0
└── README.md
```

---

## 跟随官方更新 / 构建

环境要求：Android SDK（`ANDROID_HOME`，含 build-tools 34.0.0 与 android-37/36 platform）、NDK、JDK、`curl`、`zipalign`/`apksigner`；静默安装等增强功能需要 root。

```sh
# 1) 把签名keystore放到 overlay/release.keystore（仓库不含私钥）
# 2) 跟随官方 beta 最新版：拉取官方源码 -> 幂等重放全部定制 -> 构建签名
sh overlay/sync-and-build.sh beta

# 指定官方 tag
sh overlay/sync-and-build.sh 0.12.0-117-g1c8632da
```

脚本行为：
1. 拉取 `tiann/iDroid` 指定 ref 的干净源码树；
2. 叠加 `overlay/` 中的首页、资源、assets、内置 hook，并幂等清理旧动画/旧资源；
3. 对 `MainActivity` / `SettingsActivity` / `AndroidManifest.xml` / `shortcuts.xml` 等打注入补丁（音量、长按回首页、默认设置、品牌与 authority 唯一化），关键锚点带 `assert`，官方改动导致失配时会**报错停止而非静默出坏包**；
4. 下载同版本官方基底 APK 提取 native so 与固件 assets，用 `build-release.sh` 重新编译 JNI、打包、zipalign、签名；
5. 产出带版本时间戳的 `AndmiOS-*.apk` 交付包。

常规官方更新无需再手工逐条修复；仅当官方重构了被注入方法本身的签名/类名时，才需更新对应锚点。

---

## 安装说明

1. 下载 `releases/` 中的最新 APK 安装（包名 `com.AndtmiOS.He`，可与官方版共存）。
2. 首次使用按提示安装 iOS 固件并完成初始设置。
3. 如需隐藏进入 iOS 时的宿主导航条：在首页「手势指南」点「安装导航隔离模块」，然后到 LSPosed 启用该模块，作用域勾选「系统界面」和「AndmiOS」，重启 SystemUI 或软重启一次生效。

---

## 致谢与许可

- 上游：[tiann/iDroid](https://github.com/tiann/iDroid)，ARM64 用户态兼容层，GPL-3.0。
- 本项目为第三方定制，底层内核/驱动/GPU 全部沿用官方，遵循 [GPL-3.0](LICENSE)。
- 商标与归属说明见 [TRADEMARKS.md](TRADEMARKS.md)；已知问题见 [KNOWN-ISSUES.md](KNOWN-ISSUES.md)。
