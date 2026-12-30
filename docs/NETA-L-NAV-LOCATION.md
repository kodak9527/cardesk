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
3. 补偿只在系统定位失效或冻结时启用，系统定位正常时完全不介入。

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

## 补偿触发条件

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

### 根因

以下现场由补丁自带的独立订阅抓取，不依赖任何手动操作：

    diag  systemAlive=false  knownAge=480088 → 877019 → 1407295
    SNAPSHOT system-gps-silent  locationMode=3 gpsEnabled=true fine=true coarse=true background=true
    dumpsys location  gps provider 5 个订阅者（含补丁订阅，interval=1s）monitoring location: true
                     last location satellites=2 maxCn0=16 meanCn0=15

- 系统定位开关、权限、provider 全部正常，订阅者都在。
- GPS 硬件只有 2 颗星、C/N0 16（正常室外为 20–22 星、50–53），无法解算。
- 系统 lastKnownLocation 长期冻结在旧值上，年龄持续增长。
- 高德注册 GPS 监听后 0.13–0.27 秒内自行注销并不再注册（attached 紧跟 detached）。
  用户手动拨一次定位开关，系统发出 `android.location.PROVIDERS_CHANGED`，高德才重新注册。
- 旧补丁的 gpsPresent 只判断 lastKnownLocation 是否存在，把"系统已停摆"误判成"系统正常"，
  原厂补偿分支因此永远启动不了。

结论：断点在系统 GPS 无输出，不在高德自身。高德发现收不到定位就放弃注册，补丁随之失去
回调通道，只能等用户手动重启系统定位。

### 修正

1. gpsPresent 改为以独立订阅的实际回调为准（systemAlive），lastKnownLocation 只在系统活着时
   作为取值来源。系统停摆时按"无系统定位"处理，原厂自洽锚点 pure 立即建立。
2. 车辆静止时每 5 秒送一次原厂当前坐标（仅系统停摆时），避免高德停在"定位中"。
   推送的是原厂每秒轮询的当前读数，不是刷新历史坐标的时间戳。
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

补丁无法让 GPS 硬件重新收到卫星信号。系统停摆期间位置来自原厂融合定位，系统 GPS 恢复后
自动回归主源。如果原厂接口本身也停止输出，补丁不会伪造位置。
