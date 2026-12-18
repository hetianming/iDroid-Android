# iDroid 定制版（iDroid-Android）

> ## ⚠️ 升级铁律（每次跟随官方更新前必读）
> **基于官方最新版本的完整源码，加入我们全部独有定制；官方功能一点不能砍；我们重复的实现若官方已修复就撤掉用官方的。目标是「官方完整功能 + 我们全部定制」的去重叠加。**
> 详见 [CUSTOMIZATION_RULES.md](CUSTOMIZATION_RULES.md)。历史教训：custom14 曾只换 so 未融合官方 Java 新功能，已列为反面案例，绝不再犯。
> 2026-12-18 起：官方大更新（内测/正式）都跟进，但只在用户明确说更新时才动，不逐个内测版更新。

基于 [tiann/iDroid](https://github.com/tiann/iDroid) 的**第三方定制构建**，跟随官方版本更新（当前基线：**官方内测版 `0.10-140-gd3be70f`**，versionCode 1101）。版本号跟随官方版本，末尾加 `-customN` 标识我们的定制。此前基于未合并 PR #2395 的蓝牙桥接因实际不可用，已在 custom9 撤回并回归官方实现。

## 本次更新（内测版 / 0.10-140-gd3be70f-custom1 · 跟进官方 v0.10 之后 140 个提交）

> **跟随官方最新内测版 `cd74fd1`+`d3be70f` 完整源码**（v0.10 之后 140 提交），按升级铁律去重叠加。签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 1102。

**官方本次更新（全部保留）**，其中直接改善 B站/QQ音乐等视频类 App 的关键修复：
- **视频解码**：#3135 Android 硬件解码接入 VideoToolbox、#3037 H264 NAL 修复、#3058 semi-planar YUV 兜底、#2862 AVC 高度宏块边界重试、#3042 NV12 overlap 校验；新增 `VideoFrames` NEON 缩放 native 路径（`app/jni/video.c`，编入 libidroidpanel.so）。
- **GPU 渲染**：#2198 BGRA10_XR blend、#3075 十位数照片平面、#2834 OpenGL ES 视频表面、#1357 Adreno PencilKit 笔迹、Mali-G78 补丁、swizzled 渲染目标等大量修复。
- **内核/网络/sandbox**：PTY 名称解析、CoreMedia 缓存 fcntl、app 数据容器隔离、AppleKeyStore 加密等。
- **IPA 安装**：#3227 TrollDecrypt 归档安装。
- **macOS**：Aerial HEVC 播放、Files 下载/Dock、磁盘镜像挂载（.dmg/sparse，d3be70f）。
- **翻译**：新增西班牙语（values-es）全套，繁中/日/韩/俄/印尼补全。
- **ADP/display**：display_link.h 帧流检测重构（kDisplayFlowFrames/display_frames_flowing）。

**我们的定制（全部保留）**：iOS 风格首页/IPA 商店/边缘手势/息屏保活/满屏/自定义分辨率/音量独立/7 语言文案/自更新/**NoNavBar v17**（顶部下拉拦截 + 隐藏安卓状态栏）。
- 适配官方 API 变更：官方移除 `Kernel.isRunning(Context)`，在 Kernel 里补等价兼容方法供首页判断客体运行状态。
- 构建脚本跟进：`libidroidpanel.so` 改为 `display.c + video.c` 一起编译，保住 3 个 VideoFrames JNI 符号（否则视频修复会崩）。

**核验**：12 个官方 so 逐字节一致、assets（除 NoNavBar.apk）逐字节一致、libidroidpanel.so 15 个 JNI 符号与官方完全一致、签名指纹不变。

## 本次更新（正式版 / 0.10-custom37 · 旋转按钮跟随传感器按需弹出 + 去掉系统文件选择入口）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 983。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **旋转按钮跟随传感器、默认隐藏**：进入 iOS 后画面默认锁定竖屏、不随传感器自动转；屏幕左下角的圆形转向按钮改为**按需弹出**——只有把手机物理横过来（而画面还竖）时才出现提示图标，点一下翻到横屏后自动隐藏；手机竖回来又弹出提示转回竖屏。与系统浏览器交互一致，不再常驻遮挡画面（含启动画面）。仅手机生效，watch/Mac/平板及官方方向锁逻辑不变。
- **去掉「从系统文件中选择」入口**：无 root 读文件已由 custom35 解决，文件管理器顶部那个系统文件选择器降级卡片不再需要，已移除。ROOT/无 ROOT 本地固件安装、隐藏文件过滤、aria2、黑边裁剪、双开等全部保留。

## 上一次更新（正式版 / 0.10-custom36 · 画面不再默认跟传感器转，加悬浮旋转按钮）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 982。

- **手动旋转屏幕**：进入 iOS 后画面默认固定竖屏，不再随手机自动横竖转；屏幕左下角新增一个圆形转向按钮（与系统浏览器同款），点一下才翻转到横屏、再点回竖屏，横屏下仍可跟随物理左右转。方向会记住，画中画中自动隐藏。仅手机模式生效，watch/Mac/平板及官方方向锁逻辑不变。

## 上一次更新（正式版 / 0.10-custom35 · 无 ROOT 也能用内建文件管理器选固件）

> versionCode 981。

- 参考 `hetianming/Linux-Dsu`，无 ROOT 且未授予「所有文件访问」时，内建文件管理器显示引导卡片跳系统设置页授权，返回后自动刷新；授权后用 Java `File` API 列出 IPSW/IPA 并安装。ROOT 设备的本地固件安装（custom34 已解决）一行未动。

## 更早（正式版 / 0.10-custom34 · 真正修复 ROOT 设备本地 IPSW 安装，保留内建文件管理器）

> versionCode 980。

- 修复 ROOT 设备本地 IPSW 装不上：manifest 从未声明存储权限导致 root 的 `appops/pm grant` 无效、「open failed: EACCES」；补齐 `READ/MANAGE_EXTERNAL_STORAGE` 声明后 root 静默授予生效，直接打开绝对路径固件成功。内建文件管理器入口、隐藏文件过滤、系统文件选择、aria2、黑边裁剪、双开等全部保留。

## 更早（正式版 / 0.10-custom33〔未交付，已由 custom34 取代〕· 曾尝试改回系统文件选择器）

> 用户不接受放弃内建文件管理器，故撤销，见 custom34。

## 上一次更新（正式版 / 0.10-custom32 · 隐藏隐藏文件 + 尝试修复本地 IPSW 安装 EACCES〔未成功，根因见 custom34〕）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 978。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **隐藏文件不再显示**：文件管理器过滤掉以 `.` 开头的隐藏文件/文件夹（如 `.7934039a` / `.csj`），列表更干净，专注挑选固件/IPA。
- **本地 IPSW EACCES 修复（无效，已在 custom33 重做）**：当时改用直接文件打开，真机验证仍失败。

## 上一次更新（正式版 / 0.10-custom31 · 文件管理器新增「从系统文件中选择」）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 977。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **解决无 root 识别不了 IPSW/IPA**：无 root 时 scoped storage 读不到其它应用下载的文件，内建管理器只列文件夹。文件选择器底部新增「**从系统文件中选择**」，用系统文件选择器（content Uri，无需 root、任意来源）挑固件/IPA。IPSW 直接走已有的 Uri 安装路径（10GB 文件不复制）；IPA 新增 Uri 安装重载。两版共存、签名不变。

## 上一次更新（正式版 / 0.10-custom30 · 文件管理器无 root 提示 + 兜底读取）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 976。

- **文件管理器 root 提示**：打开本地 IPSW/IPA 时若没拿到 root，卡片会明确提示「需要 ROOT 权限才能访问文件」并给出授权指引 + 「重新检测」按钮，不再误导为「空目录」；同时用普通 Java 文件读取做兜底，系统已给存储权限时无需 root 也能挑文件。

## 上一次更新（正式版 / 0.10-custom29 · 两个下载按钮同行左右分布）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 975。

- **下载界面按钮排版**：「下载」与「高速下载(aria2)」两个按钮改为同一行、左右各占一半，功能不变。

## 上一次更新（正式版 / 0.10-custom28 · 修复与官方版安装冲突，双开共存）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 974。

- **修复与官方版共存**：官方版和定制版曾因 provider authority 同名（`dev.idroid.panel.logs` 等）报 `INSTALL_FAILED_CONFLICTING_PROVIDER` 无法共存。已把全部 5 个 provider authority 统一改为 `dev.idroid.panel.custom1.*`，两版可同时安装。

## 上一次更新（正式版 / 0.10-custom27 · 移除桌面图标长按的「设置」快捷方式入口）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 973。

- **去掉图标设置入口**：桌面图标长按弹出的「设置」快捷方式本就进不了设置界面，首页已有设置入口即可，故移除 launcher 上的 `android.app.shortcuts` 挂载，长按图标只剩系统默认菜单。（custom26 曾误「修复指向」，本次纠正为直接移除。）

## 上一次更新（正式版 / 0.10-custom26 · aria2 高速下载固件，可选、默认关闭）

> 签名指纹不变（`1996…bc47`），可覆盖安装。versionCode 972。

- **aria2 高速下载（新增，可选）**：内置官方 aria2 1.37 aarch64 静态可执行文件（`lib/arm64-v8a/libaria2c.so`，SHA256 `cb2bd8be…`），多线程满速下载**完整 IPSW**，下载完走官方现成的 `-local-ipsw` 安装流程。**默认关闭**：官方按需分段下载器仍是默认，行为零改动。
  - **固件下载界面**新增独立「高速下载（aria2）」按钮，点一下即可调用，无需改设置；设置里另有「aria2 高速下载」总开关（默认关，决定主下载按钮是否用 aria2）。
  - 支持断点续传、真实进度/速度显示；失败或二进制不可用会自动回退到官方下载器，暂停/取消/超时正确清理。
  - 代价：完整 IPSW 比按需下载多耗流量与存储（界面已注明），故由用户自选。
  - 升级铁律核验：除新增 `libaria2c.so` 与 custom25 重编的 `libidroidpanel.so` 外，其余 13 个官方 so 与全部 assets 逐字节一致，12 个 JNI 符号完全一致，未新增 so 依赖。

## 上一次更新（正式版 / 0.10-custom25 · 修复裁剪未生效：GPU 读回检测）

> versionCode 971。custom24 的裁剪代码虽已编入 so，但运行时检测全被"安全降级"挡掉：客体 swapchain buffer 是 GPU-only、无 CPU_READ 权限，`AHardwareBuffer_lock` 必失败。custom25 改用 EGLImage + `glReadPixels` GPU 读回检测黑边（dlopen EGL/GLES，不新增依赖），放宽采样条件并补诊断日志。符号/依赖仍与官方一致。

## 上一次更新（正式版 / 0.10-custom24 · native 显示层裁剪第三方 App 黑边）

> versionCode 970。安装官方同款 NDK 29 重编 `libidroidpanel.so`（官方 display.c + 仅叠加黑边裁剪），其余 so/assets 与基底逐字节一致、官方功能一点不砍。**完全不碰启动参数**，在 native 显示层裁剪 `setGeometry` 的 source 矩形上下黑边、dest 铺满，保留分辨率不变形。安全降级：buffer 不可读/格式不支持/黑边异常时一律不裁剪。真机反馈裁剪未生效（检测未通过），已在 custom25 修复。

## 上一次更新（正式版 / 0.10-custom23 · 回退撤销启动失败改动）

> versionCode 969。custom22 的 19.5:9 高度规范化再次导致 iOS 无法启动，已回退到 custom21。

## 上一次更新（正式版 / 0.10-custom21 · 修复返回首页约 2 秒延迟）

> 官方 so/assets 与基底逐字节一致、功能一点不砍，签名指纹不变（`1996…bc47`），可直接覆盖先前版本安装。versionCode 967。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **返回首页约 2 秒延迟（真正根因）**：`HomeTrace.write()` 每次打点都起一个 su 进程写 /sdcard，首页 onResume 有 5 个打点 = 5 次 su ≈ 2 秒。改为只写应用私有目录（毫秒级），诊断保留、不再起进程。custom20 的无动画 finish 不命中此因，一并保留。

## 上一次更新（正式版 / 0.10-custom20 · 修复返回首页延迟）

> 官方 so/assets 与基底逐字节一致、功能一点不砍，签名指纹不变（`1996…bc47`），可直接覆盖先前版本安装。versionCode 966。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **返回首页延迟**：文件管理/商店/下载/设置页返回时统一覆盖 `finish()` 加 `overridePendingTransition(0,0)`，去掉 ColorOS 关闭窗口动画，返回首页秒切。

## 上一次更新（正式版 / 0.10-custom19 · 消除文件管理列表空白等待）

> 基于 custom18 的体验优化，官方 so/assets 与基底逐字节一致（md5 已核对）、功能一点不砍，签名指纹不变（`1996…bc47`），可直接覆盖先前版本安装。versionCode 965。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **文件管理约 2 秒才出列表**：列目录脚本由"每个文件各跑一次 stat"（几十次进程创建）改为**一次 stat 批量**取全部条目，几十毫秒级出列表；用 `%A` 权限串判断目录避免 toybox 转义差异导致白屏，保留逐个 stat 兜底。

## 上一次更新（正式版 / 0.10-custom18 · 修复进入文件管理 / 商店延迟卡顿）

> 基于 custom17 的体验修复，官方 so/assets 与基底逐字节一致（md5 已核对）、功能一点不砍，签名指纹不变（`1996…bc47`），可直接覆盖先前版本安装。versionCode 964。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **进入页面延迟卡顿**：给文件管理/商店/下载页显式关闭预测式返回（规避 ColorOS `OplusPredictiveBackController` hook），首页进入这几个页面补 `overridePendingTransition(0,0)` 去转场动画；文件管理列目录从主线程移到后台线程（su + 逐文件 stat 不再阻塞 UI），并防竞态。

## 上一次更新（正式版 / 0.10-custom17 · 修复文件管理闪退）

> 基于 custom15 的定向修复，官方 so/assets 与基底逐字节一致（md5 已核对）、功能一点不砍，签名指纹不变（`1996…bc47`），可直接覆盖 custom15/custom16 安装。versionCode 963。详情见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md) 顶部。

- **内置文件管理闪退**：日志确认是打开文件时被 `signal 9` 强杀——`appops set MANAGE_EXTERNAL_STORAGE` 触发 Android 12+ 立即杀进程（首页秒退的同一根因，文件管理入口漏改）。改为**全程 root shell 列目录/读大小**，彻底不碰该权限，不再闪退。真机已验证可正常进入。
- **第三方 IPA 上下黑边**：custom16 曾尝试把客体逻辑屏改成标准 19.5:9 消黑边，但真机导致 **iOS 无法启动**（客体内核拒绝 `--phone-display` 与 `--mode` 比例不一致），已**彻底回退**、恢复 custom15 行为以确保正常启动。黑边暂未解决，后续另寻稳妥方案。

## 上一次更新（正式版 / 0.10-custom15 · 完整融合）

> 遵从 [升级铁律](CUSTOMIZATION_RULES.md) 重做的**完整融合版**：以官方 v0.10 **完整源码**为基线，纳入官方全部新功能，再叠加我们全部独有定制，去重叠加。versionCode 961 与官方同号，签名指纹不变（`1996…bc47`），可直接覆盖 custom14 安装。官方 0.10 完整变更 + 本次融合明细见 [CHANGELOG-0.10.md](CHANGELOG-0.10.md)。

- **官方 v0.10 完整功能，一点不砍**（custom15 补齐 custom14 缺失的部分）：
  - 设置页 HyperOS 风格分类重构（主页搜索、Device/Display/Controls/Apps/Hardware/Language/Support/About 分类页、页面动画）、主题选择器、灵动岛/刘海设置、Sileo/Procursus 越狱引导与 Tweak 注入、安全模式、权限桥接选择器（Shizuku/Root）、CPU 渲染选项、360pt 档位、桌面视频编解码/码率、ADPF/帧流/批量释放等 native 帧管理优化；官方对 Ui/Dialogs/Locales 等的实现与全部本地化翻译。
  - 底层 `so/assets` 与官方 0.10 逐字节一致（内核/GPU/固件/驱动/网络/性能全量升级）。
- **我们独有定制，全部保留**：iOS 风格首页（launcher）、IPA 商店 + 后台下载 + 下载管理、边缘手势/双击返回/顶部下滑分流、通知中心/控制中心合成手势、满屏拉伸、自定义分辨率与界面大小、定制图标、多语言、自更新、音量独立、视频软解黑屏修复。
- **去重**：Gpu/Kernel/display.c/GuestFiles/BootStats/AudioLink/PanelLink 等我们此前"简化回退"掉的官方功能恢复官方实现；我们的独有定制叠加其上。
- **新增修复**：第三方 IPA 上下黑边——绘制前检测并裁掉纯黑边后铺满，保留 720x1584 等自定义分辨率、尽量不变形（BlackBarCropper，带阈值/上限/节流防误裁）。
- 版本号：961 / `0.10-custom15`。

## 上一次更新（正式版 / 0.10-custom14 · 只换基底）

> 注：此版只换 so/assets 基底、未融合官方 Java 层新功能，不符合升级铁律，已被 custom15 取代。

- 跟随官方 v0.10 正式版换基底：so/assets 全量升级，定制保留，versionCode 961。

## 上一次更新（Pre-release 测试版 / 0.9-86-bt-custom12）

> custom12 为 IPA 软件商店与下载管理的测试版；其 GitHub Latest 稳定版曾停留在 custom11。签名指纹一致（`1996…bc47`），可直接覆盖安装。

- **首页新增「IPA 软件商店」+ 后台下载 + 下载管理**（custom12）：
  - **首页第二卡片入口**：苹果风格首页新增「IPA 软件商店」入口，进入后是应用商店界面——多源合并、分类标签、卡片式应用列表、底部导航、软件源管理。
  - **多源合并 + 去重聚合**：内置 6 个软件源（CyPwn / Omni / wuxu / AIO / owo / nabzclan），支持添加自定义源；同一应用按包名聚合成一条、自动取最高版本，不再几十个版本刷屏。
  - **国内常用应用置顶**：微信 / 抖音 / B站国际版 / 闲鱼 / 高德 / 百度地图等国内常用 App 在列表中置顶，分类修正（微信→社交、抖音/B站→影音、地图/闲鱼→工具）；QQ / 支付宝 / 淘宝这类加固 App 暂无公开签名源。
  - **软件源加速 + 本地缓存**：源 JSON 与图标均走多镜像加速（gh-proxy / ghfast，失败回退直连）；合并结果做磁盘缓存，二次进入秒显、后台静默刷新，不再长时间转圈等待；图标加磁盘缓存 + 字母占位图，并修复列表复用导致的图标错位。
  - **后台下载**：点安装后下载转入前台服务，可立即离开商店界面，通知栏实时显示进度/速度并支持取消，下载完成自动安装到 iOS；支持多任务并发。GitHub 链接自动套加速镜像，实测可达数十 MB/s。
  - **下载可靠性修复**：分段下载严格校验每段返回 206 且区间匹配，否则整体回退单线程；下载先落临时文件并用 ZIP 文件头校验为有效 IPA 后才交给安装器，修复此前「下载完成却安装失败」的问题。
  - **右上角下载管理入口 + 全屏管理页**：顶栏单个胶囊按钮实时显示进行中数量与总速度；点击进入 iOS 分组风格的全屏下载管理页（统计卡 / 进行中 / 已完成分组 / 进度 / 速度 / 取消 / 重试 / 空状态），进度与速度用广播 + 轮询双保险持续刷新。
  - **输入法边缘误触修复**：顶部/侧边手势的边缘锁定区由 28dp 收窄为 14dp，解决打字时两侧误触拉出手势的问题，不影响正常手势起手。
  - 全部新增文案覆盖 中 / 英 / 繁 / 日 / 韩 / 印尼 / 土 7 种语言。

## 更早已发布（release / 0.9-86-bt-custom11）

- **顶部边缘下滑分流 + 控制中心直达收藏页 + 手势引导重设计**（custom11）：
  - **顶部左右边缘下滑分流**：此前顶部左、右边缘下滑都只弹「通知中心」。现在**顶部左边缘下滑 → 通知中心**、**顶部右边缘下滑 → 控制中心**；合成手势起点位于状态栏下方，安卓通知栏不会被带出。
  - **右下滑直达收藏页**：反复对比后采用「右半屏 x≈0.85 起手、不贴边」方案，iOS 直接展开控制中心收藏页（音量条 / 亮度条 / 手电筒 / 计算器 / 相机），不再先弹连接页（飞行/WiFi/蓝牙/隔空投送）再手动点红心切换，一步到位。
  - **手势引导弹窗重设计**：从纯文字堆砌改为 iOS 分组说明面板——「屏幕上方 / 屏幕下方 / 其他」三组，每条配功能语义色圆角图标（通知=蓝、控制=橙、底部下滑=绿、回主屏=青、双击=紫、长按=灰）+ 加粗标题 + 灰色说明 + 右侧箭头，底部「知道了」按钮；已适配夜间模式（深色对应色）。
  - **顶部手势误触提示**：新增醒目黄色提示条——「顶部手势请从状态栏下方一点起手下滑，不要贴着屏幕最顶端——贴边会拉下安卓通知栏」，标题改为「左上角 / 右上角下滑」，解决用户误以为要从状态栏起手、结果拉下安卓栏等于没修复的问题。以上文案覆盖 **中/英/繁/日/韩/印尼/土 7 种语言**。
- **iOS 音量独立 + 设置开关**（custom10）：官方把 iOS 音量与宿主机媒体音量双向绑定——iOS 调音量时 `applyGuestVolume()` 会调用 `setStreamVolume(STREAM_MUSIC)` 改写宿主机全局媒体音量条，所以 iOS 音量总是跟着宿主机走。现改为：iOS 音量走 App 内部的**软件增益**（在 PCM 写入 AudioTrack 前乘增益系数），彻底不再调用 Android 音量 API，宿主机任何音量条都不会被 iDroid 改动，可像抖音一样对 iDroid 单独设音量；同时切断「手机→iOS」回写（`volumePoll`/`decideReturn`），两边互不干扰。设置页**语言选项上方**新增「应用音量单独调节」开关：开=音量独立（默认），关=恢复官方双向同步，状态持久化且即时生效。macOS 设备保持官方原生行为不变。
- **跟随官方内测版 beta（0.9-86-gb8ea481，20 个提交）同步更新**（custom9）：源码层吸收官方改动——WifiLink 附近网络扫描桥接（IDWS/IDWC）、FirmwareRange/Download 拒绝歧义 Content-Range、Installer 短读合并优化、Gpu 新增两个 CA_DISABLE 环境、Kernel 的 macOS 视频解码、土耳其语完整翻译、Manifest 新增 `CHANGE_WIFI_STATE`。so/assets 基底由旧的 0.9-69 整体升级为官方 0.9-86（GPU/固件/驱动/内核新特性全跟上官方）。**按维护约定撤回蓝牙定制**：官方新版 ikernel 不支持 `--bt-socket`，且此前蓝牙桥接实际无法正常工作，故彻底移除 HostBluetooth 及 Kernel/MainActivity 中的蓝牙调用，`libikernel.so`/`libfwprep.so`/`assets/daemons/idroid-bt` 全部回归官方实现。其余定制（iOS 风格首页/文件管理器/更新器/边缘手势/满屏/夜间模式/图标/双开）全部保留。
- **修复自更新下载卡在 88%/95% 的问题**（custom8）：根因有两个——① 任一节点下载到后段断流/超时后，旧代码在异常分支不更新续传点、甚至校验失败就删文件从头重下，导致进度反复冲到 88%/95% 又归零，看起来像卡死；② 读超时 20 秒过长，节点断流后进度条能 20 秒纹丝不动。现改为：读超时 20s→9s；异常/超时一律从已落盘长度续传、绝不删文件从头；节点忽略 Range（返回 200）直接跳过不打回进度；龟速阈值 15KB/s→33KB/s、单节点总时长上限 75 秒；进度卡片新增实时速度显示（如 `· 506 KB/s`），一眼分清「在慢慢下」和「真卡死」。
- **更新安装双路径 + 提示文案重写**（custom7）：原提示写「安装需要 ROOT，否则失败」，但实际只有 root 静默安装一条路，无 root 直接报错。现补上系统安装器兜底：已授予 ROOT 时自动静默安装并直接进入新版本；未授予 ROOT（或静默安装被系统拒绝）时，自动把已校验的 APK 通过 `UpdateFileProvider` 交给 Android 系统安装器，用户按屏幕提示确认即可完成更新，通知栏也可随时点击继续。橙色提示框 rewritten 为一看就懂的安装方式说明（7 种语言同步）。
- **修复自更新无法通知老用户的问题**（custom6）：`versionValue` 原来只取 tag 前 3 段数字（`0.9-33`），导致 custom2~custom5 的比较值全部相等（900033），这些用户永远收不到更新提示。现修复为在保留前 3 段（保证老客户端仍识别本次升级）基础上，追加 `customN` 序号作为最低位（`custom(\d+)` 专门正则，不误匹配 git hash）。本次版本号前 3 段由 `0.9-33` 升为 `0.9-34`，确保已装 custom1~5 的用户都能收到升级推送；升级到本版后，后续同基线 custom 版本也能按序号正常识别。
- **修复切换「应用语言」后首页/文件管理器不刷新**（custom5）：custom4 已把定制界面文案抽成多语言资源并接上 `AppLanguage.wrap`，但首页/文件管理器是用 `FLAG_ACTIVITY_REORDER_TO_FRONT` 复用的旧实例，View 文字在 `onCreate` 时就固定了，Resources 变了也不会自动重绘，导致设置页变英文、返回首页却还是中文（而改动系统语言因触发 Activity 重建所以正常）。现给首页、文件管理器补上与官方设置页一致的 `onResume → needsRefresh → recreate` 自动重建，切语言后返回即刷新。
- **定制界面全面支持「应用语言」**（custom4）：此前设置页的「应用语言」只作用于官方界面，我们定制的首页、文件管理器、更新弹框/进度、更新服务通知里的文案全是写死的中文，切换语言不会变。现已把所有这些文案抽成多语言资源（`strings_custom.xml`，101 个 key），覆盖 **简体中文 / English / 日本語 / 한국어 / 繁體中文 / Bahasa Indonesia / Türkçe** 七种语言，并给相关 Activity/Service 接上 `AppLanguage.wrap`。在设置里切换「应用语言」后，首页、文件管理器、更新弹框、更新通知会同步切换；客体系统语言（iOS）仍独立不受影响。
- **修复与官方版无法共存（双开）**：`IosFiles` 文档提供器的 authority 之前仍是官方包名 `dev.idroid.panel.files`，而 authority 在全设备唯一，导致与官方版同时安装时报 `INSTALL_FAILED_CONFLICTING_PROVIDER`。现已改为 `dev.idroid.panel.custom1.files`（同步修改代码常量），三个 provider authority 全部使用 custom1 前缀，官方版与本定制版可同时安装。
- **蓝牙开关修复**：Android 13+ 禁止第三方 App 用标准 API 开关蓝牙适配器，导致 iOS 侧点开关只改了本地缓存、蓝牙实际没打开，且设置主页与详情页状态不一致。现改用 root 命令（`cmd`/`svc`/`service call bluetooth_manager`）真正开关适配器，并主动广播真实状态纠正显示。**注意**：此为本项目的临时兜底，稳定性依赖设备环境，官方后续支持后建议回归官方实现。

- **自更新下载国内加速修复**：原来三个阶段（检查更新、探测大小、下载 APK）都是串行且把 GitHub 官方直连放在首位，国内直连常卡死十几秒，且部分镜像节点已失效，导致「卡在准备中 / 下载很慢」。现在改为：① 加速镜像优先、官方直连垫底；② 下载前并发探测所有节点、选最快的一个；③ 每 8 秒窗口低于约 15KB/s 自动切换到下一节点并断点续传；④ 进度卡新增轮询兜底，广播丢失时也能刷新，不再停在「准备中」。镜像节点会动态失效，故全部内置多个并运行时择优。
- **新增 iOS 蓝牙桥接**（来自官方 PR [#2395](https://github.com/tiann/iDroid/pull/2395)，作者 iamr0s，尚未合并）：纯 Android SDK 方案，把 Android 的 `BluetoothAdapter` 桥接到 iOS 的 `MobileBluetooth`（设置→蓝牙、控制中心）。包含 HostBluetooth.java（host 端 socket 服务 + 权限）、`assets/daemons/idroid-bt`（guest launchd daemon，接管 `com.apple.server.bluetooth.general.xpc`）、新 `libikernel.so`（--bt-socket 映射）与新 `libfwprep.so`（固件准备时转交蓝牙服务）。支持设备列表、搜索、配对、适配器状态同步；开关机/发现/配对等公开 SDK 无法静默完成的操作如实返回 UNSUPPORTED。作者在小米 17（Android 16）真机验证可用、12 项 CI 全绿。**注意**：因 fwprep 改变，需在 App 里重新「准备」一次固件以注入 `idroid-bt`。
- **同步官方 beta 之后的 36 个提交**（到 `a43e7b6`）：土耳其语本地化、AppLanguage、固件连接选择、Mac 键盘映射、视频解码等新特性全部纳入。三方合并保留全部定制改动（边缘手势、夜间模式、满屏拉伸、文件管理器、更新弹框、桌面图标等）。
- **API 37 常量兼容**：`ACCESS_LOCAL_NETWORK` 用字面量替代常量引用，使 compileSdk 36 下也能编译，功能一致。

- **首页改为 iOS 设置列表风格**：白色圆角分组卡片 + 彩色圆角图标 + 行间分割线，蓝色主按钮带播放图标；Logo/标题直接叠在毛玻璃背景上。
- **「iOS 已就绪」改为「iOS 固件版本」**：已安装固件显示 `iOS 27.2.1` 等版本号，未安装显示「系统未安装」。
- **「从链接安装 IPA」并入列表**：去掉独立卡片按钮，作为普通列表行并加分割线。
- **整屏显示、无需滚动**：移除 ScrollView，所有内容一屏完整呈现。
- **release 构建**：去掉 `--debug-mode`，用专属 release 密钥签名，稳定版 `versionName=0.9-86-bt-custom11`（versionCode 755）；测试版 `versionName=0.9-86-bt-custom12`（versionCode 756，Pre-release）。稳定版产物见 GitHub Releases Latest 的 `iDroid-0.9-86-bt-custom11.apk`，测试版见 Pre-release 的 `iDroid-0.9-86-bt-custom12.apk`（包名 `dev.idroid.panel.custom1`）。
- **文件管理器与权限**：「打开本地 IPSW / 安装软件」改用内建文件管理器（根目录 `/sdcard`）；首次启动经 root 静默授予文件访问权限，无需手动开关。

> iDroid 是一个 ARM64 用户态兼容层（非整机 CPU 模拟），可在安卓手机上运行 iOS。本项目只做定制增强，底层内核/驱动/GPU 全部沿用官方，遵循官方 GPL-3.0 许可。

## 致谢与原作者（Credits）

本项目是 [tiann/iDroid](https://github.com/tiann/iDroid) 的**第三方定制版本**，底层内核、驱动、GPU 以及绝大部分功能桥接均来自官方项目。**向 iDroid 原作者与所有贡献者致以诚挚感谢**：

- **核心开发者 / 仓库所有者**：[tiann](https://github.com/tiann)（提交签名 `weishu <twsxtd@gmail.com>`）。
- **版权归属**：`Copyright (C) 2026 the iDroid authors`，即 git 历史中的每一位提交作者。
- **贡献者**（包括但不限于）：Barsik0913、Catalin Stochita、khang、iamr0s、ramin、kam、Niek van der Maas 等；其中蓝牙桥接（PR [#2395](https://github.com/tiann/iDroid/pull/2395)）由 **iamr0s** 贡献。
- **上游开源致谢**：Google（Android robot 图标与启动图，CC BY 3.0）；reims-vgpu、metal2vulkan 作者（GPU / Vulkan 转译，GPL-2.0-or-later 或 LGPL-3.0-or-later）；blacktop（`tools/fwprep/aea`，MIT）。

> iDroid 是由 tiann / weishu 主导的独立开源项目，与 Apple、Google 无隶属或背书关系。本项目仅做定制增强，使用 "iDroid" 名称不代表官方授权；商标与项目图片权利按官方声明保留，修改版使用自己的名称和图标。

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
# 产物：releases/iDroid-0.9-86-bt-custom11.apk（release，版本 0.9-86-bt-custom11）
```

> 用你自己的密钥签名后，签名与官方版/他人构建不同，属于正常的自签名定制包。

构建原理：以官方 APK 的 `lib/` 与 `assets/` 为基底（内核、驱动、固件、GPU 全保留），Java 源码用 `javac --release 8` 编译、`d8` 转 dex；Java 包名保持 `dev.idroid.panel`（JNI 符号匹配），安装 ID 通过 `aapt2 --rename-manifest-package` 改为 `dev.idroid.panel.custom1`，`resources.arsc` 保持 Stored 并对齐，最后用专属密钥签名。

## 维护约定（重要，跟随官方更新时必读）

**核心原则：凡是官方已经修复的问题，我们就撤销自己对应的定制补丁，改用官方的实现；不再维护与之重复的本地修复。** 目的是让定制层尽量薄、减少与官方的分叉和后续合并冲突。

每次跟随官方版本更新时，按此流程处理：

1. 同步官方源码后，逐条比对本项目的定制补丁，确认官方是否已原生修复了同一问题；
2. 若已修复，删除我们的对应改动，采用官方实现（不要两套逻辑并存）；
3. 若未修复，保留我们的定制，并在注释/更新日志中标注「官方尚未修复，暂留本地补丁」；
4. 在 Release 说明和 README「本次更新」里写清本次撤销了哪些本地补丁、改用了哪些官方修复。

**发布规则（每次发布必执行）**：发布新版 Release 后，立即删除所有旧 Release（用 `--cleanup-tag` 一并删除对应 tag），仓库永远只保留最新一个 Release。全程先发新版确认成为 Latest，再删旧的，保证始终有可用版本。以后每次发布都按此执行，不再逐次询问。

**已确认待撤清单**（等下一次跟随官方更新时执行，当前版本先不动）：

- **全屏显示**：官方已修复全屏显示。下次更新时撤销我们为此做的本地定制——首页「整屏显示、无需滚动」移除 ScrollView 的一屏布局（`HomeActivity`），以及 `PanelView` 的「满屏拉伸」（`fillScreen` 时用宿主整高的逻辑），改用官方的全屏实现。
- 其余定制（iOS 风格首页/设置、自更新加速、夜间模式、文件管理器、root/appops 授权、边缘手势、桌面图标、双开 authority 修正等）官方尚未原生提供，继续保留。

> 注意：蓝牙开关目前是我们的临时兜底（root 命令），官方桥接尚未正式支持；一旦官方修复，同样按本约定撤销本地补丁。

## 许可

本项目为对 [tiann/iDroid](https://github.com/tiann/iDroid) 的定制修改，遵循 **GPL-3.0-or-later**。底层 iDroid 内核与库的版权归原作者所有。更新模块参考了开源项目 [hetianming/gunyah-AndunxVM](https://github.com/hetianming/gunyah-AndunxVM)（GPL-3.0），已由 Kotlin 翻译为 Java 并改为本项目的自更新实现。详见 [LICENSE](LICENSE)。
