package android.util;

/**
 * 只为在 JVM 上跑离线自测而存在的桩。
 *
 * 真机上用的是系统里的 android.util.Log，这个类不打包进 APK：
 * 构建时它只作为 d8 的 --lib 依赖和自测时的 classpath 出现。
 */
public final class Log {

    private Log() { }

    public static int v(String tag, String msg) { return print("V", tag, msg, null); }
    public static int d(String tag, String msg) { return print("D", tag, msg, null); }
    public static int i(String tag, String msg) { return print("I", tag, msg, null); }
    public static int w(String tag, String msg) { return print("W", tag, msg, null); }
    public static int e(String tag, String msg) { return print("E", tag, msg, null); }

    public static int d(String tag, String msg, Throwable t) { return print("D", tag, msg, t); }
    public static int i(String tag, String msg, Throwable t) { return print("I", tag, msg, t); }
    public static int w(String tag, String msg, Throwable t) { return print("W", tag, msg, t); }
    public static int e(String tag, String msg, Throwable t) { return print("E", tag, msg, t); }

    private static int print(String level, String tag, String msg, Throwable t) {
        System.out.println(level + "/" + tag + ": " + msg + (t == null ? "" : " | " + t));
        return 0;
    }
}
