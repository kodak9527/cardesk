package android.app;

/**
 * 编译期桩类。android.app.HozonPermissionManager 是车机厂商框架里的隐藏类，不在公开 SDK 中，
 * javac 无法直接引用。这里造一个同包同名的桩，只为让 javac 能生成 invoke-virtual 指令：
 * 运行时 ART 会解析到真机 framework.jar 里的真类。
 *
 * 这个桩只在编译期存在，不会被打进 APK。
 */
public class HozonPermissionManager {
    public void grantRuntimePermission(String permissionName) { }
    public void revokeRuntimePermission(String permissionName) { }
}
