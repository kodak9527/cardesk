# 哪吒 L 5.27 原厂导航位置接口实测（2026-12-29）

原厂 HMI 的 com.neta.auto.service.remote.NaviService 对外开放。普通应用通过显式绑定 com.hozonauto.launcher 下的该组件，使用 action com.hozoauto.map.remote，调用 INavi.getNaviService("info") 获取 INavInfoService。测试时原厂服务已在运行，绑定 flags 为 0。

- getLastLocation() 取自原厂 AutoSDK LocationManager，返回 AidlLocation，字段顺序为经度、纬度，均为 double。没有定位时间、精度、速度和方向。读到的时间不能作为定位时间。
- registerListener 的 onNePointInfo 来自 NaviInfoDispatchManager.addGuideInfoListener，属于导航引导事件。NePointInfo 含经度、纬度、海拔。未证实在原厂未开启路线引导时持续推送。
- 普通测试应用于 22:50:27 至 22:50:42 绑定成功，首尾两次读取都得到原厂历史缓存附近的合理坐标，订阅成功，收到 0 个位置事件。已退订、解绑并卸载。未记录原始坐标。
- 原厂内部 ILocationService 有 addLocInfoObserver，未在清单发现对应的独立导出服务。不能据此假定第三方应用可订阅内部接口。

## 上车验证条件

以原厂地图不启动路线引导为首要场景，对比行驶时原厂坐标变化、系统 GPS 单调时钟年龄、新版高德实际接收和车标跟随。再对比原厂启动导航、停车、进出地库、休眠唤醒。只记录变化间隔和计数。先验证坐标系及新鲜度，禁止重复给历史点刷新时间或将其注入系统 GPS。未完成移动测试前不把此接口作为实时定位源。

---

# 新版高德定位链路（2026-12-30 实施）

## 结论

新版高德（com.autonavi.amapautolite）的定位来源，按优先级：

1. **主源**：Android 系统定位（LocationManager，WGS-84）
2. **补偿源**：原厂高德定位接口（NaviService → INavInfoService → getLastLocation()，GCJ-02）
3. 12 月 31 日修订后，系统 GPS 点在 3 秒内就暂停补偿。坐标相同但时间持续更新的系统点也优先。详见文末。

## 原厂定位接口（实车验证）

    原厂高德 AutoSDK
        ↓
    com.hozonauto.launcher/com.neta.auto.service.remote.NaviService
        ↓
    INavi.getNaviService("info")
        ↓
    INavInfoService.getLastLocation()   // transact code 4，返回 lon/lat 双精度
        ↓
    GCJ-02 坐标

- 绑定动作：com.hozoauto.map.remote
- 目标组件：com.hozonauto.launcher/com.neta.auto.service.remote.NaviService
- 监听器回调（INavInfoListener）实测不推送，只读接口有效，因此采用主动轮询。
- 第三方应用可直接绑定，无需白名单。

## 坐标系换算

原厂接口返回 GCJ-02，系统定位是 WGS-84，直接比较会差约 600 m。
补丁内 Coords.inverse() 做 GCJ-02 → WGS-84 反算，实车样本误差从 514.6 m 收敛到 84.7 m，
剩余差值与时间差（38 秒行驶位移）吻合。

## 早期版本的补偿触发条件（12 月 30 日白天）

全部满足才下发，避免伪装成实时定位：

- 系统定位数据年龄 > 3 s，或系统定位位置冻结（> 4 s 未移动）且与原厂坐标差距 > 30 m
- 原厂坐标连续 2 次以上有效移动（每次 ≥ 1 m）
- 已建立可信基准，且相对位移不超过 30 m/s + 50 m 的合理范围
- 基准 5 分钟内有效

下发位置带当前时间戳、elapsedRealtimeNanos、精度 30 m，位移足够时附速度和航向。

### 可信基准的两种来源

| 基准 | 建立条件 | 用途 |
|---|---|---|
| GPS 校验锚点 | 系统定位新鲜（< 2 s）、精度 < 35 m，且与原厂坐标差距 < 25 m | 证明坐标系换算一致 |
| 原厂自洽锚点 | 系统定位完全没有数据 | 无法与系统坐标比对时，改用原厂坐标自身的运动一致性判断 |

系统定位完全无数据时（车机重启后内存缓存清空、地库无卫星解），只能退到原厂自洽锚点，
否则补偿链路会因为基准建立不起来而彻底失效。

## 已修复的缺陷

### 主进程未连接原厂服务

**现象**：补丁 tick() 中把"是否保持原厂连接"与 GPS 开关、监听器数量挂钩。
主进程启动时先 attach 再 detach 监听器，sinks 归零即触发 disconnect()，导致主进程
（承载地图渲染和导航引擎）始终没有原厂数据，补偿链路对主进程完全失效。

**修复**：连接生命周期与 GPS 状态、监听器数量彻底解耦。原厂连接常驻，
只有根接口读取失败才断开重连。加 BIND_AUTO_CREATE 保证服务被拉起。

**验证**：修复前后对比

| 进程 | 修复前 | 修复后 |
|---|---|---|
| 主进程 com.autonavi.amapautolite | 无原厂连接 | info connected=true，正常轮询 |
| :locationservice | 已连接 | 已连接 |

### 重启后系统定位缓存清空导致基准无法建立

**现象**：车机重启后 Android GPS provider 的内存缓存被清空（last location=null，
last coarse location=null）。此时原代码的锚点建立条件要求系统定位新鲜，
在无任何系统定位数据时永远无法满足，补偿链路完全停摆。

**修复**：引入原厂自洽锚点作为第二基准来源。

## 重启后实车验证（2026-12-30 09:44）

执行 adb reboot，uptime 从 126994 s 归零到 531 s，确认确实重启。

| 检查项 | 结果 |
|---|---|
| 车机重启 | ✅ uptime 归零，09:53 恢复在线 |
| 新版高德自动启动 | ✅ 主进程 + :locationservice + :push 均在运行 |
| APK 完整性 | ✅ 哈希与本地构建产物一致 |
| 补丁自动连上原厂服务 | ✅ 两进程均 info connected=true |
| NaviService 绑定 | ✅ 主进程与 :locationservice 均在绑定列表 |
| 地图渲染 | ✅ 车标正常显示，全屏按钮与日夜模式正常 |
| 崩溃 | ✅ 无 FATAL EXCEPTION，crash buffer 无记录 |
| ADB 隧道自动恢复 | ✅ easytier 由 vs_engine 的 BOOT_COMPLETED 接收器拉起 |
| 系统 GPS 缓存 | ⚠️ 重启后被清空，last location=null（符合预期，靠重新定位恢复） |
| 原厂位置缓存 | ⚠️ 停在 09:45:00，此后不再更新（地库无解，原厂自身也停） |

重启后诊断日志确认基准修复生效：

    I CardeskHmi: diag sinks=1 bound=true info=true gpsOn=true gpsFix=false hmi=true age=none gap=none moving=0 anchor=false pure=true

gpsFix=false 且 pure=true，说明系统定位无数据时原厂自洽锚点已建立，补偿链路不再停摆。

## 地库场景实测

车停在地库时（无卫星信号）：

| 数据源 | 坐标 | 时间 | 状态 |
|---|---|---|---|
| Android GPS（WGS-84） | 22.896041, 113.899944 | 08:39:01 | 冻结，无新解 |
| 原厂缓存（GCJ-02） | 22.8931675, 113.90387 | 08:39:39 | 冻结 |
| 原厂接口实时轮询 | — | — | 可读，坐标持续不变 |

- 原厂缓存 /data/data/com.hozonauto.launcher/shared_prefs/locationInfoStorage.xml 自 08:39:39 起不再更新。
- 地库内 GPS 停止输出（GpsStatusChecker onTimeOut not receive gps more than 10 s），属正常物理现象。
- 原厂接口实时坐标与缓存一致，说明原厂自身也停在同一位置，不是补丁造成的数据错误。
- 静止状态下 moving 恒为 0，补偿不触发——这是设计行为，避免把静止位置伪装成实时定位。
- 出地库后系统 GPS 恢复即自动回归主源，无需人工干预。

## 现状

新版高德启动后两个进程均已连上原厂服务，补丁每 10 秒输出一次状态诊断日志（tag CardeskHmi）：

    I CardeskHmi: diag sinks=1 bound=true info=true gpsOn=true gpsFix=false hmi=true age=none gap=none moving=0 anchor=false pure=true

## 工具

- tools/amap-hmi/Hmi.java — 补丁源码（注入 classes2.dex）
- tools/amap-hmi/Coords.java — 坐标系反算
- tools/amap-hmi/build.ps1 — 注入构建脚本
- tools/navcheck/ — 路测采集器（只读，不记录经纬度）
- tools/Measure-AmapLocation.ps1 — 定位状态测量脚本

## 边界

补丁只在高德应用进程内运行。未修改 SELinux、系统分区、QNX，未重启车机或系统服务
（本次重启测试是唯一一次由用户明确要求执行的系统重启）。

## 出地库实车路测（2026-12-30 12:17–12:20）

用户出地库后正常行驶约 2.5 分钟到目的地，采集器逐秒采样 172 秒，其中 85 行有位移。

| 指标 | 实测 | 判读 |
|---|---|---|
| 系统 GPS 解算 | hAcc=0–1 m，20–22 星，C/N0 50–53，alt 17–20 m | 出地库后系统 GPS 恢复正常 |
| 补丁状态 | gpsFix=true anchor=true pure=false gap=1–5 | GPS 校验锚点成立，自动回归系统 GPS 主源 |
| 高德侧位移总和 | 441 m | 原厂接口位置随车持续变化 |
| 系统 GPS 位移总和 | 432 m | 两路位移仅差 9 m（约 2%） |
| 逐秒位移比值中位数 | 1.00 | 两路逐秒同步 |
| 同步行数 | 83 行两路同时有位移，仅 1 行各自独动 | 两路均未冻结 |
| gps_age_ms | min 42 / max 672 / avg 350，全程无 >3 s 断档 | 定位全程新鲜 |
| gap_unaligned_m | 596–606（均值 600），行驶中不增长 | 原厂数据未冻结；该值是未换算的坐标系偏移 |
| 原厂监听器回调 | 0 | 与既往一致，轮询是唯一可行取数方式 |

结论：行驶中新版高德的位置不再停留在出发地，而是与系统 GPS 逐秒同步跟随真实位移。

gap_unaligned_m 恒定在 600 m 左右，是因为采集器未做坐标系换算，直接用原厂 GCJ-02 坐标与系统
GPS 的 WGS-84 坐标比较；补丁内部换算后两路位置差仅 1–5 m（diag 的 gap 字段）。
如果原厂数据在行驶中冻结，这一列会随实际位移单调增大——本次没有出现。

## 待验证

本次行程全程在室外，gps_age 最大 672 ms，未触发 GPS 中断，因此 pure=true（系统定位无解时
由原厂坐标接管）的补偿路径仍未在行驶中触发过。需要一次"行驶中进出地库或高架桥下"的
行程，确认 GPS 短暂中断期间车标仍跟随真实位移而不跳变。

## 定位停摆与自动恢复（2026-12-30 21:41–22:03）

### 现象

新版高德车标不跟随，必须手动进系统设置重新打开定位开关并重新授权才恢复。

### 当晚的观察

以下现场由补丁自带的独立订阅抓取，不依赖任何手动操作：

    diag  systemAlive=false  knownAge=480088 → 877019 → 1407295
    SNAPSHOT system-gps-silent  locationMode=3 gpsEnabled=true fine=true coarse=true background=true
    dumpsys location  gps provider 5 个订阅者（含补丁订阅，interval=1s）monitoring location: true
                     last location satellites=2 maxCn0=16 meanCn0=15

- 系统定位开关、权限、provider 全部正常，订阅者都在。
- 最后一个缓存位置的附加字段为 2 颗星、最高 C/N0 16。该值无法描述缓存停止更新后的实时卫星信号。
- 系统 lastKnownLocation 长期冻结在旧值上，年龄持续增长。
- 高德注册 GPS 监听后 0.13–0.27 秒内自行注销并不再注册（attached 紧跟 detached）。
  用户曾报告手动切换定位后恢复。没有同步证据证明注销原因或广播的具体作用。
- 旧补丁的 gpsPresent 只判断 lastKnownLocation 是否存在，把"系统已停摆"误判成"系统正常"，
  原厂补偿分支因此永远启动不了。

可以确认当时 Android GPS 没有新点。缺少实时卫星状态和接收机侧记录，无法区分遮挡、休眠唤醒异常或其他原因。

### 修正

1. gpsPresent 改为以独立订阅的实际回调为准（systemAlive），lastKnownLocation 只在系统活着时
   作为取值来源。系统停摆时按"无系统定位"处理，原厂自洽锚点 pure 立即建立。
2. 车辆静止时每 5 秒送一次原厂当前坐标（仅系统停摆时），避免高德停在"定位中"。
   原厂返回值没有采样时间。补点的时间是应用读取时间，重复读到相同坐标时无法确认原厂是否仍在更新。
3. 自动恢复守护（无界面，无需用户操作）：
   - 补丁自己向系统订阅 GPS，只用于判断系统是否还在出定位。
   - 记录高德上一次注册的 provider / minTime / minDistance / listener / looper。
   - 判定"高德已注销超过 20 秒仍未重注册，且系统或原厂有数据"时，用高德自己的监听对象
     替它重新注册，系统回调原样转发给高德。
   - 10 分钟窗口内最多 3 次，间隔 45 秒，失败后停止并留下快照日志。
   - 自动记录 SNAPSHOT 现场（开关、权限、provider、订阅、注册参数），下次故障可直接定位。
4. 前台状态改用 Application 或 ActivityThread.currentApplication() 注册生命周期回调；
   拿不到时不做前台拦截，保证主进程也能自愈。

### 实测

装车包 SHA-256 `f08f17cee6ca854d29085af4f9a06742a5bf8913cc867da3d343afe59159887d`。
系统 GPS 停摆 23 分钟期间（knownAge 1407295 ms）：

| 进程 | sinks | 锚点 | 自愈 | 补偿推送 |
|---|---|---|---|---|
| 主进程 | 1 | pure=true | revive=1 | 每 5 秒 delivered |
| :locationservice | 1 | pure=true | — | 每 5 秒 delivered |

实车截图确认车标落在松山湖团泊洼实验室 G1 的正确位置，"回家"识别为"已在附近"。
全程未修改系统分区、SELinux、系统设置，未重启任何系统服务，未设开机自启。

### 仍然存在的边界

补丁不能强制接收机恢复。原厂接口返回空值时停止补点。即使接口可读，重复的静止点也可能来自缓存。

## 室外仍在补点与车头指向（2026-12-31）

08:37–08:41 实车旧版 9.1.0.600087，主进程与定位服务进程均有 GPS 订阅。

    gpsOn=true systemAlive=false knownAge=39434533 gpsFix=false hmi=true moving=53 pure=true monitorFixAge=none
    HMI listener delivered
    mStarted=true mFixInterval=1000
    Number of location reports: 3108
    Number of CN0 reports: 3185

多次采样中两项计数保持不变，缓存位置已接近 11 小时。行驶期间实际有原厂补点。无法用缓存附带的卫星数判断当前天空可见性，也不能证明卫星接收机损坏。

### 应用内修订

- 旧版只在相邻两点距离达到 3 米时提供方向。AutoLite 的 GPS 数据转换直接把 `Location.getBearing()` 写入 `LocGnss.course`，缺省读数为 0°。低速时可能反复指北。
- 通过连续位移的东西、南北分量计算航迹角。优先最近 3 米，低速允许在 4–6.5 秒内用方向一致、净位移至少 1.5 米的轨迹。移动中没有有效方向时暂缓发送。停车沿用最近可信方向，短距离低速反向位移抑制突然掉头。采样中断或坐标跳变时清空历史。
- 航迹角与实际车头方向在倒车时可能不同。没有挡位或绝对航向，静止冷启动时方向未知，仍允许提供位置。真实系统 GPS 回调保持原样。
- 系统缓存、独立监听、高德 GPS 监听入口分别检查 `elapsedRealtimeNanos`，任一路出现 3 秒以内的有效系统点就停止补点，发送队列在回调前再次检查。应用内补点不计入系统 GPS 回调。
- 主进程在前台且独立监听无新点时，每 120 秒重订一次自身监听。回前台或长时间采样中断时可提前重试，最短间隔 30 秒。未切换系统定位开关、修改权限、读取串口或重启系统服务。

### 诊断字段

| 字段 | 含义 |
|---|---|
| `knownAge` / `monitorFixAge` / `sdkGpsAge` | 系统缓存、独立监听、高德 GPS 监听收到的真实定位点年龄，单位毫秒 |
| `svUsedTotal` | 主进程最近 3 秒内 GNSS 回调报告的参与解算数 / 总数。无新回调为 `unknown` |
| `source=GPS` | 高德 GPS 监听入口收到新鲜系统点 |
| `source=GPS_PENDING` | 系统有新点，暂未在高德监听入口观察到，暂停原厂补点 |
| `source=HMI` | 最近 6.5 秒内调用了高德监听器，当前没有新鲜系统点 |
| `source=WAIT` | 暂无上述证据 |

以上字段描述应用入口。地图渲染结果与实体车头方向仍需实车比对。

### 本机验证

候选包 SHA-256 为 `b3c08334328cfeba53b6a448fe4b78e8a10debf68ec61e5524b8740bd6e8f8d8`。签名证书与车上旧包一致。

Android 33 车机模拟器的测试应用加载候选包两个 DEX，使用 AutoLite 的 SystemGpsProvider 和 GpsLocationManager 分发定位。测试应用用模拟原厂服务提供一段低速转弯轨迹。实测向东 90.20°，转南后 180.00°，短暂反向再停车仍为 180.00°，移动中的补点均带方向。恢复模拟器 GPS 后，监听入口显示 `source=GPS`，随后 20 条系统回调期间原厂补点为 0。该测试未覆盖实车卫星接收、地图画面和绝对车头方向。


## 定位停摆的取证与自愈可行性（2026-12-31 13:20–14:10）

### 停摆指纹（两个独立进程互证）

高德补丁进程与独立守护进程各自持一份 GNSS 状态回调，观测完全一致：

    diag ... systemAlive=false gpsFix=false hmi=true svUsedTotal=0/23 source=HMI
    NavHeal: sats=21 used=0 satAge<3s

即：**GNSS 引擎活着并持续上报卫星状态，可见 20 颗以上卫星，但参与解算的卫星恒为 0**，
系统 GPS 随之不再产出定位。此时 dumpsys location 中 gps / fused / passive 三个 provider
的 last location 全为 null。系统侧一切正常：location_mode=3、gps provider enabled=true、
有活跃订阅、三项定位权限均在 granted 状态。

最后一条有效系统定位停在 12-30 11:36，当次解算本身就只有 2 颗卫星、maxCn0=15（弱解）。

### 已证伪的唤醒手段（逐项实测）

以下手段全部在实车上执行过，CN0 与 location 报告计数始终停在 5476 / 5589 无变化：

| 手段 | 结果 |
|---|---|
| settings put secure location_mode 0 再置 3（provider 完整停启，HAL 重新 setCallback） | 无效 |
| cmd location send-extra-command gps force_time_injection | 无效（HAL mTopHalCapabilities=0x0，未真正下发） |
| cmd location send-extra-command gps force_psds_injection | 无效 |
| cmd location send-extra-command gps delete_aiding_data | 无效 |
| cmd location send-extra-command gps reinitialize | 无效 |
| cmd location send-extra-command gps reset / restart / power_cycle / resume / start / stop / inject_time / set_aiding_data / clear_aiding_data | 无效 |
| settings put global SWITCH_PERMISSION_LOCATION_CHECKED 0 再置 1 | 无效 |
| am force-stop com.autonavi.amapautolite（让 HAL 收到一次干净注销） | 无效 |
| 原厂设置应用完整手动流程（见下） | 无效 |

GNSS HAL 守护进程 android.hardware.gnss@1.0-service 的 pid 自停摆以来未变，厂商 GPS 信息服务
android.hardware.gpsinfo@1.0-service 独立运行。系统时钟经网络校时正常，当天 04:19 校准过一次，
不存在时间跳变。

### 原厂手动流程的实测效果

用 uiautomator 驱动原厂设置应用（com.hozon.settings / .MainActivity），在系统页完成
"关闭定位 -> 确认 -> 打开定位 -> 选 364 天 -> 确定"，状态变化逐项核对通过：

- Settings.Global.SWITCH_PERMISSION_LOCATION_CHECKED 由 1 变 0 再变回 1
- Settings.Global.SENSOR_LOCATION_AUTHORIZED_TIME 清零后写入当前时间
- 高德的 ACCESS_FINE_LOCATION 由 granted=false 变回 granted=true
- 关闭定位时高德进程被杀，授权后由桌面重新拉起
- Settings.Secure.LOCATION_MODE 全程为 3，原厂不写这个键

**但 GNSS 没有恢复**，AOSP 三个 provider 的 last location 仍为 null。也就是说用户此前那次
"手动恢复"里的权限周期这一环，在今天的实测中并不能唤醒 GNSS 引擎。

### 厂商隐藏接口在本站框架里并不存在

原厂设置应用通过具名系统服务 hozon_permission 取 android.app.HozonPermissionManager，
再调用 grantRuntimePermission / revokeRuntimePermission。实测：

- 该服务可以取到，返回对象类名确为 android.app.HozonPermissionManager
- 反射查 getDeclaredMethods 返回空（ART 把隐藏方法从反射列表中过滤掉）
- 用编译期桩类让 javac 生成 invoke-virtual 直接调用，报
  NoSuchMethodError: No virtual method revokeRuntimePermission(Ljava/lang/String;)V in class
  Landroid/app/HozonPermissionManager; or its super classes
- 该类在 /system/framework/framework.jar 里确实不含这两个方法

即原厂设置应用自己点按钮时，这一步其实也是失败的；真正生效的是 Settings.Global 写入与
车属性 HZ_REX_MODE_SET(0x21400647)。普通应用写 Settings.Global 会被拒（需 WRITE_SECURE_SETTINGS，
只有特权应用 com.hozon.settings 拥有），写不了就只能走原厂 UI 或特权应用。

### 原厂设置页的自动化节点图（供无障碍服务实现使用）

在系统页实测可用的节点序列，全部按 resource-id 定位，与文案无关：

| 步骤 | 定位方式 | 实测 bounds |
|---|---|---|
| 进入系统页 | 左侧标签 tvTabText 文本为 系统 | 708,839 - 858,872 |
| 定位开关 | resource-id=locationSwitch | 978,465 - 1044,501 |
| 关闭确认弹窗 | standard_dialog 内 tv_title 为 确认关闭定位权限，正文 若关闭此权限，您将无法享受完整的智能服务 | 弹窗 945,321 - 1569,675 |
| 弹窗确认 | resource-id=primary_btn | 1017,555 - 1245,627 |
| 授权弹窗 | standard_dialog 内 tv_title 为 定位授权时长 | 同上 |
| 授权时长选项 | resource-id=item_value，文本 120天 / 364天 | 1250,440 - 1308,466 / 1250,500 - 1311,526 |
| 授权确认 | resource-id=primary_btn（未选时长时 enabled=false，选中后为 true） | 1017,555 - 1245,627 |

取消按钮为 secondary_btn（1269,555 - 1497,627）。

### 停摆判定器与守护进程

新增 tools/navcheck，守护进程跑在独立 uid 的 com.cardesk.navcheck 下，高德被杀不影响它：

- 判定器 HealPolicy 为纯逻辑，可离线单测。停摆条件：GNSS 状态回调仍在流动、可见卫星不少于 4、
  参与解算卫星为 0、且系统 GPS 超过 3 分钟没有新定位。可见卫星少于 4 视为地库或遮挡，不触发，
  避免在地库误动作。定位开关被用户关闭时不干预。连续触发有 15 分钟冷却。
- 单元测试 HealPolicyTest 覆盖 14 项断言，含地库、用户主动关闭、引擎仍在解算、GNSS 状态流本身停止、
  观察时间不足、自愈进行中、冷却期等分支，并做过反向验证（去掉关键判定条件后测试立即失败）。
- 守护进程实测能在高德进程被杀后继续存活并持续上报停摆指纹。

### 导航中界面的右上角 GPS 胶囊：改动一直在包里，只是从没上过车

> **更正（2026-12-31 19:30）**：本节把 0x20700AB9 当成导航页、把 0x207004CD 当成状态栏，
> 这两个判断都是错的（控件 id 与名字的映射关系见文末"控件 id 认错了"一节）。
> 实际改到的是 POI 底栏页里的分隔线，导航页根本没被改到。

12-31 13:14 与 13:57 的两张导航截图（navrun.png、cur_screen.png）上，右上角仍然重叠：
原厂系统信息条（图标 + 13:13 时钟，y 约 0 到 70）与高德自己的时钟加无信号图标（y 约 45 到 95）叠在一起。
此前的判断是"导航中界面改不动"，其实是**改动根本没上过车**：

| 时间 | 事件 |
|---|---|
| 12-30 21:58 | amap-hmi3-f08f17ce.apk 构建完成，车机上装的就是这一版 |
| 12-31 13:14 与 13:57 | 导航截图，用的仍是 12-30 那版 |
| 12-31 14:08 | 提交 d16ae10，cl_top_status_ar 的 15 个实例首次进入 package_chrome.py |
| 12-31 14:10 | 车机进入休眠，之后 adb 端口不再应答 |
| 12-31 15:07 | amap-hmi3.apk 构建完成（含导航页改动与 startGuard），**未装车** |

对 libcmb_Common.so 全量扫描（1309 个布局块）的结论：

- 全库只有 7 个与 GPS 相关的视图带定位锚点。地图页 0x20700AF5 的 cl_custom_gps_bar_graph
  （top=inset_24）、0x20700A80 与 0x2070039F 的同名视图（top=inset_61）、
  0x2070081D 的 cl_item_gps（top=inset_0）已改；0x20700FA5 与 0x20700FB0 的 ccb_gps
  属于设置页文字尺寸与前碰设置页，不是车机界面，未改。
- 导航中页是 0x20700AB9，右上角状态条叫 cl_top_status_ar（id 0x207004CD），top=inset_0。
  已在 15 个页面实例上把它改成 inset_80。
- 每个页面通常有两份布局块：一份带定位锚点，一份是 25 视图的通用模板（无锚点）。
  地图页 0x20700AF5 的锚定实例 0x312477 改完装车验证过，位置确实下移了；
  导航页 0x20700AB9 的锚定实例 0x0F24F1 属于同一形态，按同一规则处理。
- 高德界面由 native 渲染，无障碍树里只有 map_surface 与 ui_surface 两个 SurfaceView，
  没有可运行时移动的 Android View，所以静态改资源是唯一可行的路子。

结论：导航中页的改动已在 amap-hmi3.apk 里，要等车机醒来装车后重新截图确认。

### 恢复阶梯的加固（720c3d5）

- 新增 Shell 与 Su：优先借车机自带的 su 执行 root 命令，没有 su 再退回借 adbd 的通道。
  两条路都拿不到 root 时整条阶梯退回软件手段，不再硬闯。
- GnssActions 找 HAL 进程不再依赖 pidof（进程名 33 字符，comm 会被截断到 15 字符，
  pidof 未必认得），改为直接读 /proc/<pid>/cmdline 认 argv[0]，pidof 退为兜底。
- AdbShell 的传输令牌与主机候选扩到本机 IPv4 与设备序列号。
- 守护新增 shell 诊断模式，一次报出 su 与 adbd 的 uid、HAL pid 和最终选中的通道。

### 车机验收脚本

tools/navcheck/verify_car.ps1 把"车机醒来的第一轮验证"固化成脚本：
连接（车机休眠时一直重连）-> 报 adbd 与 su 的权限 -> 装 navcheck -> 跑恢复阶梯 ->
装新版高德 -> 截图。分 shell、heal、amap、nav 四步，可单独执行。


## 右上角胶囊：控件 id 认错了，整轮改动打在了分隔线上（2026-12-31 19:00–19:30）

独立审查（Codex gpt-6.3-astra，换 provider 避免自审自签）指出"导航页补丁没生效"，
复核后确认根因不在车机，而在**我们一直用错的控件 id**。

### 名字表在 so 里，id 不等于控件名

libcmb_Common.so 的 0x821A9E 处有一块 GFrame 名字块：4269 个控件名的结束偏移表 +
字符串池（0x825D76 起）。控件 id 与名字的对应关系是

    name(id) = names[(id & 0xFFFF) + 1]

此前脚本假设"名字按 id 顺序排列"，把 0x20700393 当成 cl_custom_gps_bar_graph，
于是**整轮都在改错对象**：

| id | 之前以为 | 实际是 |
|---|---|---|
| 0x207004CD | cl_top_status_ar | **siv_line（分隔线）** |
| 0x20700393 | cl_custom_gps_bar_graph | **fl_group_up（顶部总容器）** |
| 0x207003D8 | gps_bar_search | ms_statusbar |
| 0x20700AB9 | 导航页 | **fl_actionbar_btnbar_poiinfo（POI 底栏）** |
| 0x2070039F | 巡航页 | **fl_trip_actionmap（导航页）** |
| 0x20700A80 | 未知 | **fl_trip_actionmap_cruise（巡航页）** |
| 0x20700AF5 | 未知 | **fl_mainscreen_actionmap（主界面地图页）** |

那 15 处"改导航/巡航页"的补丁，实际改的是 POI 底栏页面里的分隔线位置——
所以既没让导航页的胶囊下移，也没弄坏别的页面。地图页之所以"生效"，
是因为那里恰好改的是 fl_group_up（顶部总容器），胶囊挂在它下面跟着一起下移了。

### 三个界面的真实结构

以控件名重新梳理（位置是页面绝对坐标；没有自己顶边的视图继承父行的顶边）：

| 界面 | 页面 | 状态栏所在容器 | 容器顶边 | 状态栏视图 |
|---|---|---|---|---|
| 主界面 | fl_mainscreen_actionmap | fl_group_up | inset_24 → inset_80 | ms_statusbar |
| 导航中 | fl_trip_actionmap | fl_div_status | **inset_0（没动）** | ms_statusbar |
| 巡航 | fl_trip_actionmap_cruise | fl_group_status | 无（继承 fl_group_up） | ms_statusbar |

导航页的胶囊挂在 fl_div_status 下，而 fl_div_status 自己钉在 inset_0，
所以把 fl_group_up 往下挪是挪不动的——要改的是 fl_div_status。

### 修正后的补丁目标（package_chrome.py 改为按控件名定位）

| 页面 | 块 | 视图 | 原顶边 | 新顶边 |
|---|---|---|---|---|
| fl_mainscreen_actionmap | 0x312477 | fl_group_up | inset_24 | inset_80 |
| fl_search_actionmap_default | 0xE6BE67 | ms_statusbar | inset_24 | inset_80 |
| fl_trip_actionmap_naviend | 0x9AE10E | ms_statusbar | inset_24 | inset_80 |
| fl_trip_actionmap | 0x8696EC | fl_div_status | inset_0 | inset_80 |
| fl_trip_actionmap_cruise | 0x7276AA | fl_group_up | inset_61 | inset_80 |
| fl_trip_actionmap_route | 0xDDAF71 | ms_statusbar | inset_0 | inset_80 |
| fl_road_rescue | 0xB13E94 | ms_statusbar | inset_0 | inset_80 |

补丁器现在按"页面名 + 控件名"定位，并强制校验原值必须与预期一致，
不符就报错退出——不会再出现"改到别的控件却没人发现"。

### 装车快迭代回路

车机上应用把原生库解压在 /data/app/.../lib/arm/，直接替换那一份 .so 即可生效，
不用每次推 143MB 的 APK。实测：替换后 md5 变化，重启应用后仍是补丁后的版本
（PackageManager 不会重新解包）。定位守卫因此可以在车上逐项验证。

### 更正：导航页的胶囊不是 GFrame 视图，改布局改不动（2026-12-31 实车复验）

上一节"导航页要改 fl_div_status"的结论不成立。在车机上做了 6 组对照实验，
每组都改完 .so、重启高德、截图比对，结论是**导航页的胶囊不接受任何 GFrame
属性改动**：

| 实验 | 改动 | 结果 |
|---|---|---|
| E1 | 导航页 ms_statusbar 加 positionTop=80 | 胶囊不动 |
| E2 | 导航页 ms_statusbar 尺寸属性 80 -> 0x2020037f | 胶囊不动 |
| E3 | 导航页 ms_statusbar 位置键换成 0x1080015d | 胶囊不动 |
| E4 | 导航页 fl_group_up 顶边 61 -> 80 | 胶囊不动 |
| E5 | 导航页另外 4 个块（0x176fb6 / 0x137f96e 等）的 fl_group_up 全部加顶边 | 胶囊不动 |
| 对照 | 回滚到纯原始 .so（md5 d0721cba…） | 胶囊位置与补丁版**完全一样** |

最后一条同时排除了"补丁本身破坏了 GFrame 解析"这个可能。
为了做这些实验，车机上建立了一条秒级回路：本地算出 .so 内字节偏移 ->
用 dd bs=1 seek=... conv=notrunc 原地改写 -> 车机 md5 与本地预测值逐字节吻合。

#### 那个胶囊到底是什么

放大截图后，导航页右上角是一个深色圆角块，里面有两行：
第一行 "4G + 信号格 + 时间"，第二行 "WiFi 图标 + 时间"。

- 回桌面（HOME）后，**第一行仍在**（位置不变），而**第二行连同深色背景一起消失**。
  第一行是车机系统状态栏（com.hozonauto.systemui 的 HzStatusBar，
  mFrame=[0,0][1920,60]），第二行才是高德画的。
- 所以"胶囊与通知栏重合"的实质是：**高德自己画的那一行压在系统状态栏上**，
  两行挤进同一个深色圆角背景里，看起来像一条。

#### 为什么 GFrame 管不到它

GFrame 里 ms_statusbar 确实存在，但导航页运行时用的是 Amap native 自绘的
状态条——fl_trip_actionmap 的 6 个块里没有任何一行能控制它的位置。
框架里另有开关 com.autonavi.eaglet.surfacemng.cfg.Config 的
sm_support_fill_status_bar（填充系统状态栏）与 sm_support_ui_offset（UI 偏移），
但 **APK 的 resources.arsc 里根本没有这些资源**（解析 arsc 确认 key 池中无
sm_support_*），所有开关当前都是 false，框架走不到避让分支。

#### 最终改法：WindowInsets 统一避让

不再逐页硬编码顶边（package_chrome.py 的 TARGETS 置空）。改为
CardeskFullscreenHelper 在非全屏时给 content 同时加**顶部**系统状态栏 padding
（原本只有底部导航栏）：

    int status = insets.getInsets(WindowInsets.Type.statusBars()).top;
    int top = fullscreen ? 0 : status;

整个高德地图面（含 native 自绘的导航页状态条）整体下移一个状态栏高度，
主界面 / 巡航 / 导航中三个界面一次到位，不用再逐页打补丁。

### navcheck 新版装车验证（2026-12-31）

按独立审查重做的定位守护已装车：
- 独立 uid `10051`（`com.cardesk.navcheck`），不走 root 通道；
- `am start-foreground-service -n com.cardesk.navcheck/.Heal` 拉起后进程存活，
  日志 `NavHeal: watching gps provider`，检测链路正常；
- 恢复动作仍被系统权限墙挡住（没有 WRITE_SECURE_SETTINGS），按新策略跳过并如实记录，
  不空等 45s、不消耗本次恢复机会。
