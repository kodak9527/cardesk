# 哪吒 L · 岚境主屏测试矩阵与不变量（未知 bug 发现用）

> 目标：不只防已修 bug 回归，而是用状态组合、随机操作、故障注入和长稳观察，把未知问题尽量提前撞出来。

## 1. 状态维度（每次发版至少覆盖两两组合）

| 维度 | 取值 |
|---|---|
| UI 层 | 岚境首页 / 设置 / 车辆 / 能量中心 / 空调 / 应用抽屉 / 快速车控 / 网络弹窗 / 画中画全屏 |
| 车辆 | P / R / D、驻车 / 行驶、露营模式、充电 / 放电、门/窗/尾门/后视镜/油箱锁状态变化 |
| 日夜 | 日间 / 夜间、手动切换、光感缺失、时间跨 06:00 / 18:30 |
| 连接 | Wi-Fi 关 / 开未连 / 已连；蓝牙关 / 开未连 / 已连 / 放歌；断网 |
| 地图 | 未启动 / 巡航 / 导航 / 搜索 / 缩放 / 拖动 / 回车位 / 露营界面 / 高德被杀 |
| 系统 | 亮屏 / 息屏唤醒 / 重启 / 在线更新 / 强杀 / 无障碍服务掉线 / 副驾屏 display 1 |
| 外部 | 原厂桌面 / 原厂设置 / 原厂空调 / 360 / 来电 / 通知 / 方向盘按键 |

## 2. 两两组合矩阵（示例基线，可按版本扩展）

| # | 组合 | 重点检查 |
|---|---|---|
| 1 | 导航中 + 蓝牙放歌切歌（同歌手 / 歌手为空） | 音乐卡歌名与实际一致；地图不黑屏 |
| 2 | 导航中 + 手动切夜间 + 设置返回 | Wi-Fi/蓝牙/电量状态不丢；无旧 Dock/旧页闪现 |
| 3 | 露营模式 + 高德画中画 | 露营界面按钮/缩放可点；退出露营后地图恢复 |
| 4 | 画中画拖动/缩放 + 同时点顶栏/返回 | 触摸不崩溃；无障碍服务不掉线 |
| 5 | 高德搜索页 + 返回桌面 + 再进设置 | 页面不串层；输入法/焦点正常 |
| 6 | 设置/车辆/空调打开 + 点弹窗外 + 返回 | 每次只关一层；底部无残影 |
| 7 | 空调 OFF + 按摩默认态 | 按摩为 0 档，不显示“按摩3 强度中” |
| 8 | 空调 ON + 按摩 0→1→2→3→0 | 档位条/提醒与车端写值一致 |
| 9 | 快速车控增删/排序 + 回首页 | 右下 Dock 1~4 个图标立即同步 |
| 10 | 油箱锁锁止/解锁 + 左侧卡片 | 图标亮=解锁可开；灭=锁止；无重复入口 |
| 11 | Wi-Fi 仅开启未连接 + 切换日夜 | Wi-Fi 不冒充已连接；蓝牙/Wi-Fi 状态保持 |
| 12 | Wi-Fi 已连接但默认路由是有线/蜂窝 | Wi-Fi 仍按已连接高亮 |
| 13 | 高德无 GNSS fix + 定位桥接 | 有新鲜位置注入；“定位问题诊断”不常驻 |
| 14 | 高德进程强杀 + 回到桌面 | 自动重拉/不黑屏；重启后触摸仍可用 |
| 15 | 无障碍服务 crashed + 启动 CarDesk | 1.8s 后自动重绑；触摸恢复 |
| 16 | 在线更新/直装 + 正在导航 | 不重启生效；权限/appop 保留 |
| 17 | 重启车机 + CarDesk 首次启动 | 原厂底栏隐藏、满屏 1920×1080、旧 Dock 不出现 |
| 18 | 亮屏/息屏/唤醒 + 夜间模式 | 状态回灌正确，不出现默认未知态 |
| 19 | 副驾屏 display 1 + 设置/主题切换 | 两屏独立布局；无原厂底栏覆盖 |
| 20 | 低内存/存储满/断网 | 不崩溃；提示可读；恢复后状态正常 |

## 3. 自动检查的不变量（Logcat / dumpsys / 截图）

- 无 `FATAL EXCEPTION`、`ANR in com.cardesk.netal`、`Path bounds must not be negative`、`CarDesk/App.*stack=`。
- `pidof com.cardesk.netal` 持续存在；`Crashed services` 不残留 `NetaDockAccessibilityService`。
- 页号始终为岚境首页；旧 `DockBarView / ShellStatusBar / NetaStrip / 全局 Dock` 不可见。
- 油箱锁语义、按摩 0~3 档、快捷车控 1~4 个、Wi-Fi 三态、蓝牙标题策略由单测固定。
- 画中画触摸坐标全程 `0 <= x <= displayW-1`、`0 <= y <= displayH-1`；地图不黑屏、底部内容不裁切。
- 定位：`系统 gps 测试 Provider 已就绪` 或已缓存系统最后定位；持续有新鲜位置注入。

## 4. 命令

```powershell
# 1) 关键不变量单测（纯 JVM，秒级；-Rebuild 会先构建 netalFull）
powershell -ExecutionPolicy Bypass -File tools/run_unit_tests.ps1 -Rebuild

# 2) 安全随机测试（默认避开会改车控/设置的随机坐标；稳定后可试 -Chaos）
powershell -ExecutionPolicy Bypass -File tools/fuzz_netal.ps1 -Minutes 10 -Seed 12345
powershell -ExecutionPolicy Bypass -File tools/fuzz_netal.ps1 -Minutes 10 -Chaos

# 3) 长稳观察（每 30 秒一轮打开/关闭浮层 + 地图拖动 + 每 5 轮切日夜，输出 metrics.csv）
powershell -ExecutionPolicy Bypass -File tools/soak_netal.ps1 -Minutes 120 -CycleSeconds 30

# 4) 发版门禁：构建 + 单测；带 -WithDevice 时追加实车随机/长稳
powershell -ExecutionPolicy Bypass -File tools/run_guards_netal.ps1 -WithDevice -FuzzMinutes 10 -SoakMinutes 0
```

产物默认在 `app/build/neta-fuzz/<时间>/`、`app/build/neta-soak/<时间>/`；失败时自动保存 `logcat-*`、`crash-*`、`window-*`、`accessibility-*`、`package-*` 和失败截图。

## 5. 建议节奏

- 每次提交/发版前：`run_unit_tests.ps1` 必过 + 实车冒烟清单。
- 每次发版前：`fuzz_netal.ps1 -Minutes 10` + 真实道路测试。
- 每周/每轮大改：`soak_netal.ps1 -Minutes 120`（或过夜 8h）+ preview 渠道观察。
- 高风险改动（触摸/虚拟屏/无障碍/换肤/安装）额外跑一次 `-Chaos` 和故障注入（强杀高德/CarDesk、关定位/蓝牙/Wi-Fi）。
