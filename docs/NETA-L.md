# 哪吒 L · 原版 CarDesk

使用原版 app/src/main 的 MainActivity、LauncherView、资源及全部 Kotlin 源码。包名 com.cardesk.netal 选择 NetaLGateway。设置中选择自动或真实车辆，手动选择模拟仍会进入原版模拟通道。此前 app/src/netaL 的独立精简入口不参与构建。

Windows 工程根目录执行以下命令。需要 JDK 17、Android SDK 35、Build Tools 35.0.0、本机 Gradle 8.9 缓存和默认调试密钥。构建脚本使用 SDK 工具直接编译，targetSdk 29。

    powershell -ExecutionPolicy Bypass -File tools/build_netal.ps1
    powershell -ExecutionPolicy Bypass -File tools/netal-test/run.ps1

安装 app/build/netalFull/CarDesk-NetaL-Desktop-2.1.13.apk（应用名：CarDesk 哪吒L桌面）。与旧版适配包使用同包名和调试签名，可覆盖安装。停车后先作为普通应用启动，确认返回原车桌面的方法再切换默认桌面。原车系统可能限制第三方 HOME、车辆服务和厂商权限。

## 1.8.0 参考 uni-launcher-neta 的特权能力适配

参考公开项目 [wudishiduomojimo324/uni-launcher-neta](https://github.com/wudishiduomojimo324/uni-launcher-neta)（哪吒 HZEP32 适配，Apache-2.0 上游 UNI 桌面的 smali 补丁工程），在 CarDesk 中补齐特权安装所需文件与 HZ VHAL 属性映射。

### 代码改动

- **HZ VHAL 属性扩展**（`NetaLGateway`）：
  - 座椅加热 `HZ_SEAT_HEAT_SET 0x25400567` / 座椅通风 `HZ_SEAT_VENT_SET 0x25400566`（area 1=主驾、4=副驾，level 0..3），接入 HvacIds 读写与主副驾轮询；
  - 胎压 `HZ_BDCS4_TYRE_PRESSURE 0x2161057f`（float[4] kPa，按 CarDesk 口径 /100 显示 bar）；
  - 距保养 `HZ_VEHICLE_REMAIN_KM 0x214006b0`、PM2.5 `HZ_HVAC_PM25_STATUS 0x214005fe`；
  - 车速备用通道 `HZ_SPEED_STATUS 0x2160064d`（float km/h）；
  - 空调/风扇/温度等既有 HZ ID 与 uni 表一致：`HZ_HVAC_POWER 0x2140051b`、`AC 0x21400517`、`AUTO 0x21400515`、`CYCLE 0x2140051a`、`DUAL/SYNC 0x21400516`、`BLOWER_SET 0x2140051c`、`TEMP_SET 0x2560051f`（float，C，16..31）、`TEMP_PLUS/MINUS 0x25400520/521`、`BLOWER_PLUS/MINUS 0x2140051d/1e`、`DRIVE_MODE_SET 0x2140062a`（1=ECO,2=SPORT,3=COMFORT）。
- **普通安装回退不变**：`LauncherView` 通过 `INTERNAL_SYSTEM_WINDOW` 权限判断是否启用原版画中画；无权限时导航卡仍是「打开原厂地图导航」。`openNetaClimate()` 在未获 `CONTROL_CAR_CLIMATE` 时打开原厂空调，获权后走 `NetaLGateway` 直接读写。**1.8.1 实车确认本 ROM 的 `INTERNAL_SYSTEM_WINDOW` 是纯 signature 权限，privapp 白名单拿不到，因此画中画仍走回退。**
- **全局 Dock 层级**：1.8.0 原设计为特权安装后使用 `TYPE_NAVIGATION_BAR_PANEL(2024)`；实车发现 `INTERNAL_SYSTEM_WINDOW` 为纯 signature 无法授予，2024 添加被系统拒绝。1.8.1 改为通过自带的 `AccessibilityService` 取得 `TYPE_ACCESSIBILITY_OVERLAY(2032)` 的 WindowToken（层级 31 > 原厂 `Launcher NavBar` 的 24），见下文 1.8.1 节；任何情况下失败仍回退 `TYPE_APPLICATION_OVERLAY(2038)`。
- **构建注入权限**：`tools/build_netal.ps1` 为哪吒包补充 `WRITE_SECURE_SETTINGS`、`READ_FRAME_BUFFER`、`ACTIVITY_EMBEDDING`、`MANAGE_ACTIVITY_STACKS`、`SET_APPOP`、`REAL_GET_TASKS`、`CAR_TIRES`、`CAR_MILEAGE`、`CAR_ENERGY_BATTERY`、`CAR_DYNAMICS_STATE` 等清单权限。
- **系统部署资产**：
  - [system-patch/privapp-permissions-com.cardesk.netal.xml](../system-patch/privapp-permissions-com.cardesk.netal.xml)（参考 uni 白名单，包含 `INTERNAL_SYSTEM_WINDOW`、`CAR_VENDOR_EXTENSION`、`READ_FRAME_BUFFER`、`WRITE_SECURE_SETTINGS` 等）
  - [system-patch/hiddenapi-package-whitelist-cardesk-netal.xml](../system-patch/hiddenapi-package-whitelist-cardesk-netal.xml)（单独文件放 `/system/etc/sysconfig/`，不改设备已有 hiddenapi 白名单）
  - [tools/push_netal_system_app.ps1](../tools/push_netal_system_app.ps1)（检查 root、尝试 remount 并探测 `/system` 可写后推送 APK/白名单，提示手动重启）

### 1.8.0 当时状态（历史）

2026-12-24 解除 verity 前在 HZEP32（`adb shell` 为 uid 0、SELinux Permissive、`ro.control_privapp_permissions=log`、`ro.boot.veritymode=enforcing`）：
- 普通安装 1.8.0 APK 成功，媒体监听授权仍保留，全屏桌面正常，无回归；
- `/system` 只读（`mount -o remount,rw /` 返回 read-only），`push_netal_system_app.ps1` 探测后安全退出（exit 3），未对系统分区做任何修改；
- 之后完成解除 verity 与特权实装，结果见下一节 1.8.1。

## 1.8.1 特权实装、空调直写与全局 Dock

### 系统可写与特权安装

2026-12-24 在本车执行 `/system/bin/set-verity-state 0` 并重启后：
- `ro.boot.veritymode=disabled`，`mount` 显示 `/system` 为 overlayfs，`upperdir=/mnt/scratch/overlay/system/upper`，可写；`tools/push_netal_system_app.ps1` 内已增加 `mount -o remount,rw /system`；
- 推送 1.8.1 APK（versionCode 5035）到 `/system/priv-app/CarDeskNetaL/CarDesk.apk`，并推送 privapp 权限 XML 与 hidden API 白名单后重启；
- `pm path com.cardesk.netal` 为 `/system/priv-app/CarDeskNetaL/CarDesk.apk`，`dumpsys package` 显示 `PRIVILEGED` / `SYSTEM`；
- 已授予：`CONTROL_CAR_CLIMATE`、`CAR_VENDOR_EXTENSION`、`CAR_TIRES`、`CAR_MILEAGE`、`CAR_DYNAMICS_STATE`、`CAR_ENERGY`、`CAR_ENERGY_BATTERY`、`ACTIVITY_EMBEDDING`、`WRITE_SECURE_SETTINGS`、`SYSTEM_ALERT_WINDOW`、`MEDIA_CONTENT_CONTROL`、`REAL_GET_TASKS`、`DUMP` 等；
- 本 ROM 仍为纯 signature、privapp 白名单无法授予：`INTERNAL_SYSTEM_WINDOW`、`READ_FRAME_BUFFER`、`MANAGE_ACTIVITY_STACKS`、`SET_APPOP`。`INTERNAL_SYSTEM_WINDOW` 未授予也是 2024 面板与画中画不可直接使用的原因。

### 空调 / 座椅直接写与 HZ 直读

- 1.8.0 直接写失败根因：Android 11 的 `ICarProperty.setProperty` 签名是 `(CarPropertyValue, ICarPropertyEventListener)`，旧反射查找单参数方法抛 `NoSuchMethodException`；
- 1.8.1 改为优先调用 `CarPropertyManager.setIntProperty/setFloatProperty`，不可用时再按带 listener 的两参数 AIDL 兜底；
- 1.8.1 纯 system APK 实车验证（停车 P 挡）：
  - 主驾温度 +：`[EVT] Dock 按键点击 key=temp+` → `写入空调温度 ... celsius=26.0 ... ok=true` → `车控写入成功 op=温度 channel=netal ok=true`，Hvac 状态回读 `temp=26.0/24.0`；
  - 主驾温度 − 与电源关闭同样返回 `ok=true`，电源最终 `power=false`；
  - `pm grant` 的 `DUMP`、`RECORD_AUDIO`、`appops SYSTEM_ALERT_WINDOW` 与通知监听授权在重启后保留；
- 增程能源五项在特权包中直接读 HZ 属性并与 DUMP 结果合并；实车日志 `增程能源：电量=55 电程=164 油程=274 油量=31 里程=31008`（后续实测电量 56–68%、电程 167–202，随车辆状态变化），不再依赖诊断快照刷新；
- 胎压 HZ `0x2161057f` 实车界面显示 2.48 / 2.42 / 2.45 / 2.45 bar；PM2.5 `0x214005fe`、距保养 `0x214006b0` 已接入 `VehicleInfo` 读取，未单独做数值核对；座椅加热/通风已接入读写映射，未做通电动作测试。

### 全局 Dock（2032 无障碍悬浮层）

- 问题：`GlobalDockService` 的 2024 面板需要 `INTERNAL_SYSTEM_WINDOW`；退回 2038 时，`dumpsys window` 显示 2038 层 `121000`，低于原厂 `Launcher NavBar` 的 `241000`，会被原厂底栏盖住；
- 方案：新增 `NetaDockAccessibilityService`（不读取界面内容，`canRetrieveWindowContent=false`，仅用于取得系统分配的 `TYPE_ACCESSIBILITY_OVERLAY` token），`GlobalDockService` 用该 token 创建 2032 窗口；2032 层 `311000` 高于原厂 `241000`；
- 特权包持有 `WRITE_SECURE_SETTINGS` 时，自动把 `com.cardesk.netal/com.cardesk.launcher.core.dock.NetaDockAccessibilityService` 追加到 `enabled_accessibility_services` 并保留车机已有服务；开机若被系统清理或延迟绑定，前台服务每 5 秒低频重试并在 2032/2038 间切换；
- 实车验证：`dumpsys window` 的 `CarDesk 全局 Dock` 为 `ty=2032`、frame `[0,968][1920,112]`，在原厂空调应用上层显示且遮挡原厂底栏；点击全局 Dock 返回键可退出原厂空调回到 CarDesk，点击首页键可回原厂默认 HOME（遵循不修改默认 HOME 的约定）；截图见 `docs/neta-l/global-dock.png`；
- 普通安装或未启用无障碍服务时仍回退 2038，不会崩溃；如系统清理了无障碍列表，1.8.1 的重试会重新追加。手动关闭时可把该组件从 `enabled_accessibility_services` 中删除。

### 画中画仍未恢复

hidden API 白名单已安装（日志 `隐藏 API 豁免 result=已放开 pkg=com.cardesk.netal`），但 `ActivityStackSupervisor.isCallerAllowedToLaunchOnDisplay` 对非 `INTERNAL_SYSTEM_WINDOW` 调用方要求目标 Activity 声明可嵌入且具备 `ACTIVITY_EMBEDDING`；原厂地图/设置/空调等目标 Manifest 均未声明 `allowEmbedded`，且本车没有独立高德 App。因此导航页地图卡仍为「打开原厂地图导航」，单/双画中画当前不可用。需要平台签名、可授予 `INTERNAL_SYSTEM_WINDOW` 的固件或可嵌入的独立地图 App 才能恢复。

### 回退特权安装（1.8.1）

以下命令在已连接本车的电脑执行。若系统有 data 层更新包，先 `pm uninstall-system-updates com.cardesk.netal`；然后删除系统层文件、移除无障碍组件、清理全局 Dock 的 policy 并恢复 verity：

```
adb -s 10.0.0.2:15555 shell "mount -o remount,rw /system; rm -rf /system/priv-app/CarDeskNetaL /system/etc/permissions/privapp-permissions-com.cardesk.netal.xml /system/etc/sysconfig/hiddenapi-package-whitelist-cardesk-netal.xml"
adb -s 10.0.0.2:15555 shell "settings delete global policy_control"
adb -s 10.0.0.2:15555 shell "settings put secure enabled_accessibility_services 'com.aispeech.lyra.daemon/com.aispeech.unit.smartapp.model.AccessibilityActionService:io.github.netamade/io.github.netamade.core.service.CoreAccessibilityService:com.neta.isulewtools/com.neta.isulewtools.service.ForegroundAppMonitorService'"
adb -s 10.0.0.2:15555 shell "/system/bin/set-verity-state 1"
adb -s 10.0.0.2:15555 reboot
```

说明：原车恢复后原厂默认 HOME 未改动；`enabled_accessibility_services` 的原始列表以车机当前为准，以上为本次记录到的三项。`set-verity-state 1` 恢复 verity 后重启，overlayfs 写入层不再生效。

## 1.8.2 副驾屏（display 1 / user 10）覆盖原厂 Dock

### 问题定位

1. 副驾屏由 user 10 的 CarDesk 进程渲染，但 `GlobalDockService` 原先把 `getSystemService(WINDOW_SERVICE)` 的默认 display 当作目标，窗口实际创建在 **display 0**（`dumpsys window` 显示 `u10 CarDesk 全局 Dock mDisplayId=0`），副驾屏上根本没有收到全局 Dock；
2. 副驾屏原厂底栏是 `com.android.vicelauncher` 的 `BottomCarSystemBar`（`NAVIGATION_BAR`，display 1，`mBaseLayer=241000`）；即使窗口改到 display 1，2038 悬浮窗层级仍只有 `121000`，会被原厂底栏盖住；
3. 本车 `AccessibilityManagerService.currentUserId=0`，系统不会为副驾 user 10 绑定 `NetaDockAccessibilityService`，所以 user 10 进程自己拿不到 2032 token；之前 1.8.1 的 2032 只在主驾生效；
4. 副驾 user 10 的 CarDesk `MainActivity` 原先按分屏分支 `hideSystemUi()`（`netaFullscreen=false`），没有隐藏导航栏，CarDesk 自绘 Dock 停在 y≈890..966，原厂 `BottomCarSystemBar`（y=990..1080）仍露出。

### 1.8.2 改动

- **按用户选择目标屏幕**：`GlobalDockService.selectWindowDisplay()` 在 user 10 进程中选择首个非 0 在线 display（本车 display 1），用 `createDisplayContext(display)` 构造副驾屏 WindowManager 与视图；窗口、几何、`realSize()` 都改为针对该 display；`policy_control` 仍只由主驾 user 0 进程管理，避免副驾进程退出时清掉主驾策略。
- **副驾桌面全屏**：`MainActivity` 识别副驾屏（`displayId != 0`）后始终使用沉浸式全屏标志（`HIDE_NAVIGATION` 等），并把原厂 `splitState` 写入短路为不执行，避免副驾进程误改主驾分屏状态；副驾 CarDesk 的 Dock 因此落到屏幕底部，覆盖原厂 `BottomCarSystemBar`。
- **主驾 AccessibilityService 同时提供 display 1 的 token**：user 0 的 `NetaDockAccessibilityService` 在 `onServiceConnected()` 中除默认屏外，对每个非 0 在线 display 调用 `createDisplayContext(display)` 并反射读取其 `WindowManager` 的 `mDefaultToken`，存入按 displayId 索引的 token 表。
- **跨用户 token 传递**：`build_netal.ps1` 增加 `INTERACT_ACROSS_USERS` 权限请求，privapp 白名单同步加入（1.8.2 实车已确认该权限为 `granted=true`，而 `INTERNAL_SYSTEM_WINDOW` 仍不可授予）；新增 `NetaTokenReceiver`（`exported=true`，由同签名自定义权限 `com.cardesk.netal.permission.CROSS_USER_TOKEN` 保护）与 `NetaCrossUser`：user 10 启动后每 5 秒用 `sendBroadcastAsUser(..., user 0)` 请求 display 1 token，user 0 回复后 user 10 用该 token 在本进程、display 1 上创建 `TYPE_ACCESSIBILITY_OVERLAY(2032)` 窗口；
- **副驾失败保护**：若 2032 添加失败，记录失败 token 并进入 60 秒冷却，退回 2038 时不把残缺的 2038 Dock 显示在副驾屏（避免只露出 22px）；`window.type=2032` 成功后正常显示，其余 1.8.1 逻辑不变。
- **版本**：`1.8.2-netaL`（versionCode `5015`），APK `app/build/netalFull/CarDesk-NetaL-Desktop-1.8.2.apk`。

### 验证状态（重要）

- 车机下电前已验证：user 0 的 `AccessibilityService` 通过 `createDisplayContext(display 1)` 能在副驾屏创建 `TYPE_ACCESSIBILITY_OVERLAY(2032)` 窗口，实测红色测试层在副驾屏上覆盖了原厂 `BottomCarSystemBar`（layer 31 高于 24）；
- 已确认 `INTERACT_ACROSS_USERS` 在本车 privapp 白名单下可授予（`granted=true`）；
- **尚未完成最终整包实车复核**：1.8.2 发布时车机已下电，因此“跨用户广播传 token + user 10 在 display 1 创建 2032 窗口 + 副驾全屏布局”的完整链路需下次上电后推送 1.8.2 复测确认。若跨用户 token 被系统拒绝，日志会记录 `全局 Dock 窗口（type=2032 display=1）添加失败，退回 2038 悬浮窗`，副驾屏将保持原厂底栏且 CarDesk 桌面仍由全屏布局隐藏原厂栏。

## 1.8.3 全局 Dock 主页键、状态栏电量与蓝牙/WiFi 控制

### 问题与根因

1. **全局 Dock 主页键回到原厂桌面**：`GlobalDockService.goHome()` 发送的是隐式 `Intent(ACTION_MAIN) + CATEGORY_HOME`；本车默认 HOME 是原厂 `com.hozonauto.launcher`，所以桌面不在前台时点主页键会被系统解析到原厂桌面，而不是 CarDesk；
2. **右上角只有油量没有电量**：`ShellStatusBar` 只接收 `VehicleInfo.fuelPercent`；哪吒增程版的动力电池电量已经由 `NetaLGateway` 读到 `NetaEnergy.batteryPct`（HZ 属性 `0x21600620`），但没有接入状态栏绘制；
3. **蓝牙图标点击无反应、没有 WiFi 控制入口**：`ShellStatusBar.onTouchEvent` 只处理左上设置齿轮和驾驶模式胶囊两块命中区，右上角连接图标没有命中矩形和回调；WiFi 只在「已连接」时才出现（`SystemStatusPolicy`），本车 WiFi 开着但未连接时界面上完全没有 WiFi 入口。

### 1.8.3 改动

- **主页键**：`MainActivity` 新增 `ACTION_HOME`；`GlobalDockService.goHome()` 改为通过 `toLauncher(ACTION_HOME)` 显式拉起 CarDesk `MainActivity`（`singleTask`）并由 `LauncherView.handleGlobalDockAction("home")` 调用 `handleExternalHome()`，收起抽屉/设置/车况/空调/最近任务等浮层并回到首页；桌面已在前台时仍走进程内直发避免闪烁。
- **状态栏电量**：`ShellStatusBar` 新增 `batteryPercent` / `batteryVisible`，在油量左侧绘制电池图标（按百分比填充）+ 电量百分比；`LauncherView.refresh()` 用 `info.netaEnergy?.batteryPct` 赋值，哪吒 L（或已有 `netaEnergy`）显示；`Prefs.statusShowBattery` 与设置页「显示电量」开关控制显隐。
- **蓝牙 / WiFi / 热点控制**：右上角蓝牙、WiFi（含热点）图标绘制时记录命中矩形并支持按压缩放；未连接 WiFi / 关闭蓝牙时仍绘制弱色占位图标（WiFi 占位画完整弱色弧线，蓝牙占位沿用弱色图标），保证始终有点击入口；点击回调经 `LauncherView.openSystemSetting()` 启动 `android.settings.BLUETOOTH_SETTINGS` / `WIFI_SETTINGS` / `AP_SETTINGS`，在本车解析到 `com.hozon.settings/.MainActivity`，失败时回退显式组件并 toast。
- **构建脚本**：`tools/build_netal.ps1` 自动从本机 Gradle/Kotlin 缓存选择 `kotlin-compiler-embeddable` 与 `kotlin-stdlib`，自动选择已安装的最高 Build Tools / Android Platform；版本 `1.8.3-netaL`（versionCode `5016`）。
- **版本**：`1.8.3-netaL`（versionCode `5016`），APK `app/build/netalFull/CarDesk-NetaL-Desktop-1.8.3.apk`。

### 验证状态

- Kotlin 编译、aapt2 资源链接、d8 与 apksigner 校验通过，产出 `CarDesk-NetaL-Desktop-1.8.3.apk`；
- 车机安装与实车交互验证：待车机重新上电后执行推送并复核（全局 Dock 主页键、右上角电量显示、蓝牙/WiFi 图标点击打开原厂设置页）。

## 1.8.4 在线更新源切换到 NAS

### 更新地址与归档

- 更新地址改为 EasyTier 私网 NAS：正式版 `https://10.0.0.1:9443/cardesk/stable/update.json`，开发版 `https://10.0.0.1:9443/cardesk/preview/update.json`；
- App 端 `AppUpdate` 固定只访问该 NAS 地址，使用内置 `assets/nas-ca.crt` 作为唯一受信 CA（复用 NAS 现有 `server.crt` / `server.key`，证书 SAN 含 `10.0.0.1`），TLS 失败不回退系统信任链；下载地址必须位于 `https://10.0.0.1:9443/` 下，继续校验大小与 SHA-256；
- NAS 归档路径（与车载工作台 `releases/android` 同样的发布思路）：`/vol1/1000/car-nas-workbench/releases/cardesk/<channel>/`
  - `update.json`：当前激活清单（CARDesk 清单格式，含 `version` / `versionCode` / `apk.url` / `size` / `sha256`）；
  - `versions/<versionCode>/CarDesk-NetaL-Desktop-<version>.apk`：不可变版本归档；
  - `versions/<versionCode>/update.json`、`SHA256SUMS`；
  - `history.json`：发布/升级历史；
  - `.staging/<txn>/`：上传暂存。

### NAS 服务与发布脚本

- 新增 `tools/cardesk_update_server.py`（NAS 上运行的只读 HTTPS 服务，监听 `10.0.0.1:9443`），仅提供 `/healthz`、`/cardesk/<channel>/update.json` 与 `versions` 下 APK，拒绝目录列表与路径逃逸；
- 新增 `tools/activate_cardesk_release.py`：在 NAS 宿主机校验暂存清单/APK、归档不可变版本、追加历史并原子替换 `update.json`；
- 新增 `tools/publish_nas.ps1`：通过 SSH 密钥上传暂存并激活，默认宿主 `10.0.0.1`、用户 `admin`、根路径 `/vol1/1000/car-nas-workbench/releases/cardesk`；
- `tools/build_netal.ps1` 构建完成后默认调用 `publish_nas.ps1` 推送到 NAS（本地调试可传 `-SkipNas`）；
- NAS 上 `tools/start_cardesk_update_server.sh` 启动服务，并已加入 admin 用户 `crontab @reboot` 保证重启后自动拉起。

### 验证

- 1.8.4 APK（versionCode `5017`，SHA-256 `7982f82dcee4cc943a70acbb9941725012e76b40725b5b03c4782121b1e94b8f`）已通过 `publish_nas.ps1` 发布到 NAS `releases/cardesk/stable/versions/5017/`；
- 从本机经 EasyTier 访问 `https://10.0.0.1:9443/healthz`、`/cardesk/stable/update.json` 与 APK 下载均通过 CA 校验，下载文件大小与 SHA-256 与清单一致；
- 车机端在线更新（1.8.4）待车机上线后实车点击「检查更新」复核。

## 1.8.5 自绘蓝牙 / WiFi 网络控制弹窗

- 状态栏右上角蓝牙、WiFi、热点图标改为打开 CarDesk 自绘「网络与连接」弹窗（`NetworkControlDialog`），不再跳转 `com.hozon.settings` 原厂设置页；
- 蓝牙页：开关蓝牙（`BLUETOOTH_ADMIN/PRIVILEGED`）、扫描附近设备、查看已配对设备、点击连接/断开（通过 A2DP/HEADSET Profile 反射）、未配对设备点击配对（`createBond`）；
- WiFi 页：开关 WiFi（`OVERRIDE_WIFI_CONFIG/NETWORK_SETTINGS`）、扫描附近网络、已保存网络直接连接/断开、未保存加密网络在弹窗内输入密码后默认 WPA/WPA2 连接，页面底部含个人热点开关；
- 新增 `ConnectivityController` 统一封装蓝牙 / WiFi 系统服务调用；`privapp-permissions-com.cardesk.netal.xml` 同步补充 `BLUETOOTH_PRIVILEGED`、`NETWORK_SETTINGS`、`OVERRIDE_WIFI_CONFIG`，AndroidManifest 补充 `BLUETOOTH_ADMIN` 等权限；
- 版本：`1.8.5-netaL`（versionCode `5018`）。车机离线，实车开关与连接效果待上线后复核。

## 2.1.13 测试基建：随机测试 / 长稳 / 状态矩阵 / 关键不变量单测

- 新增 `tools/fuzz_netal.ps1`：实车安全随机操作（默认避开会改车控/设置的随机坐标，`-Chaos` 可全屏随机），覆盖顶栏反馈、设置/能量/车辆/空调/抽屉/网络/快速车控弹窗开合、地图拖动越界与缩放/搜索、边缘坐标、快速连点；定时检查进程存活与 crash/ANR/手势异常日志，失败自动保存 logcat/crash/window/accessibility/package 与截图。
- 新增 `tools/soak_netal.ps1`：长稳循环（默认每 30 秒一轮、持续 2 小时），重复开合浮层、地图拖动、缩放、每 5 轮切日夜，输出 `metrics.csv`（PID/焦点/内存/版本/无障碍崩溃态）与每轮截图；失败自动归档，可 `-RestartOnFailure` 重启后继续观察。
- 新增 `tools/run_unit_tests.ps1`：纯 JVM 秒级单测（无需 Robolectric），直接复用 `build_netal.ps1 -SkipNas` 产出的 `home.jar`；当前 113 项通过。
- 新增 `app/src/test/java/com/cardesk/launcher/core/NetaInvariantTest.kt`：覆盖油箱锁 0/1 语义往返、按摩 0~3 档与循环、Wi-Fi 仅开启≠已连接、画中画负数/越界/NaN 触摸坐标夹紧、蓝牙媒体标题换歌策略、快捷车控 1~4 去重边界。
- 抽取可测试纯逻辑：`NetaSignalSemantics`、`SystemStatusPolicy.wifiConnectedState`、`MediaTitlePolicy`、`PipGestureGeometry`；生产路径保持原行为不变。
- 新增 `docs/neta-test-matrix.md`：状态维度、20 组两两组合基线、不变量清单与命令说明；新增 `tools/run_guards_netal.ps1` 一键门禁（构建 + 单测，`-WithDevice` 追加随机/长稳）。
- 实车验证脚本本身：`fuzz_netal.ps1 -MaxActions 12` 与 `soak_netal.ps1` 已跑通并正确归档；车机离线时快速失败不挂起。
- 版本：`2.1.13-netaL`（versionCode `5040`）。

## 2.1.12 实车体验问题集中修复（顶栏 / Dock / 空调 / 定位 / 地图触摸）

- **油箱锁**：实车属性 `HZ_OIL_CAP` 0=锁止、1=解锁；修正 `NetaLGateway.oilCapLocked/setOilCapLocked` 取反，亮起表示已解锁/油箱盖可开，熄灭表示锁止。
- **重复入口**：右下 Dock 移除与左侧 P 挡卡重复的后视镜/尾门/油箱锁，以及过大的“氛围灯 / 舒适 / 能量中心”纯文字列；改为展示 `SceneQuickControls` 中用户配置的 1~4 个快捷车控图标（图标 + 小标签 + 激活高亮），点按执行同一套快捷车控；控制中心弹窗文案同步改为“显示在首页右下 Dock 中”。
- **设置键与顶栏**：顶栏右侧新增齿轮设置按钮；夜视镜/安全带图标点击提示；灯光、驾驶辅助、时钟、麦克风、音量、无线充电、通知各有独立反馈，不再乱跳车况页；电池图标内直接显示当前电量百分比（75 等）。
- **Wi-Fi/蓝牙**：Wi-Fi 已连接改用 `ConnectivityManager.getNetworkCapabilities(activeNetwork)` 的 TRANSPORT_WIFI 判定，仅开启未连接不再显示为已连接；未连接/未开启状态进一步弱化颜色。`LauncherView` 缓存最近一次状态快照并在换肤重建后回灌 `statusBar/navPage`，修复手动切日夜后 Wi-Fi/蓝牙变未知态。
- **蓝牙音乐**：蓝牙媒体不再套用“上一首稳定优先”拦截，标题变化（同歌手换歌/歌手为空）即时生效；`refresh()` 以 `MusicController.track` 为权威源。
- **空调按摩**：实车按摩强度 `0x25400570`（4=关闭、1..3 档），界面改为单个“按摩”胶囊 + 三格档位条，与加热/通风一致；`cycleSeatMassage` 按 关→1→2→3→关 循环，修复默认显示“按摩3 强度中”。
- **网络弹窗**：`DialogSheet` 遮罩背景可点击，点击弹窗外任意区域即关闭（所有同基类弹窗生效）。
- **定位桥接**：`INSTALL_LOCATION_PROVIDER` 已授权但 `addTestProvider("gps")` 还受 `android:mock_location` appop 限制；安装/直装脚本增加 `appops set com.cardesk.netal android:mock_location allow`。桥接先缓存系统 `lastKnownLocation`，替换测试 gps provider 后周期性注入当前时间戳位置（含卫星数/载噪比 extras）；室内无 GNSS fix 时高德也能稳定拿到新位置，“定位问题诊断”不再出现。
- **地图触摸**：修复手势路径负数坐标导致 `GestureDescription` 抛 `Path bounds must not be negative` 崩溃；单指拖动改为 `StrokeDescription.continueStroke` 连续流式手势（按触摸事件时间分块 16~48ms 连续派发），点击缩短为 40ms；双指缩放也做坐标裁剪与异常保护。
- **地图裁切**：画中画虚拟屏密度调整为原密度 85%（160→136dpi），1246×895 窗口获得约 1466×1053dp 布局空间，高德底部面板/左下角内容不再被 895dp 高度截断。
- **无障碍服务自愈**：进程更新/被强杀后系统会把 `NetaDockAccessibilityService` 标记 crashed 并不再重绑；启动 1.8s 未连接时自动把本组件从安全设置中移除再写回（保留其它无障碍服务），恢复画中画手势。
- **安装方式**：`tools/push_netal_system_app.ps1 -Direct` 走 `adb install -r` 直接覆盖更新，无需重启；只有脚本直接写 `/system/priv-app` 时才需要重启。在线更新同样走 PackageInstaller，无需重启。
- 版本：`2.1.12-netaL`（versionCode `5039`）。

## 2.1.11 彻底禁用哪吒 L 旧 CarDesk 桌面 Dock

- 返回桌面偶尔出现旧 CarDesk Dock 的来源有两处：
  1. 旧全局 Dock 浮窗 `GlobalDockService`（`DockBarView`，2032 层）：画中画短暂抢焦点会让 `MainActivity.onPause → homeForeground=false`，旧全局 Dock 便盖到岚境双 Dock 上。现在 `com.cardesk.netal` 包下强制 `legacyDockDisabled`，`want/collapse/blank` 全部 false，旧全局 Dock 窗口保持 INVISIBLE（保留服务壳避免破坏既有 policy/insets 状态）。
  2. 页内旧 `DockBarView` / `ShellStatusBar` / `NetaStrip`：`applyDockVisibility` 的 `lanHome` 依赖 `page == PAGE_NAV`，任何路径把页号切到 `PAGE_SCENE` 都会重新露出旧桌面。现在哪吒 L 包下 `showPage` 强制落到 `PAGE_NAV`，旧 Dock/状态栏/NetaStrip 无条件隐藏，导航页高度始终 1080。
- 版本：`2.1.11-netaL`（versionCode `5038`）。

## 2.1.10 画中画无障碍手势触摸 + 原厂底栏隐藏 + 岚境全局换肤/能量中心

- **画中画触摸恢复**：Android 11 无 `InputManager.createInputForwarder`，且 `INJECT_EVENTS/MONITOR_INPUT` 为纯 signature 不可授权。`neta_dock_accessibility.xml` 开启 `canPerformGestures="true"`，`NetaDockAccessibilityService` 增加 `dispatchGesture` 通路；`PipMirrorHost` 收集画中画触摸，单指点击在抬手时派发 `GestureDescription`（`setDisplayId` 指向虚拟屏），拖动/双指缩放抬手时按轨迹派发。实车验证点击高德地图「+」缩放生效（50 米→25 米）；露营模式下高德自带界面的按钮/缩放同样恢复可点。
- **路线回退**：撤销 2.1.9 试验的 LAYER 路线，哪吒 L 固定走 `PipMirrorHost` 镜像路线；2.1.9 LAYER 在透明窗口下地图区黑屏，已废弃。
- **隐藏原厂 Launcher NavBar**：冷启动后原厂分屏服务可能残留 `splitState=2`，直接写 2 不触发 `onSplitChanged`；`MainActivity.onResume` 在进程首次恢复时先写 0 再写 2（250ms），并在 1.2s 后再补一次 2，实车重启后 CarDesk 满屏 1920×1080、原厂底部 90px 状态栏不再出现。
- **岚境全局 Token**：新增 `LanPalettes`，哪吒 L 包把 `resolveBasePalette()` 切到岚境 2.0 蓝白/深蓝 Token，车况页、空调页、设置页、抽屉与所有弹窗统一变为蓝色强调与岚境卡片色；`ClimatePage` 主副驾温环改用 `pal.accent` / `pal.accentLight`。
- **能量中心替换原厂应用**：新增 `LanEnergyPage`（电池/燃油续航进度、综合续航、能量流图、本次行程/总里程/平均油耗/12V 电瓶/冷却液保养），Dock「能量中心」与车辆页入口改为打开自绘页；车辆页「原厂设置」入口改名「设置」并改开 CarDesk 设置页；360 环影仍走原厂 AVM 画面。
- 版本：`2.1.10-netaL`（versionCode `5037`）。

## 2.1.8 顶栏连接状态颜色语义 + 无线充电状态标识

- `SystemStatusPolicy.Snapshot` 新增 `wifiEnabled`（`WifiManager.isWifiEnabled`），由 `SystemStatusSampler` 采样并经 `NavPage.linkSnapshot` 同步到岚境顶栏。
- 顶栏 Wi-Fi / 蓝牙统一三态颜色语义：
  - **已连接**：主题强调蓝（日间 `#0860EA` / 夜间 `#76B3FF`）；
  - **开关已打开但未连接**：普通中性色（不高亮）；
  - **关闭/未知**：弱化低透明度（不冒充已连接）。
- 新增无线充电状态图标（位于音量与麦克风之间，数据取 `VehicleInfo.netaWpcStatus`）：充电中（2）= 蓝色闪电、已充满（10）= 绿色对勾、其它/待机 = 弱化电池底座；点击弹出当前状态提示。旧状态栏仍保持原有逻辑。

## 2.1.7 高德真实嵌入后的地图覆盖层去重

- 2.1.6 实车已验证：右侧地图槽成功显示真实新高德地图（东莞松山湖，虚拟屏 `CarDesk 画中画` 1246×895，TextureView 渲染），巡航/导航由高德自身按虚拟屏尺寸自适应。
- 为避免与高德原生 UI 重复，`LanMapOverlayView` 调整：无导航且 `pipReady=true` 时不再绘制“未在导航”卡片和自绘工具条，完整露出高德原生搜索/3D/缩放/定位；导航时保留岚境转向卡、ETA 摘要卡，右上只保留一个“全屏地图”按钮；无真实画中画时才使用示意兜底覆盖层。
- 地图全屏/摘要/Dock 地图恢复为切换画中画全屏；左上“打开高德”仍可全屏启动。

## 2.1.6 高德嵌入改走镜像路线（TextureView）

- 2.1.5 显式启动 `MainMapActivity` 后高德已进入虚拟屏并正常广播导航/区域状态，但 ActivityView LAYER 路线依赖窗口控洞与独立图层，实车窗口透明洞下仍显示黑屏（采样提示“透明洞，不判黑”）。
- 哪吒 L 包改用 `PipMirrorHost` 镜像路线：自建 `PUBLIC|OWN_CONTENT_ONLY` 虚拟屏 + `TextureView` 直接渲染到地图槽；`launchIntentForPackage` 仍显式启动带 allowEmbedded 的 `MainMapActivity`，并配合 `MULTIPLE_TASK` 处理已有主屏高德任务。巡航/导航及地图槽尺寸变化通过 TextureView `onSurfaceTextureSizeChanged -> VirtualDisplay.resize` 自动适配。

## 2.1.5 高德嵌入改用显式 MainMapActivity 启动

- 补丁后实测：`com.autonavi.amapauto.MainMapActivity` 等 5 个 Activity 的 `ActivityInfo.FLAG_ALLOW_EMBEDDED` 已置位，但高德启动入口 `UsbFillActivity` 仍为 false（Manifest 中已有 `allowEmbedded=true`，PackageManager 未置位），画中画仍被系统拒绝。
- CarDesk 2.1.5：`ActivityEmbed.launchIntentForPackage()` 对 `com.autonavi.amapautolite` 不再使用 `getLaunchIntentForPackage`（返回 `UsbFillActivity`），改为显式 `Intent(ACTION_MAIN) + CATEGORY_LAUNCHER + ComponentName(pkg, "com.autonavi.amapauto.MainMapActivity")`；`PipSurface` 主/副画启动 Intent 同步使用该 helper。`MainMapActivity` 已带 allowEmbedded，CarDesk 持 `ACTIVITY_EMBEDDING` 且虚拟屏归属自身，可通过 `SafeActivityOptions` 检查。

## 2.1.4 新高德 Manifest 补 allowEmbedded，恢复真实画中画嵌入

- 新高德 `com.autonavi.amapautolite`（车机现装 9.1.0.600087，targetSdk 23，已由第三方修改重签）通过 AXML 二进制补丁给全部 6 个 `<activity>`（含 `UsbFillActivity`、`MainMapActivity`）增加 `android:allowEmbedded="true"`（资源 ID `0x010103F5`），保留原资源/字符串索引并重新对齐；重签后安装。
- CarDesk 2.1.4 移除 2.1.3 的哪吒 L 嵌入禁用/示意地图兜底，恢复 `ActivityView`（默认 `PipRenderPlan.MODE_LAYER`）真实嵌入；导航/巡航时高德画中画随地图槽（1246×895，默认）与展开态（667×895）自动 resize；`HostTaskMigration` 优先认定已在虚拟屏的任务，`ActivityEmbed` 对已有主屏高德任务使用 `FLAG_ACTIVITY_MULTIPLE_TASK` 新建承载任务。
- 地图全屏/摘要按钮与 Dock 地图键恢复为切换画中画全屏；左上搜索/无导航卡片仍可全屏打开高德。
- 高德数据备份：升级前备份 `/data/user/0/com.autonavi.amapautolite`；如新签名 APK 功能异常可恢复原 APK 与数据。

## 2.1.3 新高德嵌入限制确认 + 岚境主屏地图占位兜底

- 实车继续验证确认：即使走 `PipMirrorHost` 自建公共虚拟屏，Android 11 `ActivityStackSupervisor.isCallerAllowedToLaunchOnDisplay` 对**任何非 system 持有的虚拟屏**都要求目标 Activity 带 `FLAG_ALLOW_EMBEDDED`（`android:allowEmbedded="true"`），与是否 PUBLIC 无关。新版高德 `com.autonavi.amapautolite` 的 `UsbFillActivity` / `MainMapActivity` 均未声明该标志，CarDesk 又无法获得纯 signature 权限 `INTERNAL_SYSTEM_WINDOW`，所以未修改高德 APK 的前提下，任何虚拟屏嵌入都会触发 `SecurityException: Permission Denial ... launchDisplayId=...`。
- 当前策略：
  - 哪吒 L 包在 `PipSurface.embedContent` 不再尝试虚拟屏嵌入（避免看门狗反复重试/刷权限错误）；
  - 地图槽显示 `LanMapFallbackView` 岚境风格示意地图 + “点击打开新高德地图”入口，城市取真实 `state.city`；点击地图/搜索/全屏按钮/摘要按钮/左下 Dock 地图键统一 `openNetaMap()` 全屏打开新高德，返回后自动回桌面；
  - 导航引导/ETA/红绿灯覆盖层仍由 `LanMapOverlayView` 真实数据驱动。
- 续航文字：修正上一版脚本导致源码里“电/油”被写成 `?` 的问题，顶部显示“电池图标 电 xxx km + 油泵图标 油 xxx km”。
- 后续可选的真嵌入方案（需用户选择）：(1) 修改并重签高德 APK 增加 `allowEmbedded`（可能影响高德签名校验/更新）；(2) 将 CarDesk 主屏改为悬浮覆盖层、让新高德全屏运行在底层，地图区域透明透出（工程量大，但无需改高德）。

## 2.1.2 实车高德嵌入改走公共虚拟屏镜像路线 + 续航字形修复

- 2.1.1 实车日志确认黑屏直接原因不是搬移权限，而是 `SafeActivityOptions.checkPermissions`：`ActivityView` 的私有虚拟屏（owner=com.cardesk.netal，非 system）要求目标 Activity 声明 `android:allowEmbedded="true"`；新高德 `UsbFillActivity` / `MainMapActivity` 均未声明，启动被系统以 `SecurityException: Permission Denial ... launchDisplayId=...` 拒绝。
- 修复：哪吒 L 包固定走 **`PipMirrorHost` 镜像路线**（`PipRenderPlan.Mode.MIRROR`）。它创建的是 `VIRTUAL_DISPLAY_FLAG_PUBLIC | OWN_CONTENT_ONLY` 公共虚拟屏，`isCallerAllowedToLaunchOnDisplay` 对公共显示器不要求 `allowEmbedded`；同时保留 2.1.1 的 `MULTIPLE_TASK` 启动逻辑，避免复用主屏旧高德任务。镜像路线自带 TextureView 渲染、触摸转发、圆角裁剪、尺寸同步。
- 顶部续航“电/油”两字此前用 `tnum` 等宽字体绘制导致车机字体渲染成 `?`，改为普通中文 UI 字体；图标 + “电 xxx km / 油 xxx km”正常显示。
- 2.1.1 的日夜时间段回落与本项共同保留。

## 2.1.1 实车三项修复（白天主题 / 高德嵌入 / 电油分显）

- **白天仍夜间**：实车 `daynight_enabled=true, mode=2（跟随光感）`，但哪吒 L 光感/车机日夜/系统 UI 三路信号均为空，`DayNight.resolveNightUi` 回落到上次应用值（夜间）后一直不变。`NightResolver.resolve` 在跟随光感模式下按“光感 → 车机日夜功能值 → 系统 UI → **本地时段表**”回落，白天（06:00–18:30）自动切日间 Token，不再卡在夜间。
- **地图黑屏 / 高德未嵌入**：高德车机版已有主屏任务（例如点过全屏高德）时，`ActivityView`/镜像路线的 `NEW_TASK` 启动会复用主屏旧任务；`HostTaskMigration` 想把 task 搬到虚拟屏需要 `moveStackToDisplay` 的 `INTERNAL_SYSTEM_WINDOW`（本包无法获授），搬移失败 → 虚拟屏黑屏。
  - `ActivityEmbed.launchIntentFor*` 在发现该包任务已在其它显示器时给启动 Intent 加 `FLAG_ACTIVITY_MULTIPLE_TASK`，在车机虚拟屏上新建承载任务；`PendingIntent` 请求码区分多任务模式。
  - 镜像路线 `PipMirrorHost.launch` 同样改用动态 Intent。
  - `HostTaskMigration` 若发现该包已有任务在当前虚拟屏，直接判定 DONE，不再尝试搬主屏旧任务。
- **左上角续航**：`LanDeckState` 增加 `electricKm`/`fuelKm`，顶部状态栏改为同时显示“电池图标 电 xxx km”和“油泵图标 油 xxx km”（不再显示两者相加的总和）；`rangeKm` 仅作非增程车型兜底。

## 2.1.0 岚境 2.0 经典分屏主屏重构（1920×1080）

- 参考 `Lan-Deck-HMI.zip`（1600×900 基准）按 **1.2×** 等比落到哪吒 L **1920×1080** 设计画布，替换旧三竖卡首页；旧场景页不再作为首页上下滑页出现。
- **日/夜双 Token**：按规范实现 canvas / ink / muted / accent / ok / warn / danger / route 等颜色与卡片透明度、描边、内高光、光晕；顶部状态栏左侧为 P 挡驻车/安全带、灯光、驾驶辅助、电量与续航，右侧为通知/语音/音量/蓝牙/日夜/5G/Wi-Fi/车外温度/时钟。
- **左侧连续卡（532×746）**：
  - 上方 `LanDriveCardView`（638 高）：D 挡为 SR 行车场景（限速、车速、挡位、巡航设定、ACC/LCC/NNP 状态、LCA/ALC、蓝色辅助走廊、车道虚线随车速/时间滚动、前车/邻车、跟车档位、LCA/ALC 标签），支持点击道路或右下角展开为 1014 宽（地图同步缩为 556 宽）；P 挡显示大 P、真实车图与 360/后视镜/尾门/油箱盖四个快捷入口；R 挡显示倒车提示。
  - 下方 `LanMediaCardView`（108 高）：封面、曲名/艺人、播放/暂停、下一首、音源按钮、进度条；真实对接 `MusicController` 与音源菜单。
- **右侧地图工作区（1038×746）**：保留真实 `PipSurface`（新高德 `com.autonavi.amapautolite` 嵌入），外层 `LanMapOverlayView` 只在按钮/卡片区域消费触摸，其余区域透传给高德：
  - 导航中：左上深绿转向卡（转向图标、分段距离、道路、红绿灯读秒）、左下玻璃 ETA 卡（剩余时间/里程/到达时间/目的地/全屏）；无导航：左上城市卡「点击搜索目的地」；右上搜索键；右下图层/全屏/搜索工具条。原型的「结束导航」在本车改为「全屏」，因为新高德未提供安全的停止导航接口。
  - `applyPipContentInset` 在新首页归零，高德画面完整铺满地图区。
- **双 Dock**：
  - 左下：主页、360 全景、地图（全屏画中画）、车辆、控制中心（现有快捷车控面板）、应用列表（现有抽屉）。
  - 右下：后视镜折叠（替换理想专属门锁）、主驾温度 −/+（0.5°C）、A/C 与风量（AUTO/档位）、主驾座椅（加热/通风/按摩标记）、前挡除雾、尾门、油箱盖、氛围灯开关、驾驶模式（显示当前模式）、能量中心（启动原厂 `com.hozonauto.energyflow`）。全部走哪吒 L 现有真实通道，无权限时按既有策略拉起原厂空调/应用。
  - 原型里的「自动灯光 / 纯电优先 / 公路模式」等理想专属项已替换为本车真实能力；NOA 文案按本车改称 NNP。
- 主屏启用后，`LauncherView` 在首页隐藏旧 `ShellStatusBar`、`DockBarView`、翻页圆点并禁用双指翻页；新主屏顶部状态栏与双 Dock 自绘在 `LanDeckHomeView`（1920×1080，控件尺寸按基准×1.2）。
- 代码：`LanDeckStyle.kt`（Token/绘制/图标）、`LanDeckState.kt`、`LanDeckHome.kt`（背景/状态栏/媒体/双 Dock）、`LanDeckDriveMap.kt`（行车卡/地图覆盖层/容器）、`NavPage.syncLanDeck()`、`LauncherView.handleLanAction()`；资源 `assets/lan_car.webp`（白底抠透明，P 挡车图，异步加载）。
- 验证：Linux 构建通过；Android 13 `neta_auto_33` 1920×1080 模拟器已实测夜间/日间切换、P 挡主屏布局、后视镜快捷动作、应用抽屉打开。D 挡 SR、展开行车卡、新高德真实画中画与真实车控需实车复核。

## 2.0.1 新高德定位桥接（原厂融合缓存 + gpsinfo NMEA）

- 新高德 `com.autonavi.amapautolite` 只读 Android `gps` Provider，而哪吒 L 原厂 HMI/高德使用自有融合定位，`LocationManager` 在室内/无 GNSS fix 时没有可用坐标（`last location=null`），新高德于是回落到默认北京。
- 新增 `NetaLocationBridge`（仅 `com.cardesk.netal` 启用，不在主线程、不 root、不拉起额外进程）：
  1. **原厂定位缓存**：只读 `com.hozonauto.launcher/shared_prefs/locationInfoStorage.xml`（每 5 秒检查一次，支持 float/long 键值与 JSON 字符串，解析失败/不可读时最多 60 秒记一次日志）；原厂缓存仍新鲜（≤2 分钟）时不打开 NMEA。
  2. **gpsinfo NMEA 桥**：缓存不可用/停更时后台直读 `sys.gps.pts`（通常 `/dev/pts/0`）的 GGA/RMC，校验 NMEA checksum，仅质量 ≥1 才作为有效 fix；行驶中约 1 秒注入一次，静止 3 秒节流。
  3. **启动兜底**：以上都不可用时使用 CarDesk 持久化的上次有效坐标（7 天内），把新高德从默认北京拉到真实城市。
- 注入通道：声明并在 `privapp-permissions-com.cardesk.netal.xml` 加入 `android.permission.INSTALL_LOCATION_PROVIDER`，通过 `LocationManager.addTestProvider(gps)` + `setTestProviderLocation` 写入系统 `gps` Provider，供新高德/其他应用读取。NMEA 高精度 fix 会顺带刷新 CarDesk 持久坐标。
- 日志：`CarDesk/Location`（启动来源、缓存生效/不可用原因、NMEA 打开/有效 fix、Provider 就绪与注册失败）。注意：新高德需授予 `ACCESS_FINE_LOCATION`/`ACCESS_COARSE_LOCATION`。
- 单测：`NetaLocationBridgeParsersTest` 覆盖 NMEA GGA/RMC、checksum、无效质量、原厂 XML float/JSON 与 home 干扰项。

## 2.0.0 理想风格三竖卡首页（可编辑、毛玻璃/沉浸光感）

- 哪吒 L 首页改为三张竖向卡片，并设为默认首页（旧场景页保留为第二页）：
  - **左卡**：智能驾驶（ACC/LCC/NNP、设定车速/车距/限速、LCA/ALC）、挡位、现实车模、空调/车况/360/编辑快捷按钮、音乐迷你播放器。
  - **中卡**：高德地图画中画（`ActivityView` 嵌入 `com.autonavi.amapautolite`），顶部覆盖玻璃路线条/红绿灯读秒/全屏地图按钮；点击地图顶部区域或「全屏地图」可放大/还原。
  - **右卡**：定位与天气、大时钟/日期、续航（纯电/燃油+进度条）、自启动行程（里程/时长/平均油耗）、车辆状态（胎压+门窗盖状态），底部「车辆详情 / 空调 / 编辑卡片」。
- 视觉：深色半透明玻璃底 + 背景模糊 + 顶部内高光 + 青色/蓝色沉浸光晕边缘，统一圆角与霓虹强调色。
- 可编辑：右卡「编辑卡片」打开 `IdealCardEditDialog`，可分别开关左卡智驾/车模/快捷按钮/音乐、右卡天气时钟/续航/行程/车况，以及左右卡片互换；设置即时生效并持久化。另可进入原「快捷车控内容…」编辑。
- 版本：`2.0.0-netaL`（versionCode `5025`）。

## 1.9.1 车窗状态修正

- 实车 `WINDOW_POS`（`0x13400bc0`）注册的区域是 `16/64/256/1024`（FL/FR/RL/RR），此前按 AOSP `2/4/8/16` 掩码匹配导致只误读 FR/空值；`NetaLGateway.windowsOpen()` 改为按本车区域读取，>0.5 视为打开。
- 版本：`1.9.1-netaL`（versionCode `5024`）。

## 1.9.0 高德导航卡、定位、风量/按摩、车窗/行程、氛围灯适配

- **高德车机版**：自动发现新装的 `com.autonavi.amapautolite`，导航卡默认绑定它；点击空卡时优先启动独立高德，未安装时才回退原厂导航；高德广播/区域请求/日夜模式目标包同步更新。
- **主屏定位北京**：根因是新装高德默认广播「北京」覆盖了持久城市，而主屏清理迁移后 `weather_fix_city` 被写成北京（坐标仍是东莞 22.885,113.918）。现在持久定位坐标/城市优先于高德默认广播，且忽略与持久定位冲突的高德区域广播；主屏会恢复东莞。
- **语音浮层遮挡设置**：设置齿轮从最左侧移到驾驶模式胶囊右侧，避开原厂 `com.aispeech.lyra.view` 语音形象浮层。
- **10 档风量与按摩**：`HvacIds.FAN_MAX` 提升为 10，风量条/档位文字/MAX 阈值同步；空调面板主副驾新增「按摩」（关闭/模式1..5循环）与「强度」（低/中/高）按钮，读写 `HZ_SEAT_MASSAGE_SET`（624952687）/`HZ_SEAT_MASSAGE_LEVEL_SET`（624952688，按 area 1/4 分区）。
- **行程与车窗**：行程卡片改读 `HZ_START_ODOMETER`（559941278）与 `HZ_START_TRAVEL_TIME`（557909661 INT32_VEC）；车窗改读 `HZ_DDCU1_FL/RL_WINPOS`、`HZ_PDCU1_FR/RR_WINPOS`（557843933/934/935/936，0=关，>0=开）。
- **氛围灯**：新增 `NetaAmbientLightApi`，写 `HZ_ALH_ON`（557843769）、`HZ_ALH_SELECT_COLOUR`（557846375=2 单色）、`HZ_ALH_SELECT_MODE_SET`（557843770=4 通用）、`HZ_ALH_BRIGHTNESS_SET`（557843776）、`HZ_ALH_RGB_SET`（557909309 INT32_VEC）与 `HZ_ALM_MUSIC_RGB`（557911948）；主屏 `MainActivity` 对哪吒 L 使用该后端。
- **音响通道确认**：`dumpsys car_service` 显示 `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` 路由到 `BUS01_NAV_GUIDANCE`，媒体 MUSIC 路由到 `BUS00_MEDIA`；新装高德若按标准导航用途播报，会走导航专用通道（头枕），音乐仍走原媒体通道。
- 版本：`1.9.0-netaL`（versionCode `5023`）。

## 1.8.9 车辆页传感器实车校准

- 实车验证结果：`HZ_LBATT_VOLTAGE` 读数 14.3V、`HZ_POWER_MODE`=2、`HZ_COOLANT_REMAIN_KM`=8971、`HZ_WPC_STATUS`=2 均可用；`HZ_PWRSYS_ENGINE_OIL_LOW_PRESSURE` 在本车属性清单中不存在，故移除「机油压力」行，右下传感器监测只保留电源状态 / 12V 电瓶 / 冷却液保养。
- 版本：`1.8.9-netaL`（versionCode `5022`）。

## 1.8.8 状态栏新增无线充电标识

- 读取 `HZ_WPC_STATUS`（`557846272` / `0x21400f00`）与 `HZ_WPC_ON`（`557846273`）：
  - `2` 充电中 → 高亮无线充电图标（闪电）；
  - `10` 充满提醒 → 高亮无线充电图标（对勾）；
  - 其他/待机 → 弱色无线充电图标（未无线充电）。
- 标识放在状态栏电池百分比/电池图标左侧；仅哪吒 L 显示。
- 版本：`1.8.8-netaL`（versionCode `5021`）。

## 1.8.7 实车修复：返回键、驾驶模式、车辆页传感器与蓝牙连接

- **Dock 返回键**：优先通过 `NetaDockAccessibilityService.performGlobalAction(GLOBAL_ACTION_BACK)` 执行系统返回，不再依赖平台签名权限 `INJECT_EVENTS`；无障碍不可用时才回退原来的按键注入。
- **驾驶模式**：`NetaLGateway` 直接读写 `HZ_DRIVE_MODE_SET`（`557844010` / `0x2140062a`，1=节能 2=运动 3=舒适），映射到 `DriveMode` 的 ECO/SPORT/COMFORT 枚举；支持列表返回经济/舒适/运动三项，状态栏胶囊和切换面板可用。
- **车辆页**：哪吒 L 左列去掉无数据来源的「车内 PM2.5」「车内 AQI」；电瓶电压改读 `HZ_LBATT_VOLTAGE`（`559943573`）。右下「传感器监测」改为实际存在的 HZ 数据：电源状态 `HZ_POWER_MODE`（`557844094`）、12V 电瓶状态（由小电瓶电压判断）、机油压力 `HZ_PWRSYS_ENGINE_OIL_LOW_PRESSURE`（`557843972`）、冷却液保养 `HZ_COOLANT_REMAIN_KM`（`557844148`）；去掉制动液位/冷却液液位等无对应信号的项。
- **蓝牙**：车机实际作为 A2DP Sink / Headset Client 连接手机，连接状态检测与连接操作补上 `A2DP_SINK`、`HEADSET_CLIENT` 等档位，并支持从 `dumpsys bluetooth_manager` 解析已连接地址兜底；修复点击已配对设备时报 `NoSuchMethodException: BluetoothDevice.connect` 的问题。
- 版本：`1.8.7-netaL`（versionCode `5020`）。

## 1.8.6 全局强制全屏、智驾/路线卡片与快捷车控扩展

- **全局强制全屏**：`MainActivity` 在离开桌面时不再把 `splitState` 写回 0；新增 `NetaFullscreenEnforcer` 定时（约每 4 秒）对主驾前台包名调用 ROM 私有 `service call activity 221 s16 <pkg> i32 1 i32 0 i32 0`，并在 `LauncherView` 启动外部/原厂页面前预置全屏，确保即使进入原厂设置、地图、空调等界面也保持全屏，不恢复原厂左右分屏；同时隐藏哪吒 L 的「退出全屏」按钮。
- **左上角「智能驾驶 / 路线」卡片**：新增 `NetaAssist` 数据模型与卡片绘制，读取 HZ 只读属性：ACC 开关/状态/设定车速/车距、TSR 限速标志、LCA/ALC 状态、LDW、NNP/PILOT/LCC 状态；路线行复用现有导航引导数据，没有导航时点击卡片打开导航页/原厂地图。
- **快捷车控新增 3 项**：`SceneQuickControls` 增加 `MIRROR_FOLD`（后视镜折叠，`HZ_MIRROR_EXPEN_ON 0x21400543`）、`TRUNK_OPEN`（后备箱，`HZ_REAR_DOOR_ON 0x21400558`）、`OIL_CAP_LOCK`（油箱锁，`HZ_OIL_CAP_LOCK_ON 0x21400648`）；`NetaLGateway` 增加对应读写方法，卡片显示真实状态并支持在快捷车控配置面板中勾选。
- 版本：`1.8.6-netaL`（versionCode `5019`），已推送到 `origin/main` 并发布到 NAS/GitHub Release。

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

## 1.7.4 原版能力与哪吒 L 限制核对

逐项核对了 README 中列出的原版能力在 HZEP32 普通安装（非平台签名、非 uid 1000）下的可用性，结论如下。

### 已恢复 / 可用的原版能力

- **桌面与页面**：原版 `MainActivity`、`LauncherView`、场景页、导航组合页、应用抽屉、车辆信息页、设置面板、壁纸/视频壁纸、动效等代码均保留。分屏/全屏、应用抽屉、应用启动、设置、驾驶模式面板已实车验证。
- **通用媒体音乐卡**：系统 `enabled_notification_listeners` 默认只包含哪吒工具 `com.neta.isulewtools`，CarDesk 的 `MediaNotificationListener` 未授权导致 `MediaSessionManager.getActiveSessions` 抛权限异常、会话列表恒为空（日志 `会话监听注册失败`、`没有选中任何会话 candidates=0`）。哪吒 L 系统没有 `ACTION_NOTIFICATION_LISTENER_SETTINGS` 页面（`cmd package resolve-activity` 返回 No activity found），无法从设置界面授权。已用 ADB 授权并验证：

```
adb -s 10.0.0.2:15555 shell cmd notification allow_listener com.cardesk.netal/com.cardesk.launcher.core.media.MediaNotificationListener
```

授权后日志出现 `通知监听服务已连接`、`会话监听注册成功 notifyAccess=true`，可枚举到系统现有媒体会话（蓝牙、视频、`of.mediaserver.hz` 等）。同一包名升级会保留该授权；新装后需要重新执行一次。导航页音乐卡、Dock 媒体卡、歌词与媒体控制即恢复读取当前 MediaSession。

### 不兼容原版做法、已改为哪吒 L 方案的能力

- **地图导航卡 / 画中画**：原版通过隐藏 API `android.app.ActivityView` 或自建 VirtualDisplay + `ActivityOptions.setLaunchDisplayId` 把任意应用嵌进卡片。HZEP32 上方 Android 11 普通安装：
  - `ActivityView.<init>` 被隐藏 API 拦截：`Accessing hidden method ... greylist-max-o ... denied` → `NoSuchMethodException`，`ActivityView 嵌入失败（降级为卡片）`；
  - 镜像兜底创建虚拟屏成功，但 `startActivity` 带 `launchDisplayId=2` 被 AMS 拒绝：`SecurityException: Permission Denial: starting Intent ... with launchDisplayId=2`；
  - `android.permission.INTERNAL_SYSTEM_WINDOW` 是 signature/privileged 权限，`pm grant` 返回 `not a changeable permission type`，无法用 ADB 授予；
  - 本车没有独立高德地图 / 导航 App（`pm list packages` 无 `com.autonavi.amapauto`，`com.hozonauto.launcher` 的内置高德地图即原厂桌面 `MainHomeActivity`，包标签为“地图导航”）。
  
  因此 1.7.4 在 `isNetaVehicle()` 时不再尝试画中画嵌入：导航页地图卡占位改为“打开原厂地图导航”（`PipSurface.pickText` / `showPlaceholder`），点击调用 `openNetaMap()` 启动 `com.hozonauto.launcher/com.hozonauto.navlbs.home.mvvm.ui.activity.MainHomeActivity`，进入原厂高德导航界面；双画中画在该车型不可用。音乐卡保持可用；导航页实车截图见 `docs/neta-l/nav-page.png`。
- **空调 / 座椅 / 360 等控制**：保持 1.7.2 方案，无特权时跳转原厂 `com.hozonauto.hvac` / `com.hozonauto.panoramic.avm`；原版直接写车控属性的功能依赖 `CONTROL_CAR_CLIMATE`、`CAR_VENDOR_EXTENSION`、`CAR_TIRES` 等签名权限，普通安装不可用。
- **车辆数据**：原版 ECARX `AdaptAPI` 在本车不存在；保留 `NetaLGateway` 可读的挡位、车速、车外温度与 DUMP 增程能源五项。胎压、门窗、座椅等原版卡片在未获厂商权限时显示 `--` / 未知，不会伪造数据。
- **原厂语音形象**：`com.aispeech.lyra.view`（uid 1000）在屏幕左上角创建 `NAVIGATION_BAR_PANEL` 窗口（`语音形象`，1920×112 与 180×50，frame 从 (0,0) 起），语义唤醒时显示彩色语音形象并盖住 CarDesk 左上角齿轮。普通应用无法覆盖或隐藏其它进程的系统面板窗口；要完全隐藏只能由系统层停用该组件（会失去语音的视觉交互，可恢复）：

```
adb -s 10.0.0.2:15555 shell pm disable-user --user 0 com.aispeech.lyra.view
# 停用后重启车机可确保已运行进程完全退出；恢复：
adb -s 10.0.0.2:15555 shell pm enable com.aispeech.lyra.view
```

实测 `pm disable-user` 后正在运行的 `com.aispeech.lyra.view` 进程与窗口不会立即退出，`am force-stop` 也未立即生效，因此需要重启车机后才会彻底隐藏；测试后已恢复启用状态。

- **Home 键接管**：原版通过 ECARX `AdaptAPI Input` 拦截，本车没有该 API（日志 `Home 键接管状态 ... 不可用：com.ecarx.xui.adaptapi.input.Input`）；基于前台检测的回跳方案尚未实现，按原车 Home 键仍回原厂桌面。原厂默认 HOME 未被修改。
- **全局 Dock / 原车导航栏策略**：原版依赖 `TYPE_NAVIGATION_BAR_PANEL`、`WRITE_SECURE_SETTINGS` 或原厂 RRO 预留区；普通安装缺少权限（日志 `应用 policy_control 失败：缺少 WRITE_SECURE_SETTINGS 权限且非平台签名`、`全局 Dock 未启动：缺少悬浮窗授权`），哪吒 L 全屏桌面由原厂 splitState 协议实现，不依赖该路径。
- **高德联动（导航引导卡 / 跟随高德日夜）**：本车无独立高德 App 且不发送 `AUTONAVI_STANDARD_BROADCAST_SEND` 广播，`请求高德引导数据 targets=com.autonavi.amapauto` 无响应，导航引导卡与跟随高德日夜不可用；日夜模式可手动/跟随系统。

## 1.7.3 应用名与 APK 命名

- 哪吒 L 专用构建的应用显示名改为 **CarDesk 哪吒L桌面**（`tools/build_netal.ps1` 生成 Manifest 时替换 label，不改动原版资源共享的 `strings.xml`）。
- APK 输出文件改为 `app/build/netalFull/CarDesk-NetaL-Desktop-<版本>.apk`，当前为 `CarDesk-NetaL-Desktop-2.1.13.apk`；版本号 `2.1.13-netaL`（versionCode 5040）。
- README 顶部补充哪吒 L 适配版说明、构建命令、截图与已知限制；截图存放于 `docs/neta-l/`。
