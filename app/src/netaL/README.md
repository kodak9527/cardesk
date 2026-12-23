# 哪吒 L 独立桌面

Android 8.0 起，横屏。使用 CarDesk 壁纸渲染器及图标，独立包 com.cardesk.netal。此版本没有原版的 ECARX 控制、模拟车况或后台服务。

停车后安装 app/build/netaL/CarDesk-NetaL.apk，先从应用列表打开，测试系统设置、应用启动和返回。长按应用可收藏或取消，首页最多五项，空位按名称补齐。确认能返回原厂桌面后再尝试在系统默认应用中选择「哪吒 L 桌面」。回退时先恢复原厂默认桌面，再卸载本应用。部分固件可能锁定默认桌面。

属性来自 car_properties.json（SHA-256 772F9064D12E9CD21FDCA80575FA6656C7279A1B95124EBEC04D67847E787606），assets/signals.json 保存所选字段和原始枚举。前台每轮间隔 3 秒尝试读取 car_service。HZ_GEAR_STATUS 的 1=P、4=D，0 表示维持，无法确定挡位。门区为 1/4/16/64。SOC、里程、温度和胎压未推断单位或缩放。仅用于调试，以原车仪表为准。普通 APK 可能受系统签名权限或隐藏 API 限制。

构建使用 Windows PowerShell、JAVA17_HOME 指向 JDK 17、ANDROID_HOME 指向含平台 35 和 Build Tools 35.0.0 的 SDK、本机 Gradle 8.9 wrapper 缓存和默认 Android 调试密钥。运行本目录 build.ps1。原项目 assembleDebug 不包含这个独立入口。
