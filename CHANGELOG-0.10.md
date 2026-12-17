# 更新日记：跟随官方 v0.10 正式版（custom14 → custom15 完整融合）

## 0.10-custom37（versionCode 983）旋转按钮改为跟随传感器按需弹出；去掉文件管理器「从系统文件中选择」入口

用户反馈两点：① custom36 的旋转图标是常驻显示的（连「正在首次启动 iOS」画面左下角都有），期望像系统浏览器那样——默认隐藏，手机物理横过来时才弹出提示图标，点了才翻转；② 无 root 读文件的问题（custom35 已修复）既然解决了，文件管理器顶部那个「从系统文件中选择」的降级入口卡片可以去掉。

- **旋转按钮跟随传感器（仅手机）**：用 `OrientationEventListener` 读物理方向。默认锁竖屏、按钮隐藏；当「物理方向 ≠ 当前画面方向」时才弹出左下角转向按钮（手机横过来而画面还竖 → 提示转横屏；点击翻成横屏后方向一致 → 自动隐藏；手机竖回来而画面还横 → 再次弹出提示转竖屏）。前台 `enable`、退后台 `disable` 省电；画中画小窗隐藏、退出后按传感器状态恢复。首次弹出提示一次用途。相较 custom36 的常驻按钮，交互与系统浏览器一致，不再一直遮挡画面。
- **去掉「从系统文件中选择」卡片**：删除内建文件管理器顶部的系统文件选择器入口及其说明文字（无 root 已由 custom35 的「所有文件访问」授权引导覆盖，不再需要降级入口）。ROOT 本地安装（custom34）、无 root 授权引导（custom35）、隐藏文件过滤、aria2、黑边裁剪、双开 authority 等全部保留。
- watch / Mac / 平板继续走官方方向逻辑；官方 `OrientationLockSync` 方向锁状态机一行未动。
- 校验：除 `libidroidpanel.so`/`libaria2c.so` 外 so/assets 与基底逐字节一致；三项存储权限编入；签名 `1996…bc47`，可覆盖安装。

## 0.10-custom36（versionCode 982）画面不再默认跟传感器转：加左下角悬浮旋转按钮，点一下才翻转

用户反馈：进入 iOS 后画面默认跟着传感器自动横竖转，希望像系统浏览器那样——默认固定竖屏、屏幕左下角给一个圆形转向图标，用户主动点它才翻转。参考用户提供的录屏（浏览器左下角半透明黑底 + 白色「手机+环形箭头」旋转按钮）实现。

- **方向控制（仅手机）**：在 `MainActivity.applyRequestedOrientation()` 最终出口，手机模式不再采用官方 `FULL_SENSOR/FULL_USER`（跟传感器转）的计算结果，改为由用户按钮选择决定——竖屏固定 `PORTRAIT`，横屏用 `SENSOR_LANDSCAPE`（横屏下仍可跟随物理左右转）。客体 iOS 画面方向本就跟随 Android Display 旋转自动同步（`PanelView.syncRotation` → `setDisplayQuarterTurns`），故改 Activity 方向即可让画面与系统方向一起正确翻转。方向选择持久化（`rotation` prefs），重启后保持。
- **悬浮旋转按钮**：手机模式在画面左下角加圆形半透明黑底 + 白色 `ic_rotate_screen`（手机+环形箭头）图标，与系统浏览器一致；点一下在竖屏/横屏间翻转并 Toast 提示当前方向；首次进入提示一次按钮用途；画中画小窗中隐藏，退出后恢复。
- **不动的部分**：watch / Mac / 平板继续走官方方向逻辑；官方 `OrientationLockSync` 状态机、方向锁文件同步、resync 逻辑全部保留不改；custom35 的无 root「所有文件访问」引导、root 本地安装、隐藏文件、aria2、黑边裁剪、双开 authority 等全部保留。
- 校验：除 `libidroidpanel.so` / `libaria2c.so` 外其余 so/assets 与基底逐字节一致；旋转按钮逻辑、图标资源、新字符串均编入最终包；签名 `1996…bc47` 不变，可覆盖安装。

## 0.10-custom35（versionCode 981）无 ROOT 也能用内建文件管理器选固件：补上「所有文件访问」授权引导

用户反馈 custom34 已解决 **ROOT 设备的本地固件安装**；本次参考 `hetianming/Linux-Dsu` 的做法，补齐**无 ROOT 设备**读取 /sdcard 文件的能力。**ROOT 路径一行未动**（`listViaRoot` / `RootShell` / manifest 权限声明 / `FirmwareInstall` / `SetupActivity` 全部保持 custom34 原样）。

- **Linux-Dsu 的机制**：manifest 声明 `MANAGE_EXTERNAL_STORAGE` + 引导用户去系统设置页 `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` 开启「所有文件访问」+ 拿到权限后用纯 Java `File` API 读写 /sdcard（scoped storage 豁免）。我们 custom34 已声明权限、`StoragePermission.openSettings()` 已能跳设置页，但内建文件管理器此前**从未引导无 root 用户去授权**，空目录时还错误提示「需要 ROOT」——无 root 用户只能退回系统选择器。
- **本次修复**：① `FileBrowserActivity` 无 root 且无「所有文件访问」权限时，显示引导卡片「开启所有文件访问以浏览文件」+「去设置」按钮（`StoragePermission.openSettings()`），不再误导为需要 ROOT；② 用户从设置页返回后自动重新列目录；③ 无 root 但已授权时，用已有的 `listViaJava()`（Java File API）正常列出 /sdcard 里的 IPSW/IPA；④ 选中后安装链路不变——`FirmwareInstall.openLocal()` 的 `file://` 直接打开在 MANAGE 权限下即可成功（无 root 时 root 授权安全地跳过，无副作用）。新增中英字符串。
- **保留**：ROOT 设备的全部行为、隐藏文件过滤、系统文件选择入口、aria2、黑边裁剪、双开 authority 等全部不变。
- 校验：三项存储权限编入最终包；`isExternalStorageManager` / 设置页 action / 新字符串均已编入 DEX；除 `libidroidpanel.so`（黑边裁剪）/ `libaria2c.so`（aria2）外其余 so/assets 与基底逐字节一致；签名 `1996…bc47` 不变，可覆盖安装。

## 0.10-custom34（versionCode 980）真正修复本地 IPSW 安装：补齐存储权限声明，保留内建文件管理器

用户反馈：① custom32 声称修好的「内建文件管理器选固件安装」仍未修复；② 不接受改回系统文件选择器——正是嫌系统选择器难用才做内建文件管理器。故本次在**保留内建文件管理器**的前提下找到并修复真正根因，不再猜测式改法。

- **真正根因**：manifest 从头到尾（5940bfe→custom32）**从未声明任何存储权限**。官方原本靠 `ACTION_OPEN_DOCUMENT` 返回 content Uri（带授权、无需存储权限），所以不声明也能装。我们引入内建文件管理器后改走**绝对路径 → `Uri.fromFile` → `file://`**，需要 app 进程直接读 /sdcard；但 `StoragePermission` 里 root 的 `appops set MANAGE_EXTERNAL_STORAGE allow` / `pm grant READ_EXTERNAL_STORAGE` 对**未声明的权限无效**，app 进程始终没有存储权限 → `new File("/sdcard/x.ipsw")` 直接打开必然 `EACCES`（正是截图「准备失败：open failed: EACCES (Permission denied)」）。custom32 的「直接 File 打开」因此也无效。
- **本次修复**：① manifest 声明 `READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE`，让 root 静默授予真正生效，app 进程获得直接读 /sdcard 的能力；② `FirmwareInstall.openLocal()` 的 `file://` 分支在安装前调用 `StoragePermission.ensureForLocalFile()` 同步确保权限已授予，再直接打开；③ content Uri 路径（系统选择器/aria2）保持原样兼容。固件界面入口**保持内建文件管理器不变**（撤销一度尝试的系统选择器方案）。
- **保留**：内建文件管理器及其隐藏文件过滤、root 提示、系统文件选择入口、aria2、黑边裁剪、双开 authority 等全部定制不变。不复制 10GB 文件、不碰首页启动流程（规避历史 SIGKILL）。
- 校验：三项存储权限编入最终包；除 `libidroidpanel.so`（黑边裁剪）/ `libaria2c.so`（aria2）外其余 so/assets 与基底逐字节一致；5 个 authority 全 custom1；12 JNI 符号一致；签名 `1996…bc47` 不变，可覆盖安装。

## 0.10-custom33（versionCode 979，未交付，被 custom34 取代）曾尝试改回系统文件选择器
- 曾把固件入口改回系统 `ACTION_OPEN_DOCUMENT`（content Uri）。用户指出这等于放弃内建文件管理器（嫌系统选择器难用），故撤销，见 custom34 的正确修复。

## 0.10-custom32（versionCode 978）文件管理器隐藏隐藏文件 + 尝试修复本地 IPSW 安装 EACCES（未成功，根因见 custom34）

用户反馈两项：① 内建文件管理器把以 `.` 开头的隐藏目录（如 `.7934039a` / `.7934039b` / `.csj`）也列出来，干扰挑选固件；② 有 root 时用内建管理器选固件安装报「准备失败：open failed: EACCES (Permission denied)」。

- **隐藏隐藏文件**：`FileBrowserActivity.browse()` 分类循环统一跳过名字以 `.` 开头的条目，root shell 与 Java 兜底两条路径都覆盖；「返回上级」单独渲染不受影响。仅隐藏展示，零副作用。
- **本地 IPSW EACCES 修复**：内建文件管理器返回绝对路径 → `Uri.fromFile`（`file://`），`FirmwareInstall` 原用 `ContentResolver.openFileDescriptor(file://)` 打开，在 scoped storage 下无存储权限即 EACCES（系统文件选择器的 `content://` 路本来就正常）。新增 `openLocal()`：`content://` 仍走 ContentResolver；`file://` 改用 `ParcelFileDescriptor.open(new File(path))`（与 Installer 读本地 IPA 的 `FileInputStream` 同源、直接以进程 uid 打开，iDroid 跑在 root 环境可读 /sdcard）。不碰 appops / MANAGE_EXTERNAL_STORAGE（规避历史 SIGKILL）、不复制 10GB 文件。aria2 完整 IPSW 也在 app 私有目录，同样受益。
- 校验：除 `libidroidpanel.so` / `libaria2c.so` 外其余 so/assets 与基底逐字节一致；5 个 authority 全 custom1；12 JNI 符号一致；签名 `1996…bc47` 不变。

## 0.10-custom31（versionCode 977）文件管理器：新增「从系统文件中选择」，彻底解决无 root 识别不了 IPSW/IPA

用户反馈：无 root 时内建文件管理器能列目录，但不显示其它应用下载的 `.ipsw` / `.ipa`（MT管理器可见同目录有 2 个 ipsw + 1 个 ipa）。误以为"格式识别"问题。

- 根因：不是格式过滤写错，而是 Android 11+ scoped storage 下 `File.listFiles()`/`isFile()` 读不到其它 app 写入公共目录的文件（app 自己建的文件夹可见，外部下载的文件不可见）。内建管理器靠 root shell 或 Java File API，无 root 时对外部文件无能为力。
- 修复（不复制大文件、不碰权限状态）：在文件选择器加「**从系统文件中选择**」入口，用 `ACTION_OPEN_DOCUMENT` + `CATEGORY_OPENABLE` 选任意来源文件，拿到 content Uri 后 `takePersistableUriPermission` 持久化读取权限，再以 `data.setData(uri)` + `FLAG_GRANT_READ_URI_PERMISSION` 返回调用方。
  - **IPSW**：SetupActivity.onActivityResult 本就支持 `data.getData()`，且 `FirmwareInstall` 用 `ContentResolver.openFileDescriptor()` 直接读 Uri 传给 fwprep（`-local-ipsw-socket`），零改动即支持。10GB 固件无需复制。
  - **IPA**：HomeActivity.onActivityResult 加 Uri 分支 → 新增 `Installer.installLocal(Context, Uri)`，复用已有的 Uri-capable `install()`（`unpack(Uri)` 经 `/proc/self/fd` 读入 inbox），同样无需复制。
- 新字符串 `custom_open_system` / `custom_open_system_hint`（中英）。按钮在文件选择器底部，提示无 root 也能用。
- 校验：其余 so/assets 与基底逐字节一致；5 个 authority 全 custom1；12 JNI 符号一致；签名 `1996…bc47` 不变。

## 0.10-custom30（versionCode 976）文件管理器：无 root 时明确提示需要 ROOT + Java 兜底读取

用户反馈：打开本地 IPSW 的文件管理界面显示「此目录没有可选项 / 把 IPSW 放到 /sdcard 后再来」，误导——实际是没拿到 root 导致 root shell 列不出目录。要求卡片提示需要 root，或直接支持无 root 访问。

- 根因：`FileBrowserActivity` 完全靠 `RootShell.exec(stat)` 列目录，root 不可用时静默返回空，被误判成「空目录」。
- 修复（两者都做）：
  1. **明确提示**：`browse()` 后台先 `RootShell.available(3000)` 检测；root 不可用且目录读空时，卡片显示「需要 ROOT 权限才能访问文件」+ 指引（Magisk/KernelSU/APatch 授权）+「重新检测」按钮（授权后免退出直接重试）。root 可用但确实空时保留原「放到 /sdcard」提示。
  2. **无 root 兜底**：root 列目录为空时用普通 `File.listFiles()` 再读一次（不申请权限、不碰 appops，规避 Android 12+ 权限状态变化 SIGKILL 的坑）；系统已给存储权限或目录可见时，无需 root 也能挑文件。
- 新字符串 `custom_root_needed` / `custom_root_needed_detail`（中英，其他语言 fallback 英文）。
- 校验：其余 so/assets 与基底逐字节一致；5 个 authority 仍全 custom1；12 JNI 符号一致；签名 `1996…bc47` 不变。

## 0.10-custom29（versionCode 975）固件下载界面：两个下载按钮同行左右分布

用户反馈：「下载」和「高速下载(aria2)」两个按钮上下排列占空间，要求放到同一行、靠左右。

- SetupActivity 新增 `buttonRow()`：横向 LinearLayout，两个按钮各 weight=1 等宽、左右贴边（left/right 各留 4dp 间隙）。
- render 的下载按钮区用 buttonRow 把「下载/继续」与「高速下载(aria2)/继续高速下载」放同一行；aria2 不可用时仍只显示单个主按钮。点击逻辑完全不变。
- 校验：其余 so/assets 与基底逐字节一致；5 个 authority 仍全为 custom1（共存不回归）；12 JNI 符号一致；签名 `1996…bc47` 不变。

## 0.10-custom28（versionCode 974）修复与官方版无法共存：全部 provider authority 加 custom1 后缀

用户报错：`INSTALL_FAILED_CONFLICTING_PROVIDER` — `dev.idroid.panel.logs`（in `dev.idroid.panel.custom1`）已被官方版 `dev.idroid.panel` 占用，两个包无法共存。

根因：跟随官方 0.10 更新时，Manifest 的 provider `android:authorities` 被覆盖回官方值，而双开要求包名和所有**全局唯一标识**都必须与官方不同。authority 是设备全局唯一的，两个包声明同名 authority 即安装冲突。

修复：把全部 5 个 provider authority 统一加 `custom1` 后缀（与包名 `dev.idroid.panel.custom1` 一致），并同步 Java 常量：
- `LogProvider`: `dev.idroid.panel.logs` → `dev.idroid.panel.custom1.logs`
- `PrivilegeBinderProvider`: `dev.idroid.panel.privilege` → `dev.idroid.panel.custom1.privilege`（Manifest + Java `AUTHORITY` 常量）
- `ShizukuProvider`: `dev.idroid.panel.shizuku` → `dev.idroid.panel.custom1.shizuku`（rikka 库按包名自动解析，无需改 Java）
- `IosFiles`: `dev.idroid.panel.files` → `dev.idroid.panel.custom1.files`
- `UpdateFileProvider`: 原本已是 `custom1.updateprovider`，无需动。

aapt2 dump 验证编译产物 5 个 authority 全部含 custom1、无裸官方值残留。无自定义 permission、无 sharedUserId 其它冲突项。校验：其余 so/assets 与基底逐字节一致，12 JNI 符号一致，签名 `1996…bc47` 不变。

## 0.10-custom27（versionCode 973）移除桌面图标长按的「设置」快捷方式入口

用户诉求：桌面图标长按弹出的「设置」入口本就进不了设置界面，且首页已有设置入口，用不到图标那个 —— 要求**去掉**该入口（此前 custom26 误修为「修复指向」，方向反了，本次纠正为移除）。

- 移除 launcher Activity 上挂载的 `<meta-data android:name="android.app.shortcuts" .../>`，launcher 不再加载自定义 App Shortcuts，长按图标只剩系统默认菜单，不再出现进不去的「设置」。
- `shortcuts.xml` 源文件与资源保留（无引用、不生效），遵循官方资源 100% 保留铁律。
- 除 `libidroidpanel.so`（黑边裁剪）、`libaria2c.so`（aria2）外，其余 so/assets 与官方基底逐字节一致；12 个 JNI 符号一致；签名指纹 `1996…bc47`，可覆盖安装。

## 0.10-custom26（versionCode 972）新增 aria2 高速下载固件（可选，默认关闭）

用户诉求：多人反馈固件下载慢，集成 aria2c 多线程满速下载固件；且**必须在下载界面可直接调用、默认不使用 aria2**。

设计（严格遵守升级铁律：官方默认行为 100% 保留，只叠加定制）：
- **aria2 只作为可选加速**：设置新增「aria2 高速下载」开关（**默认关**）；固件下载界面新增独立的「高速下载（aria2）」按钮，用户点一下即可调用，不改任何设置也能用。主下载按钮的行为由该开关决定，默认仍走官方按需分段下载器（FirmwareDownload），官方行为零改动。
- **aria2 下载完整 IPSW**：Apple CDN 对单连接限速，aria2 用 `--split=16 --max-connection-per-server=16` 多线程满速拉完整 IPSW，下载完复用官方现成的 `-local-ipsw` 路径（和"选择本地 IPSW 安装"完全同一套官方固件提取/校验/安装流程），不重复造轮子、不碰内核/客体参数。
- **官方二进制、零新增依赖**：内置官方 aria2 1.37 aarch64 **静态可执行文件**（SHA256 `cb2bd8be…`），放 `lib/arm64-v8a/libaria2c.so`，与 `libikernel.so`/`libfwprep.so` 同为从 `nativeLibraryDir` 直接 exec 的静态程序。**未新增任何 so 依赖**；除新增 `libaria2c.so` 与重编的 `libidroidpanel.so`（黑边裁剪，见 custom25）外，其余 13 个官方 so 与全部 assets **逐字节一致**，12 个 JNI 符号完全一致。
- **进度/续传/回退**：aria2 下载的字节数写入现有 `FirmwareDownload.Status`（新增 `totalBytes` 分母 = 完整 IPSW 大小），通知栏与引导页进度照常显示、显示真实速度；`--continue=true` 支持断点续传；CA 证书从系统 `/system/etc/security/cacerts` 合成 bundle，DNS 用异步解析绕开静态二进制限制。aria2 失败或二进制不可用会**自动回退**到官方下载器，用户永不被卡住；暂停/超时/取消均正确停止 aria2 进程并清理。
- 代价（界面文案已注明）：完整 IPSW 比按需下载多耗流量与存储（iPhone 约多 0.6GB、Mac 约多 10GB），故默认关闭、由用户自选。

## 0.10-custom25（versionCode 971）修复 custom24 裁剪未生效：改 GPU 读回检测（NDK 编译官方 so）

真机反馈：custom24 能正常启动，但第三方 IPA 黑边**没有变化**。定位到根因：**裁剪 so 确实编进了包**（crop 字符串齐全、md5 与官方基底不同），但运行时的黑边检测被"安全降级"逻辑全部挡掉，`detect_black_bars()` 永远返回 0，source 矩形从未被裁剪。

根因分析（三处拦截，逐一修复）：
- **关键**：`AHardwareBuffer_lock(CPU_READ_OFTEN)` 只能读带 `CPU_READ` usage 的 buffer。客体通过 display link socket 传来的 swapchain buffer 几乎都是 **GPU-only（CPU_READ_NEVER）**，lock 必失败 → 检测直接返回 0。NDK API 29 头文件也没有 `AHardwareBuffer_getFd` 可绕开。
- 格式/stride 检查过严（只认 1/2、要求 16 列全黑、transform 非 IDENTITY 直接跳过）。

修复：
- **新增 GPU 读回检测（主路径）**：主动 `dlopen("libEGL.so")` / `dlopen("libGLESv2.so")`（运行时加载，**不新增 so 的 DT_NEEDED**，依赖列表与官方基底一致），把客体 buffer 用 `eglCreateImageKHR(EGL_NATIVE_BUFFER_ANDROID)` 绑成纹理→FBO→`glReadPixels` 读回上下边缘像素。宿主 app 进程自身无 GL context，ikernel/GPU-host 是独立进程，故在 display link listener 线程建独立 pbuffer context 安全、不干扰官方 GPU 渲染。32 列采样、阈值 16、3/4 判黑、最多检测 45%。
- **CPU lock 保留为兜底**：多 usage 尝试（OFTEN/RARELY/buffer 自身/0），buffer 恰好可 CPU 读时仍可用。
- **全面诊断日志**（tag `iDroid`，`crop-diag:` / `crop:` 前缀）：记录 fmt/usage/stride、EGL 初始化各步、扫描出的 top/bottom，便于从日志精确判断卡在哪一步。
- **安全降级不变**：GPU 读回失败 / 格式不支持 / 黑边异常（<6px 或 ≥45%）→ 一律不裁剪，行为与官方一致；旋转清缓存；`/data/local/tmp/idroid_no_crop` 保险开关保留。
- 不碰客体启动参数（吸取 custom16/custom22 内核拒绝启动的教训）。

验证：12 个 JNI 符号与官方基底完全一致；DT_NEEDED 依赖列表一致（android/nativewindow/log/dl/c，无 EGL/GLES）；除 `libidroidpanel.so` 外其余 so/assets 与基底逐字节一致；签名指纹不变；versionCode 971。
- 需真机确认：① 正常启动；② 第三方 IPA 黑边是否消除。若消除，完成；若仍无变化，分享日志（设置→分享日志，含 logcat）中的 `crop-diag:` 行即可精确定位。

## 0.10-custom24（versionCode 970，裁剪未生效，见 custom25）第三方 IPA 黑边：native 显示层裁剪（编译官方 so）

吸取 custom16/custom22 改客体分辨率参数导致内核拒绝启动的教训，本次**完全不碰客体启动参数**，改在 native 显示层裁剪黑边。

- 工具链：安装官方同款 **NDK 29.0.14206865**，用官方 `build-apk.sh` 相同的编译命令（`aarch64-linux-android29-clang -O2 -Wall -Wextra -shared -fPIC ... -landroid -lnativewindow -llog -ldl`）重编 `libidroidpanel.so`。已验证重编原版与基底 12 个 JNI 符号完全一致、依赖库一致。
- 基于官方 `app/jni/display.c` 源码，**只叠加** native 黑边裁剪：在 `apply()` / `setPanel()` 的 `ASurfaceTransaction_setGeometry` 里，把 source 矩形的上/下黑边裁掉，dest 保持不变 → 内容铺满宿主屏，物理分辨率数值不变、不变形。
- 黑边检测：`AHardwareBuffer_lock(CPU_READ_OFTEN)` 采样上下边缘像素（仅 RGBA8888/RGBX8888，16 列采样，阈值 12），算出黑边高度。低频检测（尺寸变化或每 1.5 秒一次），避免每帧 lock 卡顿。
- **安全降级（关键）**：buffer 不可 CPU 读 / 格式不支持 / 黑边异常（<8px 或 ≥40%）→ 一律不裁剪，行为与官方完全一致，绝不更糟、绝不启动失败。旋转时清除缓存。
- **保险开关**：`/data/local/tmp/idroid_no_crop` 文件存在即禁用裁剪（无需重装即可回退官方行为）。
- 验证：只有 `libidroidpanel.so` 用新编译版，其余 13 个 so 与基底逐字节一致（内核/GPU/驱动/固件/网络官方功能一点不砍）；assets 39 项一致；launcher=HomeActivity；签名指纹不变。
- 需真机确认：① 系统正常启动；② 第三方 App 黑边是否消除。若 lock 被拒（客体 buffer 无 CPU_READ），则保持现状无副作用。

## 0.10-custom23（versionCode 969）回退：撤销导致 iOS 无法启动的 custom22 黑边改动

- custom22 在 CUSTOM 模式下把高度规范化为 19.5:9（720x1558 / 1440x3116），真机再次导致客体内核拒绝启动、iOS 无法进入。
- 结论：**在 CUSTOM 自定义分辨率模式下改动宽高参数会触发客体内核校验失败**（custom16、custom22 两次验证），该路径不可行，彻底放弃。
- 处理：PhoneDisplay 100% 回退到 custom21（已验证可正常启动 + 文件管理正常 + 返回延迟已修复）版本。第三方 App 黑边问题暂时保持现状，不再冒险改动分辨率参数。
- 官方 so/assets 与基底逐字节一致，功能不砍。

## 0.10-custom22（已撤销 / versionCode 968）第三方 IPA 黑边尝试（失败）

> 此版本因导致 iOS 无法启动已在 custom23 回退，仅作历史记录。
- 曾在 CUSTOM 模式把高度按 19.5:9 规范化（720x1558 / 1440x3116），试图让第三方 IPA 满屏。
- 真机结果：黑边仍明显，且 iOS 无法启动 —— 方案失败，已回退。

## 0.10-custom21（versionCode 967）修复：返回首页约 2 秒延迟（真正根因）

基于 custom20，找到并返回延迟的真正根因（此前 custom20 只加了无动画 finish，未命中）：
- 根因：`HomeTrace.write()` 每次打点都调 `dumpToSdcard()` → `RootShell.exec()` **新建 su 进程**写文件。首页 `onResume()` 有 5 个打点（11→15），每次从子页面返回首页就连续起 5 次 su，实测约 2 秒；冷启动 onCreate 还有 10 次。这与转场动画无关，是早期排查首页闪退留下的诊断残留。
- 修复：`HomeTrace.write()` 去掉每次的 su 落盘，只写应用私有目录（毫秒级 Java 文件写）。诊断能力保留（私有文件 + take() 可读），但不再起进程。无任何类依赖 /sdcard 打点文件，安全。
- 官方 so/assets 与基底逐字节一致，功能不砍。

## 0.10-custom20（versionCode 966）修复：从文件管理 / 商店返回首页延迟

基于 custom19，修复"从文件管理、应用商店等页面返回首页有轻微延迟"（官方 so/assets 与基底逐字节一致，功能不砍）：
- 这些页面此前返回时调用 `finish()` 但未关闭窗口转场动画，ColorOS 上关闭动画明显迟滞。为 FileBrowserActivity / StoreActivity / DownloadsActivity / SettingsActivity 统一覆盖 `finish()` 并调用 `overridePendingTransition(0,0)`，返回首页做到秒切，与进入动画处理对称。

## 0.10-custom19（versionCode 965）优化：文件管理列表 2 秒空白

基于 custom18，进一步消除"进入文件管理后约 2 秒才显示文件夹列表"的空白等待（官方 so/assets 与基底逐字节一致）：
- 根因：custom18 虽已把列目录移到后台线程（页面本身秒开），但脚本在 for 循环里对每个条目各跑一次 `stat`，/sdcard 根目录几十个条目 = 几十次进程创建，这才是那约 2 秒的真实来源。
- 修复：改为**一次 `stat` 批量**拿到所有条目的类型/大小/路径（N 次 fork → 1 次），通常几十毫秒级。用 `%A` 权限串首字符判断目录（不依赖 toybox 对 `\t` 转义的支持，避免解析失败白屏），路径作为剩余整段读取以兼容空格文件名；并保留逐个 stat 的兜底逻辑，解析异常时退回稳妥方式、绝不白屏。

## 0.10-custom18（versionCode 964）修复：进入文件管理 / 应用商店延迟卡顿

基于 custom17，修复"进入文件管理、应用商店时延迟卡顿"的体验问题（官方 so/assets 与基底逐字节一致，功能不砍）：
1. **预测式返回 hook（共性主因）**：首页此前显式关闭了 `enableOnBackInvokedCallback`，但文件管理/商店/下载页继承 application 的 `true`。ColorOS 的 `OplusPredictiveBackController` 会在这些页面挂预测式返回回调，造成进入/返回卡顿。现对 FileBrowserActivity / StoreActivity / DownloadsActivity 一律显式设 `false`，与首页一致。
2. **转场动画（共性）**：首页进入商店/设置/文件管理用的是裸 `startActivity`，带有页面进出动画，在 ColorOS 上过渡明显迟滞。全部补上 `overridePendingTransition(0,0)`，与进入 iOS 一致，做到秒开。
3. **文件管理同步 root shell（特有）**：`onCreate` 里同步执行 `listViaRoot()`（新建 su 进程 + 逐文件 stat）阻塞主线程。改为后台线程执行、`runOnUiThread` 回填列表，并加 `browseToken` 防快速切换目录的竞态。

## 0.10-custom17（versionCode 963）修复：内置文件管理闪退

基于 custom15 的定向修复，**不改动任何官方功能、不重新设计**（官方 so/assets 与基底逐字节一致，已核对 md5）：

1. **内置文件管理闪退（根因确定，已修复）**：日志铁证——点开文件管理后进程 `signal 9 (Killed)` 被系统强杀，无 native tombstone、无 Java 异常栈。根因是 `FileBrowserActivity.onCreate()` 调用 `StoragePermission.ensure()` → 后台 `appops set MANAGE_EXTERNAL_STORAGE allow`，而 Android 12+ 对该权限状态每一次变化都会立即 SIGKILL 进程（与之前首页秒退同一机制，首页当时已修，文件管理入口漏改）。
   - 修复：文件管理**一律用 root shell 列目录/读文件大小**（`listViaRoot`），彻底不碰 `MANAGE_EXTERNAL_STORAGE`；surface 层 `HomeActivity` 惰性授权也同步移除。不再弹权限框、不再被强杀。**真机已验证：文件管理可正常进入。**
2. **第三方 IPA 上下黑边（未解决，已回退）**：custom16 曾尝试让客体逻辑屏（`--phone-display`）改用标准 19.5:9 以消除黑边，但**真机验证导致 iOS 无法启动**（`ikernel` 打印 usage 退出——客体内核校验 `--phone-display` 与 `--mode` 比例不一致而拒绝启动）。已**彻底回退**该黑边改动，`PhoneDisplay` / `BlackBarCropper` 恢复为 custom15 版本，确保系统正常启动。第三方 IPA 黑边问题保持现状，待后续在客体侧寻求稳妥方案。

> 基线：官方正式版 `v0.10`，构建提交 [`e8f8d3c`](https://github.com/tiann/iDroid/commit/e8f8d3c0f891f1e9f5610ba3733294df0a3aa63c)，发布于 2026-12-17。
> 本定制版：`0.10-custom15`，versionCode **961**（官方 0.10 同号），包名 `dev.idroid.panel.custom1`（可与官方双开），release 密钥签名、不可调试。
> **custom15 是遵从《升级铁律》重做的完整融合版**：官方 0.10 完整源码 + 全部独有定制的去重叠加。下方"一、升级策略"中 custom14 的旧策略已被 custom15 取代，以本节及文末 custom15 章节为准。
> 官方完整变更：[tiann/iDroid compare v0.9...v0.10](https://github.com/tiann/iDroid/compare/v0.9...v0.10)。

## 一、本次升级策略（重要说明）

官方 0.10 是一次**大版本升级**：相对 0.9-214 改动了 35 个 Java 文件，其中 `SettingsActivity`（1234 行）、`Dialogs`（490 行）、`Ui`（319 行）被深度重构——正好与本定制分支长期深度定制的同一批文件重叠。

为遵守项目一贯的"**定制功能一个不丢、不重新设计**"原则，本次采用与 custom9 相同的成熟升级方式：

- **底层全量升级**：直接采用官方 v0.10 的 `so / assets` 基底，`libikernel.so`、`libfwprep.so`、`libreims_vgpu.so`、GPU 驱动、固件与官方 0.10 **逐字节一致**（已核对 md5）。内核、GPU、固件准备、网络、性能等 0.10 的全部底层新特性与修复完整获得。
- **JNI 兼容性已核对**：0.10 与 0.9-214 导出的 `Java_dev_idroid_panel_*` 符号完全一致（12 个，零缺失），定制 Java 与 0.10 底层接口兼容。
- **定制 Java 全保留**：iOS 风格首页、IPA 软件商店、后台下载与下载管理、边缘手势、双击返回、息屏保活、满屏拉伸、自定义分辨率、自定义界面大小、图标、多语言等全部保留，行为与此前一致。
- **官方 0.10 的部分 Java 层新功能此前已在定制迭代中吸收并随包发布**：可选 Sileo/Procursus 越狱引导（SileoBootstrap/SileoDownload）、WifiLink 的 Shizuku/Root 权限后端（HostPrivilege/PrivilegeRootServer）、从 GitHub 官网而非限流 API 查新版本（UpdateSite/UpdateFeed）、俄语本地化（values-ru）、安全模式提示、音量键截图、GPU 缓存键等——本次连同基底一并正式归档入库。
- **保留定制实现、未采纳**官方 0.10 的**设置页分类重构 / UI 框架（Dialogs、Ui）重写**（与深度定制的首页/设置/商店冲突，且不影响底层能力）。这部分纯界面层改动，官方后续版本仍可持续跟进。

## 二、官方 v0.10 更新内容（完整分类整理）

以下为官方 Release 全部变更条目，按主题归类整理，保留 PR 编号与贡献者。

### 2.1 显示、图形与性能（底层，已随基底获得）
- gpu：基于 12 月 15 日版本 rebase metal2vulkan 与 reims-vgpu（#2242）
- gpu：降低指针 phi 边上的线程组全局地址（#2413）；Adreno UBWC 缩窄 renderArea 至少对齐 64x32（#2443）
- gpu：Xcode 26 iOS SDK 支持 guest-audio 与 Metal bundle（#2396）；PanVK 非一致性导入主机内存（#2483）
- gpu：向 FrameHint 报告停顿 present、降低服务循环锁竞争（#2227）；Core Animation 可变模糊改用 render pass（#2559）
- gpu：抖音/TikTok 内联采样器与超宽顶点步长（#2772）；无 MDSZ 标签的 metallib 读取 AIR（#2768）
- gpu：修复 ARM Mali（Immortalis-G925）黑块与快速滚动撕裂（#2258）；BGR10_XR 无 dualSrcBlend 时回退 shader blend（#2887）；CoreVideo matrix 5 视频面（#2741）
- gpu：消除绘制前 render-pass 重启、复用干净 shadow mip、精简同步/VM 开销（#2836）；绘制间顶点与片段并行（#1835）；减少 memoryless 回写、限制拖动时玻璃通道（#2820）
- gpu/display：合并 display swap 请求、优先 render/swap worker、新增 app-drag.sh（#1556）
- gpu-host：延迟/共享 pipeline 与无锁块清零（#2196）；跳过固定期限 surface 的 retire 唤醒（#2256）；vGPU 线程 CPU 放置周期刷新（#2282）；按块偏移查找共享 surface 释放（#2800）
- gpu-host/kernel：自适应 full-topology CPU 放置与 ADPF 会话（#2648）；隐藏 display present 调速、丢弃被取代的 eventless swap（#2611）
- panel：APK/bundle/OS 更新时作废旧 GPU shader 缓存（#2388）；fingerprint 戳快速跳过未变的 bundle 安装（#2332）；guest 亮度经 IDPW 共享内存传递并即时应用（#2533）
- perf：降低动画期 GPU worker 扫描与触摸输入开销（#2476）；削减启动前与 host-link 等待、禁用崩溃循环的 fileindexerd、优化内核启动热路径（#2860）；fwprep/kernel 削减启动 CPU/内存/swap 开销（批次 2，#2888）
- app/kernel：放宽 ADPF 目标到屏幕实时刷新率（#2612）；提升音频与触摸链线程优先级（#2667）

### 2.2 内核 XNU 兼容性（底层）
- memobj：在 g->lock 外扫描 /proc maps，修复 map_entry/vm_copy 竞态（#2356）
- fast_time 支持通用主机计数器频率（#2278）；mach_vm 延迟回收环 ABI 适配 27.2.1（#2245）
- 填充 THREAD_IDENTIFIER_INFO dispatch_qaddr、实现 vm_read_overwrite、包裹默认 VM range（#2235）
- 修复 macOS IOService:/ 查找、cpu brand_string、27.3 SwapEnd 偏移（#2259）
- ipc：接收/销毁时释放目标 send rights（#2448）；每任务接收端口上限与 OOM/通知修复（#2665）
- iokit：拒绝带 GPU 共享事件或来自 backboardd 的 AppleM2ScalerCSCDriver 调用（#2386）；IOGLES Metal 渲染属性（#2340）；包守护进程应答的 IOKit 服务（#2879）
- 实现 mach_port_destroy（MIG 3205，#2449）、proc_info(PROC_INFO_CALL_TERMINATE)（#2450）、fchmod_extended（#2349）、task_threads 应答自身线程（#2760）
- bsd_net：非特权 ICMP、组播选项与 ancillary cmsg 转换（#2231）；本地 socket 报告真实 SO_TYPE（#2209）；Darwin SEEK_HOLE/SEEK_DATA（#2724）；每包 IPv4 TOS 采用 Darwin 首整数语义（#2687）
- kevent：多处修正（EV_CLEAR 显式重 arm 重采样 #2717、dup2/dup3 陈旧监听 #2719、过期定时器与混合时间单位 #2723、定时器重建 #2792、disabled 周期定时器 #2582、共享描述符 #2775、就绪重查 #2716）
- 文件系统：扩展属性创建/替换语义（#2726）、按路径与描述符枚举（#2727）、F_PUNCHHOLE（#2729）、fcntl 锁类型校验（#2731）、POSIX 共享内存名分离（#2701）、 Darwin rm 删除 dataless 目录（#2208）
- vm：固定映射按实际掩码校验（#2562）；事件型 display swap 复用 held layer（#2581）；cryptex 挂载设备名（#2643）
- codesign：缓存客体路径限制在 MAXPATHLEN（#2874）；futex Lock 取代忙等/yield 锁（#2669）；MIG 决策与凭据更新序列化（#2693）
- 允许容器 App 在 --sileo 下启动越狱二进制（#2762）；Firefox 多进程 IPC（AF_UNIX SO_SNDBUF、跨任务 Mach 端口权 #2718）
- 8GB 主机更早回收客体内存（#2541）；CPU topo 离线 CPU 加固与 perflevel sysctl（#2670）；内核线程清零 threadgroup 内存（#1832）

### 2.3 网络与定位
- wifi：附近网络扫描桥接（IDWS 与 kCmdScan，#2504）；WifiLink 可选 Shizuku/Root 权限后端（#2545）
- dns/net：dnsproxyd CNAME 排空、不可达 IPv6 快速失败、转发 VPN/IPv4 DNS（#2317）；guest libc 解析器从瞬时 UDP 启动失败恢复（#2565）
- necp：默认路由设置 global-internet 标志（#2560）；本地 socket 超时与 SO_NREAD（#2721）；延迟 UDP 启动失败的解析器恢复
- location：iOS 前台把 Android 位置传给定位服务；允许连接 GPS 配件（#2707）；idroid-location 用 futex wait 取代 1Hz 轮询（#2305）

### 2.4 相机、视频与音频（底层）
- camera：全景帧传递与停止时保存（#2425）；180° 旋转一次反转 8 字节亮度（#2432）；保留最新等待预览、 shedding 延迟取景器工作（#2744）；NV12 帧送到启用的视频输出并保留 VGA 预设（#2842）；为本地 VideoToolbox 会话提供 Android 硬件 AVC（#2746）
- video：Exynos AVC 解码顺序 display-delay=0（#2279）；交错 NV12 拷贝快速路径与 4MiB 视频 socket（#2313）；全范围 HEVC P010 预计算（#2218）；内建 HEVC 解码器与硬件 HEVC 并存（#2811）；frame_num 重复时绿色 H.264 修复（#2892）
- audio：为 iOS 客体音频增加「系统音效」开关（默认关，不影响铃声/振动同步，#2310）；macOS 桌面 scrcpy 视频编解码/码率/BT.709 全范围选项（#2821）
- haptics：Android 17 duchamp 使用 Android 触感（#2341）；macOS 客体跳过触感监听（#2431）

### 2.5 安装器、固件与越狱
- installer：无签名 IPA 支持显式 app group（#2322）；预检校验的 IPA 成员暂存（#2686）
- fwprep：homed 按需可用以完成 Home 加载（#2364）；biomed 与 spotlight.IndexAgent 按需（#2387）；App 资料库本地图标模型搜索（#2142）；Clock/Calendar 基础图复用（#2143）；weatherd 后台事件保留（#2592）；StandBy Clock 海报挪开避免 PosterBoard 崩溃（#2514）；macOS 桌面恢复 chronod（#2663）；首个备份前拒绝不完整 launchd 表（#2690）；受损暂存 App 时迁移 launchd 任务（#2698）；禁用 com.apple.lskdd 避免 HLS 卡住 mediaplaybackd（#2733）；保留 remindd/mobiletimerd 的 RunAtLoad（#2255）
- guest：可选 Sileo 包管理与 tweak 注入（含恢复，#2113）；Sileo 与 Procursus bootstrap 改为按需下载而非内置（#2822）；启动 bootstrap 包的 launch daemon（#2829）；按过滤器命名把 tweak 载入守护进程（#2832）
- app：固件下载拒绝歧义 Content-Range（#2465）；If-Range 仅用强 ETag（#2550）；每个固件 worker 用更小传输缓冲（#2587）；每个固件 worker 可选连接数（#2382）；未发布 Android 导出保持可重试（#2782）
- 保存照片壁纸无需 HEVC 编码器（#1137/#2131，#2806）

### 2.6 界面、交互与本地化（Java 层，官方实现，本定制未采纳）
- app：设置页改为分类分页（#2780）；设置 UI 刷新为主题模式、搜索与自定义对话框（#2810）
- app：iOS 亮度滑块通过可选窗口覆盖工作（#2355）；顶部状态栏下滑可选细条（#87/#2525，#2552）；iPhone 面板顶部装饰性刘海/灵动岛（#2558）
- app：CPU 渲染作为用户选项（带定时确认，#2442）；录音时提示先前启动方式（#2784）；CPU 渲染改为小字而非按钮（#2771）；仅在 GPU 绘制处启动 iOS（#2416）
- app：360 pt 档位适配 1080x2340 原生分辨率（#2540）；像素完美与原生宽度简中翻译（#2886）
- app：iPad 双指缩放与平移（#2347）；从「最近任务」划走时可选结束 iPhone 会话（#2365）；音量指示不进入 iOS 截图（#2528）；剪贴板传输后恢复先前 iOS 画面（#2138）
- app：GitHub bug 表单预填设备与版本（#2338）；日志 ZIP 上传失败提供可编辑文本摘录（#2353）；重开分享失败时保留上次 ikernel 日志尾（#2360）；从 GitHub 官网而非限流 API 查找新版本（#2649）
- app：定位权限被拒后显示说明与恢复路径（#2351）；相机权限被拒后保持 iOS 相机连接（#2409）；手动选择超广角（#2344）；平板/External macOS 显示鼠标坐标归一化（#2241）
- app：把每个触摸样本按屏幕报告原样交给 iOS（#2605）；丢弃 launchd 死亡后残留的 panel（#2766）；关机所有实例后拒绝迟到启动（#2573）；终端启动结果先于 guest 链接处理（#2212）
- app：iDroid 前台时 Android 位置传给 iOS；分享表双向文件互传、Android 文件夹只读实验等（承袭 v0.9）
- i18n：土耳其语（#1987/#2522/#2548）、俄语（#2713）、阿拉伯语（#2816）、韩语补全（#2845）、印尼语（#2803）、日语设置分类（#2885）、Sileo 土耳其语（#2883）翻译
- macOS：darwin admin 与恢复 setuid sudo（#2457）；顶部快捷下拉手柄开关（#2257）；停止在 power HAL 无 hint 会话处询问（#2334）；跳过 watch pose 探针（#2428）
- 忽略了与后台/截图相关的多项小修（见官方 Full Changelog）

### 2.7 稳定性与杂项修复
- app：完成后的 IPA 分享在历史清理后不再重复入队（#2551）；bundle 替换与既有 .new 文件分离（#2574）；避免 stamp 未命中时增长/拷贝 bundle 缓冲（#2469）；写 IPA 载荷前合并短读（#2487）
- IosFiles 本地存储缓存与空闲预写入跳过（#2666）；跳过关机后的 panel 读取结果（#2429）；首次图像创建 display cursor layer（#2430）
- 音频：提取卷指示不进入截图；音量/触觉探针移出冷启动 UI 线程（#2362）；复用定时 speaker socket 轮询存储（#2427）
- 大量 kevent / IPC / Mach / IOKit / IOSurface / net 的边界与竞态修复（见 2.2）

### 2.8 新贡献者
bitshift256、Soccera1、isletlamp、rulerxs4m、cao5555、Hidiadam、iceBear662、orev7s、rootdavinalfa、WindySha、TuziChan、itsrealkaran、gy363535、Eroideches、wenyaoxuan、basic049、CrossDarkrix、Nik1313132、crazyblog、Mintan-MH、hmascs、abdullahsaad27 共 22 位首次贡献。

## 三、本定制版（custom14）变更
- 基底 so/assets：官方 0.9-214-beta → **官方 v0.10 正式版**（e8f8d3c），底层内核/GPU/固件/网络/性能全量升级。
- 版本号：921 / 0.9-214-bt-custom13 → **961 / 0.10-custom14**（与官方 0.10 同 versionCode，便于覆盖与识别）。
- 保留全部既有定制：iOS 风格首页、IPA 软件商店与后台下载、下载管理、边缘手势/双击返回、息屏保活、满屏拉伸、自定义分辨率与界面大小、定制图标、多语言。
- 修复（custom13 阶段）：首页秒退（MANAGE_EXTERNAL_STORAGE 权限变更导致系统反复杀进程）、默认启动改回首页、iOS 返回首页 3 秒延迟、商店圈圈空转、设置对话框文字不可见、自定义分辨率/界面大小。

---

## 四、custom15：遵从升级铁律的完整融合（本次）

> 依据项目新增的 [CUSTOMIZATION_RULES.md](CUSTOMIZATION_RULES.md)「升级铁律」，用户明确要求：**跟随官方完整功能 + 我们全部定制，去重叠加；官方已修复的撤掉我们的；不许砍官方更新**。custom14 只换 so 未融合官方 Java 新功能，不符合铁律，故重做。

### 4.1 融合方法
以三方合并精确融合（base=官方 0.9-214 源码 / ours=定制分支 / theirs=官方 v0.10 源码），git 自动合并绝大多数文件（含官方新增 `ThemePrefs`、`VideoEncoderLink` 等），10 个冲突文件人工逐块决策。全程遵循"官方改动优先、独有定制保留、重复去重"。

### 4.2 官方 0.10 的 Java 层新功能：本次全部纳入（custom14 缺失，custom15 补齐）
- **设置页 HyperOS 风格分类重构**：主页搜索、Device/Display/Controls/Apps/Hardware/Language/Support/About 分类页、带色块图标的 leadingRow、页面切换动画。
- **主题选择器**（ThemePrefs + themePicker + 主题切换动画）、灵动岛/刘海设置（PanelView.cutoutStyle / NOTCH_STYLE，34 处绘制逻辑）。
- **Sileo / Procursus 越狱引导**完整设置项与下载流程、**Tweak 注入**、安全模式提示（SafeModeNotice）。
- **权限桥接选择器**（HostPrivilege，Shizuku/Root/自动/关闭）。
- **CPU 渲染选项**、360pt 原生档位、桌面视频编解码/码率设置、ADPF/帧流/批量释放等 native 帧管理优化（display.c）。
- **官方全部本地化**：土耳其/俄/阿拉伯/韩/印尼/日语设置分类翻译，以及官方对 Ui/Dialogs/Locales/BootStats/AudioLink/PanelLink/DisplayLink/MacExternalDisplay 等的实现。

### 4.3 我们独有定制：全部保留（去重叠加）
- iOS 风格首页（launcher）、IPA 软件商店 + 后台下载 + 下载管理、边缘手势/双击返回/顶部下滑分流、通知中心/控制中心合成手势、满屏拉伸、自定义分辨率与界面大小、定制图标、多语言、自更新、音量独立、视频软解黑屏修复（FORCE_GUEST_DECODER）。

### 4.4 去重（官方已实现/已修复 → 撤掉我们的重复实现）
- Gpu / Kernel / display.c：撤掉我们此前为绕开问题而做的"简化回退"，改用官方 0.10 更完善的 hostFlags/promoteRemembered/timedOut、generation/watchReattached/Sileo、ADPF/帧流/批量释放实现。
- GuestFiles / BootStats / AudioLink / PanelLink / DisplayLink / MacExternalDisplay / PanelView 中被我们回退的官方功能，恢复官方实现；我们的独有定制（满屏拉伸、边缘手势、通知/控制中心、灵动岛与之共存）叠加其上。

### 4.5 本次新增修复
- **第三方 IPA 上下黑边**：新增 `BlackBarCropper`，在宿主绘制前检测第三方 App 帧上下的纯黑边并裁掉后铺满，保留用户设定的分辨率（如 720x1584）、尽量不变形；带阈值/上限/节流采样，防止误裁深色内容、避免逐帧性能开销。

### 4.6 校验
- so/assets 与官方 v0.10 逐字节一致（libikernel.so md5 相同）。
- 官方新类与定制类齐全；launcher=HomeActivity；官方新语言资源（ar/ru/tr/ko/ja）编入；编译通过、release 签名、不可调试。
- 版本号：961 / `0.10-custom15`（与官方同 versionCode，可直接覆盖 custom14）。
