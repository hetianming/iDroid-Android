# AndmiOS

> 基于官方完整源码的第三方定制构建：在安卓手机上原生运行 **iOS**，并在首页内置完整 **华为原版 HarmonyOS 7「鸿蒙空间」（Droidmony）**，配 iOS 风格首页、内置导航隔离与软件更新等增强。
>
> - **安装包名**：`com.AndtmiOS.He`（显示名 **AndmiOS**）
> - **官方基线**：`tiann/iDroid` `v0.12.0` 系列主线（版本串 `0.12.0-193-gb0020f93`，上游 commit `6071077`）
> - **当前版本**：`v1748`（`versionCode=1748` / `versionName=0.12.0-193-gb0020f93-home-1748`）
> - **当前交付**：[AndmiOS v1748 · 内置 Droidmony 鸿蒙空间 + Hook 适配](https://github.com/hetianming/iDroid-Android/releases/tag/andmios-c1748) · [直接下载 APK](https://github.com/hetianming/iDroid-Android/releases/download/andmios-c1748/AndmiOS-v1748-Droidmony.apk)
> - **软件内更新检测地址**：`https://api.github.com/repos/hetianming/iDroid-Android/releases/latest`（每次发布均在本仓库，软件更新页可直接检测并升级）
> - **更新日记**：[CHANGELOG-ANDMIOS.md](CHANGELOG-ANDMIOS.md)
> - **许可**：GPL-3.0，与官方一致，见 [LICENSE](LICENSE)

---

## 目录

- [官方来源与致谢](#官方来源与致谢)
- [功能总览](#功能总览)
- [使用介绍](#使用介绍)
  - [1. 首页与启动](#1-首页与启动)
  - [2. 进入 iOS](#2-进入-ios)
  - [3. 进入鸿蒙空间](#3-进入鸿蒙空间)
  - [4. 返回首页与隐藏宿主机导航栏](#4-返回首页与隐藏宿主机导航栏)
  - [5. 软件更新](#5-软件更新)
  - [6. App Store、下载管理与文件管理](#6-app-store下载管理与文件管理)
  - [7. 独立音量与开机动画](#7-独立音量与开机动画)
- [目录结构](#目录结构)
- [构建](#构建)
- [安装说明](#安装说明)

---

## 官方来源与致谢

AndmiOS 的所有核心运行能力均来自以下开源项目，在此向原作者与社区致以感谢：

| 部分 | 官方主仓库 | 说明 |
|---|---|---|
| **iOS 引擎** | [tiann/iDroid](https://github.com/tiann/iDroid) | 在 arm64 安卓上原生运行未修改的 iOS：不使用 CPU 模拟、不使用虚拟机管理程序，由 `ikernel` 替代 XNU 内核，固件从 Apple 服务器按需下载。AndmiOS 完整沿用其官方 iOS 引擎与启动链，仅叠加外围体验定制。 |
| **鸿蒙空间引擎** | [NarYuki/Droidmony](https://github.com/NarYuki/Droidmony) | 以普通 App 方式在 arm64 安卓上原生运行 **HUAWEI 原版 HarmonyOS 7**，免 Root、免虚拟机。AndmiOS 内置其 `v0.2.0` 完整 APK（`assets/droidmony.apk`），首次进入鸿蒙空间时安装到手机；引擎本身以 AGPL-3.0 开源。 |
| **HarmonyOS 固件** | HUAWEI 官方服务器（由 Droidmony 按需下载） | 手机版 Pura 70 Pro+ 约 7GB、桌面版 MateBook Pro 约 12GB，也可使用已有的官方更新包；AndmiOS 不再内置或分发任何华为固件。 |

> 鸿蒙空间运行的是**华为原版 HarmonyOS 7**（Pura 70 Pro+ / MateBook Pro），不是开源 OpenHarmony；Droidmony 仍在开发中，目前主要支持 Snapdragon 机型，部分 Mali / Immortalis GPU 为试验支持，AppGallery 下载、通话短信暂不支持。

---

## 功能总览

| 模块 | 说明 |
|---|---|
| 首页 | iOS 风格启动页，保留原版 `ic_apple_logo`；仅保留鸿蒙 LOGO +「鸿蒙空间」四字名入口 |
| iOS | 沿用官方 iDroid 引擎，完整原生 iOS 手势与体验 |
| 鸿蒙空间 | 内置 Droidmony v0.2.0 引擎，进入华为原版 HarmonyOS 7（免 Root、免虚拟机），固件由 Droidmony 按需下载或本地更新包导入 |
| 导航隔离 | 内置 Xposed/LSPosed 模块 `NoNavBar` v6.6，进 iOS / HarmonyOS 画面隐藏宿主机状态栏与导航条，回首页恢复，锁屏时钟正常 |
| 软件更新 | 检测本仓库最新 Release，国内多线路测速 + 16 线程满速下载 + root 静默安装 |
| App Store | 精选 / 应用 / 搜索 / 软件源，支持 AltStore / SideStore JSON 源 |
| 文件管理 | 内置单栏文件管理，浏览、复制、移动、重命名、删除，长按菜单与批量安装 IPA |
| 音量 | 宿主媒体音量与 iOS 音量独立，进 iOS 拉满并记忆原值，回首页精确恢复 |
| 开机动画 | 薄荷绿安卓机器人捧被咬红苹果，纯黑底、匀速推镜、交替单眼眨眼，保留特效配音（可开关） |

---

## 使用介绍

### 1. 首页与启动

- 打开 AndmiOS、或点击常驻通知，**优先进入首页**，不会直接启动客体系统。
- 首页保留官方原版纯白苹果矢量标 `ic_apple_logo`，不做替换；桌面图标为独立蓝渐变图标，可与官方 iDroid 双开共存。
- 首页提供两个入口：**启动 iOS**、**鸿蒙空间**（蓝色 12 瓣鸿蒙 LOGO + 四字名，无边框、透明背景）。
- 首页右上角电池区域**长按 1.5 秒**可随时返回首页。
- 首页「手势指南」弹窗（iOS UIAlertController 风格）提供返回说明与导航隔离模块一键安装按钮。

### 2. 进入 iOS

- 在首页点「启动 iOS」，首次按官方 iDroid 流程准备固件后即可进入原生 iOS。
- iOS 侧手势、内核、启动链完全沿用 [tiann/iDroid](https://github.com/tiann/iDroid) 官方实现。
- 进入 iOS 前台时，导航隔离模块自动隐藏宿主机状态栏与底部导航条/手势；**长按右上角电池图标 1.5 秒返回 AndmiOS 首页**，返回后自动恢复宿主机状态栏与导航栏。

### 3. 进入鸿蒙空间

Droidmony v0.2.0 运行引擎已内置在 AndmiOS 中，免 Root、免虚拟机：

1. 在首页点「鸿蒙空间」进入连接页；若宿主机环境未就绪，会先弹出「启动鸿蒙前 · 环境准备」面板（已 Root 可一键自动完成开发者选项、子进程限制、后台白名单与权限；未 Root 按卡片逐项设置后点「重新检测并继续」）。
2. 点「进入鸿蒙空间」：首次会把内置的 `assets/droidmony.apk` 安装到手机（Root 静默安装，无 Root 调起系统安装器），随后自动拉起 Droidmony。
3. **首次配置容器**：在 Droidmony 中按引导从 HUAWEI 服务器下载约 7GB 原版 HarmonyOS 7 固件（桌面版 12GB，需至少 13GB / 22GB 可用空间），也可选择已有的官方更新包；创建容器并启动即可进入 HarmonyOS 桌面。已配置过容器且开启自动启动时，再次点「进入鸿蒙空间」会直接恢复上次容器。
4. 进入 HarmonyOS 画面（`moe.n4tsu.ash/.Main`）后，导航隔离模块自动隐藏宿主机状态栏与导航条；返回 Droidmony 设置页或切回 AndmiOS 首页即自动恢复。

### 4. 返回首页与隐藏宿主机导航栏

- **iOS**：长按右上角电池图标 1.5 秒返回首页。
- **鸿蒙空间**：在 HarmonyOS 画面用**三指菜单**返回 Droidmony，再切回 AndmiOS 首页；或直接从多任务切回首页。
- 进入 iOS 前台或 HarmonyOS 画面（`moe.n4tsu.ash/.Main` / `.Menu`）时自动隐藏宿主机状态栏与导航条；**从顶部下滑可唤出被隐藏的宿主机状态栏**；返回首页后自动恢复，锁屏大时钟正常显示。
- 需先在首页「手势指南」中安装内置 `NoNavBar` v6.6 模块（`versionCode=66`），并在 LSPosed 中启用、勾选作用域「系统界面」+「AndmiOS」后重启 SystemUI（或重启手机）生效。该模块沿用已验证的隐藏/恢复与锁屏时钟保护机制，仅把前台白名单扩展到 `.MainActivity`、`.HarmonyActivity`、`.DisplayActivity` 与 `moe.n4tsu.ash` 的 `.Main` / `.Menu`；首页 `HomeActivity` 与 Droidmony 设置页 `Home` 不受影响，不会锁首页。

### 5. 软件更新

- 首页进入「软件更新」会自动检测 [本仓库最新 Release](https://github.com/hetianming/iDroid-Android/releases/latest)，通过版本号 `andmios-c<code>` 判断是否新版本。
- 检测到新版本后可一键更新：自动测速选择国内加速线路，16 线程分段满速下载，显示百分比、速度、大小与预计剩余时间；root 环境支持静默安装覆盖。
- **请始终以本仓库 `hetianming/iDroid-Android` 的 Release 为准**，其他仓库的发布不会被软件检测到。

### 6. App Store、下载管理与文件管理

- **App Store**：精选、应用、搜索、软件源四个标签；支持添加 AltStore / SideStore 格式 JSON 源，内置稳定源默认启用。
- **下载管理**：独立页面，后台下载、暂停/继续、重试、删除，显示进度、速度与文件路径。
- **文件管理**：内置单栏文件管理，支持浏览内部存储与隐藏文件、复制/移动/重命名/新建文件夹/删除、长按菜单与多选。
- **IPA 安装**：本地文件、URL 链接、商店、文件管理多渠道；可批量加入安装队列，root 环境下静默安装到 iOS。

### 7. 独立音量与开机动画

- **独立音量**：进 iOS 时把宿主 `STREAM_MUSIC` 拉满提供余量并记忆原音量；iOS 内音量作为每音轨增益，不写宿主音量；回首页 300ms 后精确恢复记忆值。
- **开机动画**：「原神启动」特效之后为薄荷绿安卓机器人捧被咬红苹果，纯黑无背景、匀速推镜、交替单眼眨眼，保留参考视频原音轨特效配音；可在设置中开关。

---

## 目录结构

```
.
├── app/                  # 完整官方源码 + 已应用的全部定制（含内置 Droidmony 引擎与 NoNavBar v6.6）
├── CHANGELOG-ANDMIOS.md  # AndmiOS 更新日记
├── build-release.sh      # release 打包与签名脚本
├── gpu/ kernel/ guest/   # 官方 GPU、内核、客体相关源码（原样保留）
├── overlay/ releases/    # 历史定制叠加层与交付包归档
├── LICENSE               # GPL-3.0
└── README.md
```

---

## 构建

环境要求：Android SDK（`ANDROID_HOME`，含 build-tools 34.0.0 与 android-36/37 platform）、NDK、JDK、`curl`、`zipalign`/`apksigner`；静默安装等增强功能需要 root。

```sh
# 1) 将签名 keystore 放到 overlay/release.keystore（仓库不含私钥）
# 2) 构建并签名
./build-release.sh
```

如需跟随官方主线升级：拉取 [tiann/iDroid](https://github.com/tiann/iDroid) 对应分支最新源码后，重放 `app/` 中的 AndmiOS 定制文件并重新构建。

---

## 安装说明

- 从 [AndmiOS v1748 Release](https://github.com/hetianming/iDroid-Android/releases/tag/andmios-c1748) 下载 `AndmiOS-v1748-Droidmony.apk` 安装。
- 包名与官方 iDroid 不同（`com.AndtmiOS.He`），可与官方版共存；从官方版切换过来时数据不互通。
- Android 12+ 首次进入鸿蒙空间前会显示「环境准备」面板，引导开启开发者选项、关闭「停止限制子进程」、允许后台运行并授予通知等权限；已 Root 的设备可点「一键完成全部设置」自动配置（含 Droidmony 后台白名单），以后免手动。
- 安装后在首页「手势指南」一键安装并启用 NoNavBar v6.6 模块，即可获得与 iOS 一致的隐藏效果（进入 iOS / HarmonyOS 画面时隐藏宿主机状态栏与导航条，锁屏大时钟保持正常）。

---

## 致谢

再次感谢 [tiann/iDroid](https://github.com/tiann/iDroid)、[NarYuki/Droidmony](https://github.com/NarYuki/Droidmony)（其本身也致谢 iDroid），以及此前 [corespaceteam/MMSpace](https://github.com/corespaceteam/MMSpace) 与 [OpenHarmony](https://gitee.com/openharmony) 社区提供的优秀开源基础，让在安卓手机上同时体验原生 iOS 与 HarmonyOS 成为可能。
