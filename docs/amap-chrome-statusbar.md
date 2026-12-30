# 新版高德：通知栏（顶部系统状态栏）被隐藏的问题

> 2026-12-30 实车分析。用户诉求：**放大（全图）时隐藏导航栏和通知栏可以接受，
> 缩小（还原）时必须把顶部通知栏显示出来。**

## 现象

打开新版高德（com.autonavi.amapautolite）后，哪吒顶部那条系统状态栏不见了。
12:17 的实车截图里右上角那个「车图标 / 4G / 信号 / 12:17 / Home」胶囊**不是**系统状态栏，
是原厂 launcher 自己画的（窗口 `com.hozonauto.launcher/MainHomeActivity`，位于高德窗口之上）。

## 证据（dumpsys，只读）

```
Window #5  Launcher NavBar        (0,0)(1920x90)   ty=NAVIGATION_BAR  package=com.hozonauto.netahome
Window #7  HzStatusBar             (0,0)(fillx60)   ty=STATUS_BAR      package=com.hozonauto.systemui
Window #16 amapautolite/MainMapActivity
            mAttrs={(0,0)(fillxfill) ... ty=BASE_APPLICATION fmt=TRANSLUCENT sysuil=true}
            mSystemUiVisibility=0x251d
            mViewVisibility=0x8  mObscured=true
Window #17 hozonauto.launcher/MainHomeActivity  (0,0)(fillxfill) fmt=TRANSLUCENT
```

`0x251d` 拆开就是：

| 位 | 标志 | 作用 |
|---|---|---|
| 0x2000 | IMMERSIVE_STICKY | 沉浸 |
| 0x0400 | HIDE_NAVIGATION | 隐藏底部导航条 |
| 0x0100 | **FULLSCREEN** | **隐藏顶部状态栏** |
| 0x0010 | LAYOUT_HIDE_NAVIGATION | 布局 |
| 0x0008 | LAYOUT_FULLSCREEN | 布局 |
| 0x0004 | LAYOUT_STABLE | 布局 |

关键点：**FULLSCREEN(0x100) 就是让 systemui 隐藏 `HzStatusBar` 的那一位。**
只要它还在，顶部通知栏永远不会出现 —— 与高德是不是全屏无关。

另外：

- `settings get global policy_control` = `null` → 不是全局沉浸策略干的，就是高德自己请求的；
- `mViewVisibility=0x8`（GONE）→ 状态栏窗口被判定不可见；
- 哪吒分屏协议把所有应用 task 放在 `Rect(600, 6 - 1914, 1080)`（左侧 600px 是原厂左栏），
  顶部只让出 6px，secondary 区域本来就压着状态栏；
- 车机上**没有装 cardesk**（`pm list packages | grep cardesk` 只有采集器），
  主屏跑的是原厂 `com.hozonauto.launcher` + 新版高德 —— 所以改动只能落在**高德 APK 的补丁**里，
  不碰系统分区、不碰原厂 APK。

## 修复

补丁类 `tools/amap-hmi/CodeskFullscreenHelper.java`（包名 `com.autonavi.amapauto`，
由 `classes.dex` 里的 `MainMapActivity.smali:58` 调用 `install(Activity)`）改成双态：

| 状态 | splitState | systemUiVisibility | 效果 |
|---|---|---|---|
| 放大（全图） | 2 | 含 FULLSCREEN + IMMERSIVE_STICKY + HIDE_NAVIGATION | 状态栏与底部导航条都隐藏，地图铺满 |
| 缩小（还原） | 0 | **去掉 FULLSCREEN / IMMERSIVE_STICKY**，保留 HIDE_NAVIGATION | 顶部系统状态栏回来，底部原厂导航条继续隐藏，地图铺到底 |

要点：

1. **默认态是「还原」** —— 一打开高德通知栏就在，不需要先点按钮。
2. **持续纠正**：高德自己在 `onResume` / `onWindowFocusChanged` 会把沉浸式加回来
   （江淮适配层 `JiangHuaiS811Impl` 还会对 `systemUiVisibility` 做 `|= 0x2`），
   一次性设置会被覆盖。所以每 400ms 巡检一次：
   放大态补齐沉浸位，还原态清掉 FULLSCREEN/IMMERSIVE_STICKY 并调
   `WindowInsetsController.show(statusBars())`（Android 11 起 insets controller 才是真开关）。
3. **按钮避让**：恢复的放大按钮（`id 0x7f0f0ff1`）右移 48+16dp，
   贴在高德自带的全屏按钮**左侧**并排，不重叠。
4. **不再引用 `CardeskSerialLocation`**：直读 `/dev/pts/0` 的串口定位方案已被
   `Hmi`（连原厂 `INavInfoService.getLastLocation()`）取代，两套定位同跑会互相覆盖。

## 顺带修复的两个问题

旧构建脚本的 `d8` 把 base 里**老的 helper dex** 一起合编进 `classes2.dex`，
于是 `CardeskSerialLocation` 一直跟着跑；而且当 `classes2.dex` 被整体替换成
「只有 Hmi+Coords」时，**放大键与日夜自动同步又整个丢了**（现装车包
`amap-hmi1.apk` 就是这种状态，所以那套功能当时是失效的）。

现在 `classes2.dex` = `Hmi` + `Coords` + 新 `CardeskFullscreenHelper`，串口定位不再打包。

## 验证（不需要看屏幕）

```powershell
adb -s 10.0.0.2:15555 shell "logcat -d | grep CardeskAmapHelper | tail -8"
adb -s 10.0.0.2:15555 shell "dumpsys window windows | grep -A 14 'amapautolite/com.autonavi.amapauto.MainMapActivity' | grep -E 'mSystemUiVisibility|mViewVisibility'"
adb -s 10.0.0.2:15555 shell "dumpsys window windows | grep -A 16 'Window #7' | grep -E 'mViewVisibility|Surface: shown'"
```

判定：还原态时高德窗口的 `mSystemUiVisibility` **不应再含 0x100**，
`HzStatusBar` 的 `mViewVisibility` 应为 0x0、surface shown=true。

## 版本与回滚

| 项 | 值 |
|---|---|
| 产物 | `%LOCALAPPDATA%\Temp\opencode\smali\amap-hmi2.apk` |
| 大小 | 142,833,007 字节 |
| SHA-256 | `0c810d7661ab9d88215841e6fbca5433e16564f866014cdacd47c2dc87f73436` |
| 签名证书 SHA-256 | `2eda4992895f52895a61d46cb61c7403965d8ed027caf6669efb688387e996f7`（与旧包一致，可覆盖安装） |
| 车机安装时间 | 2026-12-30 12:43:37 |
| 车机 base.apk MD5 | `81639fd77d133f896c779647af0239f9`（与本地产物一致） |
| 回滚包 | 车机 `/data/local/tmp/amap-backup-20261230.apk`（安装前的旧包） |

回滚：`adb install -r /data/local/tmp/amap-backup-20261230.apk`。
