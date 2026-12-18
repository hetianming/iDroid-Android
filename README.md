# iDroid 定制版（iDroid-Android）

> 基于 [tiann/iDroid](https://github.com/tiann/iDroid) 的**第三方定制构建**，在官方完整功能之上叠加独有增强。当前基线：官方内测版 `0.10-140-gd3be70f`；当前版本 **custom23 / v1124**。版本号跟随官方，末尾以 `-customN` 标识定制。

> ## ⚠️ 升级铁律（每次跟随官方更新前必读）
> **基于官方最新版本的完整源码，加入我们全部独有定制；官方功能一点不能砍；我们重复的实现若官方已修复就撤掉用官方的。目标是「官方完整功能 + 我们全部定制」的去重叠加。**
> 详见 [CUSTOMIZATION_RULES.md](CUSTOMIZATION_RULES.md)。历史教训：custom14 曾只换 so 未融合官方 Java 新功能，已列为反面案例，绝不再犯。
> 官方大更新（内测/正式）都跟进，但只在明确要求更新时才动，不逐个内测版更新。

> **一句话定位**：iDroid 是 ARM64 用户态兼容层（非整机 CPU 模拟），可在安卓手机上运行 iOS。本项目只做定制增强，底层内核/驱动/GPU 全部沿用官方，遵循官方 GPL-3.0 许可。与官方版**双开共存**（包名 `dev.idroid.panel.custom1`），签名指纹 `1996…bc47` 不变，可覆盖旧定制版。

---

## 目录

- [功能总览](#功能总览)
- [功能详解](#功能详解)
  - [1. NoNavBar 手势系统](#1-nonavbar-手势系统)
  - [2. 机型模拟](#2-机型模拟)
  - [3. 大核高性能模式](#3-大核高性能模式)
  - [4. IPA 应用商店](#4-ipa-应用商店)
  - [5. 音量独立调节](#5-音量独立调节)
  - [6. 应用内自动更新](#6-应用内自动更新)
  - [7. 内建文件管理器与固件安装](#7-内建文件管理器与固件安装)
  - [8. 显示与外观](#8-显示与外观)
  - [9. 官方完整功能（全部保留）](#9-官方完整功能全部保留)
  - [10. 多语言（7 种）](#10-多语言7-种)
- [版本历史](#版本历史)
- [下载 / 安装](#下载--安装)
- [构建](#构建)
- [维护约定](#维护约定)
- [致谢与原作者](#致谢与原作者)
- [许可](#许可)

---

## 功能总览

| 类别 | 功能 | 来源 / 版本 |
|---|---|---|
| 手势 | NoNavBar 模块：隐藏安卓状态栏 + 顶部下拉拦截，仅作用于 iDroid 主界面，底部不占用 iOS 手势 | 独有定制 |
| 手势 | 长按左/右边缘 1.2s 返回软件首页；横屏时返回位置换到顶部/底部；打字不误触 | 独有定制 · custom23 修复 |
| 手势 | 仅一个定制手势：长按左/右边缘 1.2s 返回软件首页（横屏换到顶部/底部、打字不误触）；其余 iOS 手势均为原生，NoNavBar 隔离后自然可用 | 独有定制 · custom23 修复 |
| 机型 | 模拟 iPhone 15/16/17/18 Pro 系列，**名称 / 型号名称 / 型号三栏全改** | 独有定制 · custom18–20 |
| 性能 | 大核高性能模式（默认关，手动开），2P+6E 机型帧线程 pin 到大核 | 独有定制 · custom21–22 |
| 商店 | IPA 应用商店：12 内置源 + 自定义源、多源合并去重、后台下载 + 下载管理 | 独有定制 · custom12+ |
| 音频 | iOS 音量独立调节（软件增益，不改宿主音量条），可一键切回官方同步 | 独有定制 · custom10 |
| 更新 | GitHub 自动更新：多端点竞速 + 国内加速 + 断点续传 + ROOT 静默安装/系统安装器兜底 | 独有定制 |
| 文件 | 内建文件管理器、隐藏文件过滤、ROOT/无 ROOT 本地固件安装、aria2 高速下载（可选） | 独有定制 |
| 显示 | 满屏拉伸、自定义分辨率、灵动岛/刘海、夜间模式、黑边裁剪；屏幕方向用官方方向锁逻辑 | 独有定制 + 官方 |
| 兼容 | 与官方版双开共存（包名 `dev.idroid.panel.custom1`） | 独有定制 |
| 官方 | 越狱引导、Tweak 注入、Apple Pencil、Mac 键盘、视频硬解、GPU 渲染等**一点不砍** | 官方全量保留 |
| 语言 | 简体中文 / English / 繁體中文 / 日本語 / 한국어 / Bahasa Indonesia / Türkçe | 7 语言 |

---

## 功能详解

### 1. NoNavBar 手势系统

这是本项目最核心的定制，目标是**完全正常使用原生 iOS 全部手势，不用担心误触安卓导航栏和状态栏**。

**前提**：在 LSPosed 中激活 NoNavBar 模块（勾选「系统界面」作用域后重启手机）。模块 APK 已内置本软件，更新或启动时会自动安装——前提是已给本软件授予 ROOT 权限（Magisk / KernelSU / APatch）。若没装上，请先授权 ROOT 再重开本软件。模块只在**未安装或版本低于内置版本**时安装一次；已装内置版本（含 LSPosed 隐藏模块场景，靠 root 兜底检测）即跳过，**升级软件不会重复重装**、不再弹「模块已更新」提示（custom24 修复）。

模块**仅 hook iDroid 主界面**（`dev.idroid.panel.MainActivity`），不影响其它 App，也不占用屏幕底部 iOS 手势区。

**应用层只实现一个定制手势**，其余 iOS 手势全部是原生：

- **我们实现的定制手势：长按左/右边缘 1.2 秒 → 返回软件首页**（iOS 后台继续运行）。这是唯一由本应用层处理的手势，手势引导弹窗也只显示这一条。
- **iOS 其它手势均为原生**：顶部下滑通知中心/控制中心、底部上滑回主屏、边缘双击任务栏、左边缘长按锁屏等，**不是我们实现的**。NoNavBar 模块把安卓导航栏/状态栏隔离后，这些 iOS 原生手势自然可用，应用层不再做任何分流手势。

> 早期版本（v14.1 之前）曾做过一套应用层分流手势，后来确认 iOS 原生手势在 NoNavBar 隔离后即可正常工作，已全部撤销，相关旧文案仅作为历史残留留在多语言资源里、不再展示。

**长按返回首页的细节**：
- 左右两边各约 **40dp** 宽感应区，比早期版本更易按到。
- **打字不误触**（custom23 修复）：底部约 300dp（iOS 键盘区）与顶部约 56dp（下拉通知区）内**不触发**长按，打字时长按边缘字母键（如产生重复字母 `ffff`/`ddd`）不会再被误判成返回首页；短按仍正常传给 iOS，不误吞按键。
- **横屏位置变化**：iOS 开启自动旋转（方向传感器）变横屏时，长按返回的位置会换到屏幕**顶部和底部**——左右侧返回不了首页时，改按顶部或底部边缘长按即可正常返回。这是 iOS 系统方向传感行为，代码不做额外处理，仅文案告知用户。

### 2. 机型模拟

设置 →「模拟机型信息」可选机型，让「关于本机」的**名称、型号名称、型号三栏全部随机型变化**（不是只改一个显示名）：

- **名称** = 客体内 `kern.hostname` / identity `hostname`。
- **型号名称** = IOKit `product-name`，由 IpaBox 内核按 `--device-model` 参数查表覆写。
- **型号** = `registry.bin` 的 SKU + 地区信息（如 `MTQ43CH/A`）；Java 侧对 5 位 SKU 做等长替换，并改标识符。

可选预设（8 款）：

| 显示名 | 标识符 | SKU |
|---|---|---|
| iPhone 15 Pro | iPhone16,1 | MTQ43 |
| iPhone 15 Pro Max | iPhone16,2 | MU2P3 |
| iPhone 16 Pro | iPhone17,1 | MYLR3 |
| iPhone 16 Pro Max | iPhone17,2 | MYTQ3 |
| iPhone 17 Pro Max | iPhone18,2 | MG8T4 |
| iPhone 18 | iPhone15,4 | MC8T4 |
| iPhone 18 Pro | iPhone15,2 | MFQT4 |
| iPhone 18 Pro Max | iPhone15,3 | MFG04 |

内核机型表由 build.sh 对 `libikernel-ipabox.so`（IpaBox v0.20.0）做字节 patch 补上 iPhone 18 系列；切换机型会清 MobileGestalt 缓存，**重启 iOS 后生效**。默认机型为 `iPhone14,7`（即关闭模拟时的官方原样）。

### 3. 大核高性能模式

针对 2 大核机型（如 2P+6E）的帧率优化，**默认关闭**，需要时手动开：

> 背景：iDroid 官方 `gpu/host/gpu_perf.hpp` 写死"少于 4 个性能核就不把帧线程 pin 到大核、连 nice -8 都不给"，作者理由是 2 个大核上挤几十个帧线程反而更卡。真机上开启后反而更流畅，因此做成开关让用户自选。

- **开启路径**：设置 → 显示 →「大核高性能模式」，打开前弹警告（2 大核机型可能更卡、官方默认关、随时可关、**重启 iOS 后生效**）。
- **实现方式**：新增 `libgpuhost_hp.so`，与官方原版逐字节相同，仅 patch 2 处立即数（门槛 `cmp x8,#4→#2`、`cmp x3,#2→#1`），让 2 个大核通过并 pin 帧线程到性能核 + nice -8。原版 `libgpuhost.so` 一字未动；build.sh 从基底 so **现场 patch** 生成 hp 版，基底变了会自动 assert 失败回退，保证与基底配套、不丢官方修复。
- **安全性**：只改 2 个字节、不动指令、文件大小不变；4+ 大核机型用 hp 版判断结果与原版完全一致（等价），无副作用。
- **真机实测**：一加（2P+6E）开启后从原先中位数约 42fps 提升到**稳 60–100fps、峰值 120fps**。代价是大核持续高负载可能更耗电发热，按需求选择。

### 4. IPA 应用商店

首页「IPA 软件商店」入口，苹果风格应用商店界面。

- **12 个内置源**（可在软件源管理里查看，支持添加自定义源）：AltStore 官方源、SideStore 社区源、AltGallery、OwO Repo（微信/抖音/B站）、nabzclan、CyPwn、Omni、wuxu Complete+、Yakult00、GodKerwin、Bakaflamemaster、laincat 工具箱源。
- **多源合并 + 去重聚合**：同一应用按包名聚合成一条、自动取最高版本；国内常用 App（微信/抖音/B站国际版/闲鱼/高德/百度地图等）置顶并修正分类。
- **加速与缓存**：源 JSON 与图标走多镜像加速（失败回退直连）、磁盘缓存二次进入秒显、后台静默刷新、图标字母占位防错位；解析兼容 `versions[]` / `data/packages`、BOM、尾随逗号、`lock` 过滤等格式。
- **后台下载 + 下载管理**：安装转入前台服务，通知栏实时显示进度/速度并可取消，支持多任务并发；右上角胶囊按钮显示进行中数量与总速度，点进全屏下载管理页（统计 / 进行中 / 已完成 / 重试 / 空状态）。
- **下载可靠性**：分段下载校验 206 与区间匹配，否则回退单线程；先落临时文件并校验 ZIP 头为有效 IPA 才交给安装器，修复"下载完成却安装失败"。

### 5. 音量独立调节

官方把 iOS 音量与宿主机媒体音量双向绑定，导致 iOS 音量总跟着宿主机走。本定制改为：

- iOS 音量走 App 内部**软件增益**（PCM 写入 AudioTrack 前乘增益系数），彻底不再调用 Android 音量 API，宿主机任何音量条都不会被 iDroid 改动，可像抖音一样对 iDroid 单独设音量。
- 同时切断"手机 → iOS"回写，两边互不干扰。
- 设置页「应用音量单独调节」开关：**开=音量独立（默认）**，关=恢复官方双向同步；状态持久化、即时生效。macOS 设备保持官方原生行为不变。

### 6. 应用内自动更新

每次打开软件自动检测本仓库最新 Release，发现新版本弹出**玻璃风格卡片**（版本号 / 更新日志 / 大小 + 立即更新 / 跳过 / 稍后）：

1. **检测**：GitHub Releases API 多端点竞速（直连 + 国内代理兜底）。
2. **下载**：并发探测节点选最快、断点续传、龟速自动换节点；大小 + ZIP 完整性双校验，进度条实时显示速度。
3. **安装**：已授予 ROOT 时 `pm install -r` 静默安装；未授予 ROOT 或静默安装被拒时，自动交给 Android 系统安装器确认安装（双路径）。首页也有「检查更新」手动入口。

> 更新用的 ROOT 只执行 `pm install`，不 hook SystemUI、不修改锁屏/状态栏，不影响系统解锁。

### 7. 内建文件管理器与固件安装

- **内建文件管理器**：不调用宿主机文件选择器；根目录 `/sdcard`，首次启动经 root 静默授予文件访问权限。
- **隐藏文件过滤**：过滤以 `.` 开头的隐藏文件/文件夹，列表更干净。
- **本地固件安装**：ROOT 设备补齐存储权限声明后静默授权，直接打开绝对路径 IPSW/IPA 安装；无 ROOT 且未授予"所有文件访问"时显示引导卡片跳系统设置授权，返回后自动刷新，用 Java `File` API 列出 IPSW/IPA 并安装。
- **aria2 高速下载（可选，默认关）**：内置官方 aria2 1.37 aarch64 静态可执行文件，多线程满速下载完整 IPSW，支持断点续传、真实进度/速度；下载界面有独立「高速下载（aria2）」按钮，设置里另有总开关。失败自动回退官方下载器。代价是比按需下载多耗流量与存储，由用户自选。

### 8. 显示与外观

- **满屏拉伸 / 自定义分辨率**：支持 720×1584 等自定义分辨率与界面大小；第三方 App 上下黑边做 native 显示层裁剪（GPU 读回检测黑边，带阈值/上限/节流防误裁）。
- **灵动岛 / 刘海设置**：可选关闭 / 灵动岛 / 刘海。
- **夜间模式**、定制图标。
- **屏幕方向**：跟随官方 `OrientationLockSync` 方向锁逻辑（与官方一致，无定制旋转按钮）。
- **GPU 与性能**：设置里可选 GPU 驱动（auto / 系统 / turnip / panvk）、CPU 渲染选项、刷新率上限等；官方"受支持 GPU 上最高 120Hz 硬件渲染、帧率跟随安卓屏幕"的能力完整保留（帧率上限取决于屏幕刷新率与 GPU，非锁帧开关）。

### 9. 官方完整功能（全部保留）

按升级铁律，官方功能一点不砍，与官方 so/assets 基底逐字节一致：

- 设置页完整分类（Device / Display / Controls / Apps / Hardware / Language / Support / About）、主题选择器、HyperOS 风格重构。
- Sileo / Procursus 越狱引导与 Tweak 注入、安全模式、权限桥接选择器（Shizuku / Root）。
- Apple Pencil、Mac 键盘映射、位置服务桥接、IOSurface 持久化、Safari 图片修复。
- 视频硬件解码接入 VideoToolbox、H264/NAL 修复、NEON 缩放 native 路径；BGRA10_XR blend、十位数照片、OpenGL ES 视频表面等 GPU 修复。
- CPU 渲染选项、360pt 档位、桌面视频编解码/码率、ADPF/帧流/批量释放等 native 帧管理。
- 横屏启动/旋转、TrollDecrypt 归档安装、macOS Aerial HEVC / Files / 磁盘镜像挂载等。

### 10. 多语言（7 种）

定制界面文案（首页、文件管理器、商店、更新弹框/通知、设置项、手势说明等）全部抽成多语言资源 `strings_custom.xml`，覆盖：

**简体中文 / English / 繁體中文 / 日本語 / 한국어 / Bahasa Indonesia / Türkçe**

在设置里切换「应用语言」后定制界面同步切换；客体 iOS 系统语言独立不受影响。

---

## 版本历史

完整逐版变更见 [RELEASE_NOTES.md](RELEASE_NOTES.md)（GitHub Release 正文即取自该文件）。近期主线：

| 版本 | 主要内容 | 状态 |
|---|---|---|
| custom24 / v1125 | 修复每次打开/升级都重装 NoNavBar 模块（检测已装 v17 即跳过，root 兜底识别隐藏模块） | 本地待实测 |
| custom23 / v1124 | 修复键盘打字误触边缘返回 + 手势说明更新（含横屏提示） | 已发布 |
| custom22 / v1123 | 大核高性能模式正式发布版（功能同 custom21，仅升版本号） | 已发布 |
| custom21 / v1122 | 新增大核高性能模式（默认关，设置手动开） | — |
| custom20 / v1121 | 机型文案中文化 + iPhone 18 系列 + 商店源修复 | — |
| custom19 / v1120 | 完整机型模拟（名称/型号名称/型号三栏全改） | — |
| custom18 / v1119 | 用 IpaBox 内核实现机型模拟 + 优化应用商店 | — |
| custom17 / v1118 | 修复模拟机型（自研官方内核 + `--device-model`） | — |
| custom16 / v1117 | 修复模拟机型（patch registry.bin） | — |
| custom15 / v1116 | 移除底部边缘手势 + 新增模拟机型设置 | 已撤回 |
| custom14 / v1115 | 撤回 custom13（强制竖屏）+ 刷新手势说明 | 已发布 |
| custom1–13 / 更早 | 跟随官方、音量、黑边裁剪、文件管理、自更新加速、商店等 | 见 RELEASE_NOTES |

> 更早期的 `0.10-customN` 主线（文件管理器、aria2、双开、旋转按钮、首页风格等）也完整记录在 RELEASE_NOTES.md。

---

## 下载 / 安装

- 最新 APK 见 [Releases](../../releases)，或 `releases/` 目录。每个 Release 只附最新一个产物。
- 与官方版同签名体系、不同包名（`dev.idroid.panel.custom1`），**可直接覆盖旧定制版**；与官方 `dev.idroid.panel` 为双开共存关系。
- 首次运行按引导安装固件（不重复下载已有固件）。手势功能需在 LSPosed 激活内置 NoNavBar 模块并重启。

---

## 构建

依赖 Android SDK（build-tools 34.0.0、platform android-36）、JDK、`aapt2/d8/apksigner/zipalign`。基底 APK `releases/iDroid-bt-base.apk` 已随仓库提供，无需另行获取。

签名密钥不随仓库分发，请生成自己的密钥并用环境变量传入（脚本不会把密码写死）：

```sh
# 1) 生成你自己的 release 密钥（仅一次）
keytool -genkeypair -v -keystore release.keystore -alias idroid \
  -keyalg RSA -keysize 2048 -validity 10000

# 2) 构建（ANDROID_HOME 默认 $HOME/android-sdk，可省略）
ANDROID_HOME=/path/to/android-sdk \
RELEASE_KEYSTORE=/path/to/release.keystore \
RELEASE_KEYSTORE_PASS=你的密码 \
sh build.sh
# 产物：releases/iDroid-<官方版本>-customN.apk
```

> 用你自己的密钥签名后，签名与官方版/他人构建不同，属于正常的自签名定制包。

构建原理：以官方 APK 的 `lib/` 与 `assets/` 为基底（内核/驱动/固件/GPU 全保留），Java 源码用 `javac --release 8` 编译、`d8` 转 dex；Java 包名保持 `dev.idroid.panel`（JNI 符号匹配），安装 ID 通过 `aapt2 --rename-manifest-package` 改为 `dev.idroid.panel.custom1`，`resources.arsc` 保持 Stored 并对齐，最后用专属密钥签名。机型内核 patch 与大核 hp so patch 均在 build.sh 内对基底文件现场生成，基底变化会自动 assert 校验，不静默套用旧字节。

---

## 维护约定

**核心原则：凡是官方已经修复的问题，我们就撤销自己对应的定制补丁，改用官方实现；不再维护与之重复的本地修复。** 目的是让定制层尽量薄、减少分叉和合并冲突。每次跟随官方更新时逐条比对、去重、在 Release 与 README 写清撤销/改用项。

**发布规则（每次发布必执行）**：发布新版 Release 后，立即删除所有旧 Release（`--cleanup-tag` 一并删 tag），仓库永远只保留最新一个 Release。先发新版确认为 Latest 再删旧的，保证始终有可用版本，不再逐次询问。

> ### 📌 README 同步规则（新增约定，2026-12-19 起，每次必执行）
> **以后每次新增修复或新功能、以及每次发布时，都必须同步更新本 README.md 并随同发布**：
> 1. 功能总览表 + 功能详解：新增功能要补对应章节/表格行；修复要更新相关功能描述（如手势/机型/性能的具体行为）。
> 2. 版本历史表：加入新版本一行（版本号 + 主要内容 + 状态）。
> 3. 发布时把更新后的 README 一并推送，确保 GitHub 仓库首页展示的是最新功能介绍。
> 4. RELEASE_NOTES.md 作为 Release 正文同步更新（标题中文在前）。

**已确认待撤清单**（等下一次跟随官方更新时执行，当前版本先不动）：

- **全屏显示**：官方已修复全屏显示。下次更新撤销本地定制——首页移除 ScrollView 的一屏布局（`HomeActivity`）与 `PanelView` 的满屏拉伸，改用官方实现。
- 其余定制（iOS 风格首页/设置、自更新加速、夜间模式、文件管理器、root/appops 授权、边缘手势、桌面图标、双开 authority 修正等）官方尚未原生提供，继续保留。
- 蓝牙开关为临时兜底（root 命令）；官方桥接正式支持后按本约定撤销。

---

## 致谢与原作者

本项目是 [tiann/iDroid](https://github.com/tiann/iDroid) 的**第三方定制版本**，底层内核、驱动、GPU 以及绝大部分功能桥接均来自官方项目。**向 iDroid 原作者与所有贡献者致以诚挚感谢**：

- **核心开发者 / 仓库所有者**：[tiann](https://github.com/tiann)（提交签名 `weishu <twsxtd@gmail.com>`）。
- **版权归属**：`Copyright (C) 2026 the iDroid authors`，即 git 历史中的每一位提交作者。
- **贡献者**（包括但不限于）：Barsik0913、Catalin Stochita、khang、iamr0s、ramin、kam、Niek van der Maas 等；蓝牙桥接（PR [#2395](https://github.com/tiann/iDroid/pull/2395)）由 **iamr0s** 贡献。
- **上游开源致谢**：Google（Android robot 图标与启动图，CC BY 3.0）；reims-vgpu、metal2vulkan 作者（GPU / Vulkan 转译）；blacktop（`tools/fwprep/aea`，MIT）。

> iDroid 是由 tiann / weishu 主导的独立开源项目，与 Apple、Google 无隶属或背书关系。本项目仅做定制增强，使用 "iDroid" 名称不代表官方授权；商标与项目图片权利按官方声明保留，修改版使用自己的名称和图标。

---

## 许可

本项目为对 [tiann/iDroid](https://github.com/tiann/iDroid) 的定制修改，遵循 **GPL-3.0-or-later**。底层 iDroid 内核与库的版权归原作者所有。更新模块参考了开源项目 [hetianming/gunyah-AndunxVM](https://github.com/hetianming/gunyah-AndunxVM)（GPL-3.0），已由 Kotlin 翻译为 Java 并改为本项目的自更新实现。详见 [LICENSE](LICENSE)。
