package com.cardesk.navcheck;

import android.location.LocationManager;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * GNSS 恢复动作。按代价从低到高排成阶梯，前面的手段失败才用后面的。
 *
 * 停摆指纹：GNSS 引擎活着、可见 20 颗以上卫星，但参与解算的卫星恒为 0，
 * 系统 GPS 不再产出定位，AOSP 三个 provider 的 last location 全为 null。
 */
public final class GnssActions {

    static final String TAG = "NavHeal";
    static final String GPS = "gps";
    /** GNSS HAL 进程名，init 会在它异常退出后自动拉起 */
    static final String HAL_PROCESS = "android.hardware.gnss@1.0-service";

    /** 厂商引擎可能认识的扩展命令，逐个尝试 */
    static final String[] EXTRA_COMMANDS = {
            "force_time_injection", "force_psds_injection", "delete_aiding_data", "reinitialize"
    };

    private GnssActions() { }

    /**
     * 让 gps provider 完整停一次再起，换一次与 HAL 的会话。
     * 比翻 location_mode 更彻底：后者停的是主开关，这里停的是 provider 本身。
     */
    public static boolean providerCycle(LocationManager lm) {
        if (lm == null) return false;
        try {
            Method method = findSetProviderEnabled();
            if (method == null) {
                Log.w(TAG, "setProviderEnabled not reachable, skip provider cycle");
                return false;
            }
            method.invoke(lm, GPS, false);
            sleep(2000);
            method.invoke(lm, GPS, true);
            Log.i(TAG, "provider cycle done");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "provider cycle failed: " + t);
            return false;
        }
    }

    /**
     * setProviderEnabled 是 @hide 接口，不在公开 SDK 里，只能反射调用。
     * 应用 targetSdk 28，隐藏 API 只告警不拦截。
     */
    static Method findSetProviderEnabled() {
        try {
            Method method = LocationManager.class.getDeclaredMethod("setProviderEnabled",
                    String.class, boolean.class);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) { }
        try {
            Method method = LocationManager.class.getMethod("setProviderEnabled",
                    String.class, boolean.class);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) { }
        return null;
    }

    /** 逐个下发厂商扩展命令。 */
    public static boolean extraCommands(LocationManager lm) {
        if (lm == null) return false;
        boolean any = false;
        for (String command : EXTRA_COMMANDS) {
            try {
                boolean accepted = lm.sendExtraCommand(GPS, command, null);
                any |= accepted;
                Log.i(TAG, "extra command " + command + " accepted=" + accepted);
            } catch (Throwable t) {
                Log.w(TAG, "extra command " + command + " failed: " + t);
            }
        }
        return any;
    }

    /**
     * 重启 GNSS HAL 服务。这是软件层面唯一能重置引擎会话的手段，
     * 需要 adbd 以 root 运行；用户明确授权：只在停摆时触发一次。
     * 不修改系统文件、分区、SELinux，也不重启车机本身。
     */
    public static boolean restartHal() {
        if (!AdbShell.rootShellAvailable()) {
            Log.w(TAG, "adbd not root, skip HAL restart");
            return false;
        }
        String before = AdbShell.run("pidof " + HAL_PROCESS, 6000);
        if (before == null || before.trim().isEmpty()) {
            Log.w(TAG, "HAL process not found, skip restart");
            return false;
        }
        String pid = before.trim();
        Log.i(TAG, "restart HAL, pid before=" + pid);
        AdbShell.run("kill -9 " + pid, 6000);
        for (int i = 0; i < 20; i++) {
            sleep(1000);
            String now = AdbShell.run("pidof " + HAL_PROCESS, 6000);
            if (now == null) continue;
            String current = now.trim();
            if (!current.isEmpty() && !current.equals(pid)) {
                Log.i(TAG, "HAL restarted, pid after=" + current);
                return true;
            }
        }
        Log.w(TAG, "HAL did not come back");
        return false;
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
