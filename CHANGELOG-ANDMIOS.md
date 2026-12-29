# AndmiOS 更新日记

AndmiOS 在 **tiann/iDroid** 官方源码基础上叠加 iOS 风格首页、内置鸿蒙空间与导航隔离等定制。本文件按版本倒序记录定制分支的功能与修复。

## 版本基线

| 项目 | 说明 |
|---|---|
| 官方基线 | [tiann/iDroid](https://github.com/tiann/iDroid) `v0.12.0` 系列主线（版本串 `0.12.0-193-gb0020f93`，上游 commit `6071077`）。官方负责在 arm64 上原生运行未修改的 iOS（无 CPU 模拟、无虚拟机管理程序，由 `ikernel` 替代 XNU 内核，固件从 Apple 服务器按需下载）。 |
| iOS 部分 | 完整沿用官方 iDroid 引擎与 iOS 运行能力；定制仅叠加 iOS 风格首页、手势指南、独立音量、应用商店/文件管理/下载管理等外围体验，不改官方 iOS 内核与启动链。 |
| 鸿蒙空间 | 内置官方 OpenHarmony 7.0 / MMSpace 1.7.1 运行时引擎（`classes2.dex`、12 个 `.so`、`guest_apps`、`rootfs.manifest.json` 与完整官方资源表），不合并官方独立 `MainActivity`、不引导安装官方 APK；仅从云端高速下载 `rootfs.tar.xz`（支持本地镜像），默认 1080P（1080×1920 / 480dpi / 90fps），首次安装显示动态进度、阶段、速度、剩余时间与安装位置。 |
| 导航隔离 | 内置 Xposed/LSPosed 模块 `NoNavBar`，进入 iOS / 鸿蒙前台时隐藏宿主机状态栏与导航条，返回首页自动恢复，锁屏保留时钟。 |

---

## v1748 · 鸿蒙空间替换为 Droidmony（华为原版 HarmonyOS 7）+ Hook 适配（2026-12-29）

按用户要求将「鸿蒙空间」整体从 `corespaceteam/MMSpace`（OpenHarmony 7.0）替换为 [NarYuki/Droidmony](https://github.com/NarYuki/Droidmony) v0.2.0（华为原版 HarmonyOS 7，免 Root、免虚拟机），并继续适配导航隔离 hook。

### 变更
- **内置 Droidmony v0.2.0 完整 APK**（`assets/droidmony.apk`，21MB）：首页「鸿蒙空间」改为把内置引擎安装到手机（Root 静默安装 / 无 Root 系统安装器）并拉起 Droidmony；首次在 Droidmony 中从 HUAWEI 服务器下载 7GB 手机版或 12GB 桌面版 HarmonyOS 7 固件，也可使用本地官方更新包。
- **移除 MMSpace 引擎**：删除 `classes2.dex`、10 个 `libmmspace_*.so`、`assets/guest_apps`、`assets/rootfs.manifest.json`、`assets/mmspace_gpu_notices.txt` 及 Manifest 中全部 `com.mmspace.app` 组件与权限；原 545MB `rootfs.tar.xz` 下载/导入链一并移除。
- **Hook 升级至 NoNavBar v6.6**：前台白名单在原有 `.MainActivity` / `.HarmonyActivity` / `.DisplayActivity` 基础上扩展 `moe.n4tsu.ash` 的 `.Main`（HarmonyOS 画面）与 `.Menu`（三指菜单）；进入系统画面自动隐藏宿主机状态栏与导航条，回到 Droidmony 设置页或 AndmiOS 首页自动恢复，锁屏时钟保护沿用 v6.5。
- **环境准备与 Root 一键保留并适配**：Root 一键配置新增 `moe.n4tsu.ash` 后台白名单；`ApkInstallProvider` / `PublicApkFile` 支持发布内置 Droidmony APK；首页「手势指南」与「亮点功能」文案同步更新。

> Droidmony 仍在开发中（v0.2.0），主要支持 Snapdragon 机型，部分 Mali / Immortalis GPU 为试验支持。

---

## v1747 · 状态栏隐藏与锁屏时钟兼顾（NoNavBar v6.5）（2026-12-29）

将内置导航隔离模块 `NoNavBar` 升级至经真机验证的 v6.5，修复 v6.2～v6.4 反复出现的「状态栏不隐藏 / 锁屏时钟消失」问题。

### 修复
- **修正 `isClockTree()` 全部条件跳转写反（v6.5）**：v6.2～v6.4 的 `if-nez` / `if-eqz` 方向错误，使锁屏时钟保护分支几乎恒不命中，进而导致 `subtreeHasClock()` 祖先守护也失效。改为「命中即返回」的无歧义写法：先排除 `statusbar` / `navigation` / `shade`，再精确匹配 `keyguardclock` / `keyguardstatusview` / `keyguardsliceview` / `lockscreenclock`。
- **保留 v6.4 的祖先链守护**：含时钟后代的祖先不压 alpha（保住整条祖先链可见性），纯状态栏分支照常压 0 隐藏，时钟节点整棵跳过。隐藏状态栏与保留锁屏大时钟同时成立。

> 本版仅替换 `assets/nonavbar_hook.apk` 并升至 `versionCode=1747`，其余代码与已验证的 v1746 逐字节一致。

---

## v1746 · 锁屏时钟恢复 + 无 Root 安装器与浅色模式修复（2026-12-26）

本版以 v1743 正式版为基础，合入 v1744～v1746 的真机修复，并将内置导航隔离模块升级到经真机验证的 v6.2；作为当前正式更新版发布。

### 修复
- **修复导航隔离模块隐藏宿主机状态栏后锁屏大时钟不恢复（v6.2）**：根因为 `isClockTree()` 的空判断写反（`if-nez` 直接跳到返回 `false`），导致锁屏时钟保护从未生效，状态栏窗口整棵视图树的 alpha 被压 0 后时钟一起被隐藏。修正为仅空返回、非空才检测，并把类名转小写匹配 `keyguard` / `lockscreen`，从源头整棵跳过锁屏时钟树，不依赖事后恢复；锁屏大时钟正常显示。
- **修复无 Root 设备无法调用系统安装器安装更新包（v1744）**：`finishDownload()` 原在下载线程直接调用 `installApk()`，触发 `CalledFromWrongThreadException`；改为后台检测 Root 后回到主线程执行安装。
- **修复浅色模式仍使用深色背景（v1745）**：`HarmonyActivity` / `UpdateActivity` 的窗口背景、卡片、按钮与文本改为跟随 `ThemePrefs.isDark(this)` 自适应，浅色模式使用 `#F2F2F7` + 白卡片 + 深字。

> 说明：v1744、v1745 为上述修复的真机验证中间版本，能力已全部并入本版，请以 v1746 为准。

---

## v1743 · 鸿蒙空间启动前环境准备 + Root 一键配置（2026-12-26）

本版在 v1740 正式版基础上，补齐 MMSpace 官方要求的宿主机前置环境检测与一键设置，解决「宿主机没开开发者选项/子进程限制/权限就进入鸿蒙导致秒回首页」的问题；测试通过，作为当前正式更新版发布。

### 新增功能
- **启动前环境准备面板**：进入鸿蒙的每条入口（高速下载、本地导入、进入鸿蒙、失败重试）都会先检测宿主机环境，逐项给出状态与一键跳转按钮：
  - 开发者选项 +「停止限制子进程」（Android 12+ phantom 子进程限制，附 ADB 命令复制与「我已用 ADB 解除」确认）
  - 允许后台运行（电池不受限制 / 白名单）
  - 应用权限（通知、附近设备、相机、麦克风、定位）一次性授予，显示已授予数量；未授予相机/麦克风/定位不阻塞启动
  - 全部就绪时零弹窗，保持原来直达体验
- **Root 一键自动配置（可选）**：自动检测设备是否已 Root（Magisk/KernelSU）；检测到后提供「一键完成全部设置」，后台通过 `su` 静默执行开发者选项、解除子进程限制、加入电池白名单、`pm grant` 全部权限，一次设置以后免手动。无 Root 设备完全保留手动引导，App 本身依旧免 Root 可运行。

### 修复
- **修复权限弹窗与启动时序重叠导致的「3 秒进启动界面又秒回首页」**：不再在 `onCreate` 自动弹系统权限框并同时拉起 `DisplayActivity`；改为在环境准备面板内由用户主动点「授予权限」，弹窗关闭并点「重新检测并继续」后才启动，避开部分 ROM（如 OPPO/Android 17）在权限弹窗期间导航模式 overlay 热切换冲掉刚拉起的鸿蒙显示界面。
- **修复固件已安装时跳过全部环境提示直接启动的问题**：`onCreate` 中固件就绪分支也纳入环境检测。

> 说明：v1741、v1742 为环境准备流程的真机定位与时序修复中间版本，能力已全部并入本版，请以 v1743 为准。

---

## v1740 · 鸿蒙空间导航隔离正式集成版（2026-12-25）

本版为正式交付版：导航隔离模块 v6.1 经真机验证通过（进鸿蒙图1连接页即开始隐藏、鸿蒙系统界面保持隐藏、返回首页恢复、首页不锁），正式内置进主包。

### 新增功能
- **鸿蒙空间纳入导航隔离白名单**：导航隔离模块从「仅 iOS 桌面 `MainActivity`」扩展为同时识别鸿蒙启动连接页 `HarmonyActivity`（「正在连接 OpenHarmony 空间」）与鸿蒙系统显示界面 `DisplayActivity`。进入鸿蒙那一刻起即自动隐藏宿主机状态栏与底部导航条/手势，与 iOS 行为完全一致。
- **首页手势指南更新（中/英文）**：写明返回方式——iOS 长按右上角电池图标 1.5 秒返回首页；**鸿蒙空间点桌面 MMSpace 控制中心的「返回桌面」即可返回 AndmiOS 首页**；顶部下滑可唤出被隐藏的宿主机状态栏。「亮点功能 / 更新说明」文案同步。
- **内置导航隔离模块升级至 v6.1**（`versionCode=61 / versionName=6.1`），首页「安装导航隔离模块」可一键静默安装覆盖；安装后需在 LSPosed 启用并重启 SystemUI（或重启手机）生效。

### 修复
- **彻底修复首页误锁、回不了宿主机桌面**：早期 v3.1 把判定放宽为「包名命中即隐藏」，导致首页 `HomeActivity` 与设置页也被判为 iOS 桌面并隐藏宿主机导航；本版回到用户确认正常的 v3.0 隐藏/恢复机制（`applyNavProfile` 等一字未改），仅扩展白名单三个 Activity，首页 `HomeActivity` 不在白名单，不触发任何隐藏，可正常回安卓桌面。
- **修复反复改版导致的隐藏逻辑退化与资源串位**：以界面完好的 v1730 为底，仅精确替换 `resources.arsc` 中两条手势指南字符串与内置 hook，资源条目（803 条）、资源 ID 表、classes.dex / classes2.dex 与 v1730 逐字节一致，杜绝文字/按钮串位。
- **模块版本号高于系统已装版本**：v6.1 的 `versionCode=61` 高于历史各版（v3.1 为 31），保证覆盖安装为正常升级而非降级，LSPosed 能正确加载新 dex。

> 说明：v1731–v1739 为定位导航隔离模块问题期间的中间试错版本，未作为正式发布；相关经验已沉淀进最终 v6.1 模块，请勿使用旧包。

---

## 累积功能（v1713 – v1728）

- **首页 iOS 风格化**：保留 `ic_apple_logo` 不动，仅保留鸿蒙 LOGO + 四字名入口；透明背景蓝色 12 瓣鸿蒙样式 LOGO，去除边框；不出现官方独立任务栏卡片或管理页。
- **完整内置 OpenHarmony 7.0 引擎**：合并官方 `classes2.dex`、12 个 `.so`、`guest_apps`、`rootfs.manifest.json` 与完整官方资源表，重生成 `dev.idroid.panel.R.java`（1797 个资源 ID 全命中）。
- **仅下载 rootfs.tar.xz**：云端固件预发布 + `RootfsAsset` 桥接，支持本地镜像安装；默认 1080P；动态进度、阶段、速度、剩余时间与路径提示。
- **通知栏品牌化**：常驻通知渠道/标题/正文改为 AndmiOS 鸿蒙空间，蓝色 12 瓣鸿蒙 LOGO 图标，点击回 AndmiOS 首页；guest 退出统一回首页而非官方管理页。
- **隐藏宿主机状态栏**：宿主侧 `FLAG_FULLSCREEN` + `SYSTEM_UI_FLAG` + `WindowInsetsController` 全屏隐藏。
- **启动稳定性修复**：provider 双 authority、合法默认实例配置、前台服务超时改 `startService`、全局 Context 空指针保护、`DisplayActivity` 使用 AppCompat 主题、启动失败自动停止并重启一次；去掉进入鸿蒙时的「正在进入鸿蒙系统」Toast。
