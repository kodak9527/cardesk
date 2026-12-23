# 哪吒 L · 原版 CarDesk

使用原版 app/src/main 的 MainActivity、LauncherView、资源及全部 Kotlin 源码。包名 com.cardesk.netal 选择 NetaLGateway。设置中选择自动或真实车辆，手动选择模拟仍会进入原版模拟通道。此前 app/src/netaL 的独立精简入口不参与构建。

Windows 工程根目录执行以下命令。需要 JDK 17、Android SDK 35、Build Tools 35.0.0、本机 Gradle 8.9 缓存和默认调试密钥。构建脚本使用 SDK 工具直接编译，targetSdk 29。

    powershell -ExecutionPolicy Bypass -File tools/build_netal.ps1
    powershell -ExecutionPolicy Bypass -File tools/netal-test/run.ps1

安装 app/build/netalFull/CarDesk-NetaL-Desktop-1.7.3.apk（应用名：CarDesk 哪吒L桌面）。与旧版适配包使用同包名和调试签名，可覆盖安装。停车后先作为普通应用启动，确认返回原车桌面的方法再切换默认桌面。原车系统可能限制第三方 HOME、车辆服务和厂商权限。

## HZEP32 实车适配

原厂多窗口分配给桌面的窗口是 1314 × 1074；1.6.1 起保留原厂底部状态栏，系统让出底部 90 px 后实际内容区为 1314 × 984（见文末）。保留 1920 × 1080 等比画布，在足够高的窗口上方增加车况栏。原厂默认 HOME 保留。点击行驶状态卡片申请车速及能源权限，点击任一能源卡片进入原厂能量流。Android 11 固件中 CAR_VENDOR_EXTENSION、CONTROL_CAR_CLIMATE、CAR_TIRES 和 CAR_MILEAGE 均为签名或特权权限。普通安装时底栏温度显示 --，空调按钮转到原厂空调应用，360 按钮转到原厂全景应用。跳转本身不写车辆属性。

附件 HZ_GEAR_STATUS 的 1/2/3/4/5 对应 P/R/N/D/S。标准 GEAR_SELECTION 的 4 对应 P，不能直接套用厂商枚举。车速优先厂商值，其次使用标准 PERF_VEHICLE_SPEED 从 m/s 换算为 km/h。车外温度使用 HZ_OUTSIDE_TEMP 或 ENV_OUTSIDE_TEMPERATURE。车门区 1/4/16/64，尾门 1 为已关闭。车机标准能源接口同时返回油量与容量 15000、电量与容量 150000，与仪表不符，已排除。

特权通道仅对映射表内空调属性实现写入，不在普通 APK 中提权。原版 UI 保留 7 档风量和 31℃ 上限。双区极性、车窗位置含义与厂商单位待核对。请以原车仪表为准。
## 增程版能源数据

专用构建脚本给哪吒 L 包声明 DUMP 权限。Android 的该权限能访问多项系统诊断，绝非仅限车辆，普通安装默认不授予。本车已经车主授权实测。保留授权后，桌面自行执行只读的 dumpsys -t 4 car_service --hal，不要求电脑常连。仅在内存中筛选下表五项可用的全局属性，原始诊断输出不落盘、不上传。车辆通道连接期间约 16 秒采样一次。诊断返回的是车辆服务中最后一次上报的事件，不能保证各项同时更新。缺失项显示未知，综合续航只在油电两项都可用时求和。

| 仪表项 | HZ 属性 | 十进制 ID | 首次核对 |
| --- | --- | --- | --- |
| 动力电池 | HZ_STATE_CHARGE | 559941152 | 53.2%，取整 53% |
| 油量 | HZ_FUEL_LEVEL_ESTIMATED | 557846418 | 31% |
| 纯电续航 | HZ_RESIDUAL_ODOMETER | 557844019 | 160 km |
| 燃油续航 | HZ_PURE_FUEL_RES_MILAGE | 559941121 | 274 km |
| 仪表总里程 | HZ_ICU_ODOMETER | 559941208 | 31008.3 km |

核对时原厂处于动态续航模式。上述样本仅用于测试，不是默认值。未用慢充 CP、小电瓶 SOC、油箱升数估算动力电量。原厂空调、能量流已在 HZEP32 上验证能从桌面打开，未执行控制写入。

如需收回授权，在已连接本车的电脑执行以下命令。撤销后专用能源读数将不可用，点击能源卡仍可进入原厂能量流。

    adb -s 10.0.0.2:15555 shell pm revoke --user 0 com.cardesk.netal android.permission.DUMP
## HZEP32 默认桌面和分屏实测

Android 用户 0 的 HOME 解析可以切换到 CarDesk，标准 MAIN + HOME 请求会启动它。短按 Home 的系统日志显示 PhoneWindowManager.handleShortPressOnHome → launchHomeFromHotKey → startDockOrHome，随后系统 UID 1000 显式启动原厂 MainHomeActivity。测试后恢复原厂默认项。

主屏 display 0 的左侧父任务为 split-screen-primary，右侧父任务为 split-screen-secondary，右侧边界为 (600,6) 到 (1914,1080)。显式 fullscreen、指定主屏和任务类型、调整 CarDesk 任务边界，均未改变 LauncherView 的 1314 × 1074 实际尺寸。分屏管理器日志记录 reparentSecondary。display 1 是副驾屏，不能移用。

原厂桌面资源中的“进入全屏模式”属于 ExoPlayer，另一个 fullscreen_hint 只控制系统状态栏。未找到公开支持的第三方应用退出分屏入口。不要以子任务的 fullscreen 标记判断成功，应同时核对父任务边界、实际 View 尺寸及主屏截图。

## 哪吒互联、APP_HJ 和布丁对照

2026-12-23 在 HZEP32 上，哪吒互联的应用控制 → 全屏应用管理已启用。加入 com.cardesk.netal 后，FullscreenAutoHelper 报告切到仅副窗口并隐藏主窗口，global 的 primaryShowing 也变为 0。但温启动、冷启动和实际截图都仍为左右分屏，LauncherView 仍是 1314 × 1074。已从名单中移除 CarDesk，复查 primaryShowing、secondaryShowing 均为 1。不要用这两个设置值替代窗口实测。

APP_HJ-master 的 netamade-porting/code/repl_engine/src/repl/ReplacementEngine.java 第 9972 至 10038 行实现主页回跳。检查前台是否为原厂 launcher 或 netahome，满足开关和最小时间间隔时拉起美式 HomeActivity。该逻辑不会改变默认 HOME，也不负责窗口尺寸。该文件第 392 至 453 行另有基于 SurfaceView 和 WindowManager 的浮层宿主。项目文档将“乾坤视窗”列为依赖浮层和应用投屏的功能，不能当成该车实测通过的普通全屏 Activity。

布丁 UI 官网 2.2.8（com.sfcar.launcher，版本码 153）的清单声明 HOME、悬浮窗、使用情况访问及开机广播。资源 full_screen_switch_tip 说明该开关用来隐藏导航栏和状态栏。清单和文案不足以证明该版本如何处理哪吒原厂分屏，也不能判定过去安装的版本。

可考虑将 CarDesk 的主屏返回与全屏显示拆成独立实验。原厂返回检测应仅关注用户 0、显示屏 0 前台切换，不依赖多条 mResumedActivity 的先后顺序。保留返回原车及暂停选项，避免轮询反复拉起、覆盖倒车影像或系统提示。全屏实验先通过被动窗口测量验证尺寸，保留原有分屏布局作为回退。

## 1.6.1 分屏底部状态栏修复

原车底部状态栏由 `com.hozonauto.netahome` 的 `Launcher NavBar` 窗口承载（1920 × 90，屏幕 y=990..1080，类型 NAVIGATION_BAR）。1.6 及之前 `MainActivity.hideSystemUi()` 对哪吒 L 也设置了 `HIDE_NAVIGATION`、`LAYOUT_HIDE_NAVIGATION` 和 `IMMERSIVE_STICKY`，把该窗口一并隐藏；CarDesk 窗口仍按 1314 × 1074 排版，底栏落到 y≈962..1018，与原车状态栏区域重叠。

1.6.1 在 `com.cardesk.netal` 包内只保留顶部状态栏隐藏（`FULLSCREEN | LAYOUT_FULLSCREEN | LAYOUT_STABLE`），不再隐藏导航栏。2026-12-23 在 HZEP32 实车验证：`Launcher NavBar` 恢复显示，CarDesk 内容区由系统让出底部 90 px 变为 1314 × 984，`LauncherView.onSizeChanged` 自动按新高度重算车况栏与 1920 × 1080 等比画布，桌面底栏整体停在原厂状态栏上方，互不遮挡；设置页点击坐标正常，原厂状态栏主页键可正常切回原厂桌面。其他包名（原项目车机）仍使用原来的沉浸式全屏逻辑。

## 1.7 原厂分屏协议全屏

HZEP32（`ro.hozon.car.code=5`）的原厂全屏不是普通 Activity 全屏标志，而是定制 framework 的分屏状态协议。反编译设备上的 `services.jar`、`framework.jar` 与 `SplitScreenManager.apk` 得到完整链路：

1. `WindowManager.LayoutParams` 新增公开隐藏字段 `splitState`（`WindowManager.SplitState`：`SPLIT_ON=0`、`SPLIT_OFF=1`、`SPLIT_SELF=2`）。
2. 修改窗口属性后调用 `window.setAttributes(lp)`，`ViewRootImpl.setLayoutParams` 检测到该字段变化会调用 `IWindowManager.setSplitState(lp, pkg, displayId, userId, 1)`。
3. `WindowManagerService.setSplitState` 更新系统属性 `hozon.car.ihuscreen.split.state`（ON / OFF / SELF），并通过 `IActivityManager.splitStateChange` 回调。
4. `SplitScreenManagerService.onSplitChanged` 在 state=1/2 时调用 `SplitPlatform32.disableSplit`：把 secondary 根任务边界从 `(600,6)-(1914,1080)` 扩到 `(0,0)-(1920,1080)`，60 ms 后隐藏 primary 根任务的 Surface（即原厂左栏）。state=0 时调用 `enableSplit` 恢复左右边界并重新显示 primary。

实车验证（2026-12-23）：向 CarDesk 窗口属性写入 `splitState=2` 后 `WindowManager` 日志出现 `setSplitState ... pkgsplitState:2` → `onSplitChanged ... splitState=2` → `disableSplit`，`dumpsys window` 中 CarDesk 窗口由 `[600,6][1914,1080]` 变为 `[0,0][1920,1080]`，请求尺寸 1314×1074 → 1920×1080；写回 `splitState=0` 后 `enableSplit`，CarDesk 仍留在右侧分屏，无需重启或切走桌面。按原车 Home 键、或从全屏启动其他应用时，原厂 launcher/新前台 Activity 的 `onPostResume` 也会自动发 `splitState=0` 恢复分屏。

1.7 在 NetaStrip 右侧增加「进入全屏」按钮（`MainActivity.setNetaFullscreen(true)` → `splitState=2`），全屏时在顶部显示「退出全屏」浮层按钮（→ `splitState=0`），并在 `onStop` 时自动收回全屏请求，避免下次从原厂桌面进入时残留全屏状态。设置齿轮、驾驶模式胶囊等点击坐标已在全屏下实测正常。隐藏字段通过反射读取/写入，不需要 root 或额外系统权限。

调试时可用 `am start -n com.cardesk.netal/com.cardesk.launcher.MainActivity --ei neta_split_state 2`（或 `0`）直接切换，日志关键字 `CarDesk/App 哪吒分屏状态写入`、`WindowManager setSplitState`、`onSplitChanged`。

## 1.7.1 全屏桌面隐藏原厂底部状态栏

作为桌面使用时不再保留原厂底部状态栏：

- 进入全屏（`splitState=2`）时，哪吒 L 包同时切回沉浸式全屏标志（`HIDE_NAVIGATION | LAYOUT_HIDE_NAVIGATION | FULLSCREEN | LAYOUT_FULLSCREEN | IMMERSIVE_STICKY`），原厂 `Launcher NavBar`（1920 × 90）与顶部状态栏一并隐藏，CarDesk 实际铺满 1920 × 1080，画布 1:1 显示，不再有 80 px 左右留白。
- 退出全屏（`splitState=0`）或离开桌面回到原厂分屏时，恢复只隐藏顶部状态栏的标志，原厂底部状态栏重新显示，分屏仍按 1314 × 984 布局。
- 用户点击「进入全屏 / 退出全屏」的选择会记入偏好 `neta_fullscreen_enabled`。选择全屏后，每次回到 CarDesk（包括按 Home 后重新打开）都会自动进入全屏；点击「退出全屏」后则恢复默认分屏启动。`onStop` 只收回当前窗口的全屏协议状态，不改变用户偏好。

2026-12-23 HZEP32 实测：全屏时 `Launcher NavBar` `isReadyForDisplay=false`、窗口 `[0,0][1920,1080]`，截图确认底部原厂状态栏消失且 CarDesk 底栏贴底铺满；按 Home 后原厂分屏与底部状态栏恢复；重新打开 CarDesk 自动回到沉浸全屏；点击「退出全屏」后回到 1314 分屏，再次 Home 后重新打开仍保持分屏。

## 1.7.2 哪吒 L 功能键适配

原项目 Dock 的 360 与空调按键使用原项目车控通道（`set360` / 空调属性写入），哪吒 L 普通安装没有 `CAR_VENDOR_EXTENSION` / `CONTROL_CAR_CLIMATE` 权限，写入必然失败。1.7.2 按功能逐项改走原厂可用入口：

- **360 影像**：原厂桌面点全景时发送受保护广播 `hozon.intent.action.START_AVM`（`sourceType=2`，包 `com.hozonauto.panoramic.avm`），普通应用发送会被 AMS 拒绝：`Permission Denial: not allowed to send broadcast hozon.intent.action.START_AVM`。该广播最终启动的 `com.hozonauto.panoramic.avm/.EpJ3SplitMainActivity` 在 Manifest 中 `exported=true`，因此 CarDesk 改为显式 `startActivity`（带 `sourceType=2` 与 `NEW_TASK`）。原先把 360 按钮指向 `com.hozonauto.panoramic/.MainActivity` 是 APA 自动泊车引导，且从 CarDesk 拉起会立刻 `moveTaskToBack` 返回桌面，不是 360 影像。Dock 360、车况页 360、场景快捷车控的 `CAM_360` 与全局 Dock `camera360` 动作统一走 `openCam360()` → 哪吒 L `openNetaAvm()`。
- **空调、座椅、除霜类按键**：Dock 电源 / 温度± / 风量 / A/C / AUTO / 内外循环 / 前后除霜原本已有 `openNetaClimate()` 回退；本次把场景首页「快捷车控」卡片（主驾加热、主驾通风、最大风挡及可配置的 `SEAT_*`、`MAX_FAN`、`HVAC_*`、`DEFROST_*`）与车况页「空调」入口也统一改为无特权时直接拉起原厂 `com.hozonauto.hvac`，不再出现“写入空调属性失败”后无反应。
- **原厂设置入口**：`openNativeSettings()` 优先尝试哪吒 L 的 `com.hozon.settings`，再尝试原项目 `com.ecarx.settings`；都不可用时才回退 CarDesk 设置页。
- **应用列表**：Dock「应用」键在分屏与全屏下均实测打开应用抽屉，应用图标可正常拉起对应应用；「分屏」键切换页面、「首页/返回」键收起浮层并回首页实测正常。

2026-12-23 HZEP32 实测（1.7.2）：全屏点击 360 → 日志 `CarDesk/Cam360 哪吒 L：启动原厂 360 影像` → `com.hozonauto.panoramic.avm/.EpJ3SplitMainActivity` 前台显示 360 全景画面（见 `docs/neta-l/avm360.png`），点左上角 X 返回 CarDesk；分屏点击 360 同样拉起 AVM；点击首页「主驾加热」→ `快捷应用启动 pkg=com.hozonauto.hvac` 并显示原厂空调页；点击 Dock 电源同样拉起原厂空调；分屏与全屏点击应用键均弹出全部应用列表。

## 1.7.3 应用名与 APK 命名

- 哪吒 L 专用构建的应用显示名改为 **CarDesk 哪吒L桌面**（`tools/build_netal.ps1` 生成 Manifest 时替换 label，不改动原版资源共享的 `strings.xml`）。
- APK 输出文件改为 `app/build/netalFull/CarDesk-NetaL-Desktop-<版本>.apk`，当前为 `CarDesk-NetaL-Desktop-1.7.3.apk`；版本号 `1.7.3-netaL`（versionCode 5011）。
- README 顶部补充哪吒 L 适配版说明、构建命令、截图与已知限制；截图存放于 `docs/neta-l/`。
