# AndmiOS 更新日记

AndmiOS 基于 [tiann/iDroid](https://github.com/tiann/iDroid) 官方完整源码叠加 iOS 风格首页、应用商店/下载管理、文件管理、独立音量、开机动画与导航隔离等定制，**不含任何 HarmonyOS / Droidmony 内容**。官方功能一点不砍，定制全部保留。

## 版本基线

| 项目 | 说明 |
|---|---|
| 官方基线 | `tiann/iDroid` **v0.15.2**（上游 commit `416b5ad`），与官方源码树逐字节一致 |
| 当前版本 | `v1779`（`versionCode=1779` / `versionName=0.15.2-home-1779`） |
| 支持系统 | iOS 27.2.1（默认）、iOS 18.6.2，以及官方 v0.15.2 的 iPadOS / macOS / watchOS / tvOS / HomeView / visionOS |
| 导航隔离 | 内嵌 NoNavBar **v6.11 纯 iOS 版**，仅作用于 `com.AndtmiOS.He` / `dev.idroid.panel` / `com.android.systemui`，已移除全部鸿蒙作用域与宿主机音量注入 |
| 软件更新 | 检测本仓库 `releases/latest`，发布 tag 命名 `andmios-c<code>` |

---

## v1779 · 正式发布：跟随官方 v0.15.2 + iOS 18.6.2 全屏适配（2027-01-02）

- **官方基线升级至 v0.15.2**：包含 iOS 18.6.2 支持、Adreno 650 修复、移除触发 Play 保护的无障碍服务、iCloud 发烫与更新权限等全部官方改动；全量源码与官方 v0.15.2 一致，无遗漏。
- **iOS 18.6.2 全屏适配**：官方原本对该固件锁死 iPhone 14 的 390×844 逻辑尺寸并隐藏「界面大小 / 沉浸式」开关，修长屏上下留黑边。AndmiOS 保留原生逻辑尺寸（保证 UIKit 与软件键盘布局正常，「123」切数字页不失效），由安卓侧在「沉浸式」开启时把画面拉伸铺满屏幕，触摸坐标按归一化映射严格对齐；设置 → 显示与图形新增沉浸式开关，即时生效、无需重启 iOS。
- **iOS 27 系列零影响**：所有 iOS 18 适配均限定在 `Device.PHONE_18` 分支内，`Device.phoneDisplay`、`PanelView`、固件与 dyld 补丁在 iOS 27 上完全走官方原逻辑。
- **完整保留 AndmiOS 定制**：iOS 风格首页（第二排 4 列图标对齐、长按右上角电池 1.5 秒回首页）、App Store / 下载管理、文件管理与 IPA 安装、软件更新、独立音量与宿主机音量隔离、默认沉浸、开机动画与音效、内嵌 NoNavBar v6.11。

## 近期沿革

| 版本 | 说明 |
|---|---|
| v1776 | 回退到官方 v0.15.2 纯 iOS 稳定基线，清除商店修复试验栈 |
| v1770–v1775 | 实验性集成上游 PR #6387 的 App Store / Apple ID 修复栈；因需用户自备 APNs `.p12`、FairPlay `credential.bin` 及真机 2FA 审批，购买下单无法通过 Apple 设备信任校验，已整体放弃并回退 |
| v1768 / v1769 | 基于官方 v0.15.2 迁移 AndmiOS 定制，内嵌 NoNavBar 升级为 v6.11 纯 iOS 版 |
| v1766 / v1767 | 基于官方 v0.14.1 移除全部 HarmonyOS 组件、权限、入口与文案，并修复首页图标对齐 |
| ≤v1747 | 历史 HarmonyOS 集成系列，已全部撤出主线；线上 Release 保留 `andmios-c1747` 作历史存档 |
