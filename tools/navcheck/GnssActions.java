package com.cardesk.navcheck;

import android.location.LocationManager;
import android.os.UserHandle;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * GNSS 恢复动作。
 *
 * 2026-12-31 实车测得的结论：
 *   GNSS 模块与 TBOX 一直正常（pty 上 GGA/RMC 每秒更新，9 颗星 HDOP 0.4），
 *   真正坏掉的是 HAL 会话——框架收不到任何卫星状态与定位。
 *   重建 GPS provider 会话（关一次再开一次）立刻恢复，
 *   而单独重启 HAL 服务无效（而且那属于动系统服务，不做）。
 *
 * 权限现实：这台车机的应用拿不到 WRITE_SECURE_SETTINGS，
 *   反射调用 setProviderEnabledForUser 会被服务端拒绝；
 *   厂商扩展命令要 ACCESS_LOCATION_EXTRA_COMMANDS（签名级）。
 *   所以每个动作先做能力探测，做不了就直接跳过，不要白等。
 */
public final class GnssActions {

    static final String TAG = "NavHeal";
    static final String GPS = "gps";
    /** 厂商引擎可能认识的扩展命令，逐个尝试 */
    static final String[] EXTRA_COMMANDS = {
            "force_time_injection", "force_psds_injection", "delete_aiding_data", "reinitialize"
    };

    private GnssActions() { }

    /**
     * 让 gps provider 完整停一次再起，换一次与 HAL 的会话。
     *
     * 安卓 11 的 LocationManager 没有 setProviderEnabled，只有
     * setProviderEnabledForUser(String, boolean, UserHandle)，后者是白名单接口，
     * 不受隐藏 API 限制。老版本只有 setProviderEnabled，两个都试。
     *
     * 关键：一定要把它打开。关得掉却开不回来，会把车机定位留在关闭状态，
     * 所以开启失败要反复重试，并把最终状态回读给调用方。
     *
     * @return true 表示 provider 已被重新打开
     */
    public static boolean providerCycle(LocationManager lm) {
        if (lm == null) return false;
        Object user = currentUser();
        Method forUser = user == null ? null
                : findMethod("setProviderEnabledForUser", String.class, boolean.class, UserHandle.class);
        Method legacy = forUser == null ? findMethod("setProviderEnabled", String.class, boolean.class) : null;
        if (forUser == null && legacy == null) {
            Log.w(TAG, "no provider toggle method, skip provider cycle");
            return false;
        }
        try {
            if (forUser != null) {
                Object off = forUser.invoke(lm, GPS, false, user);
                Log.i(TAG, "provider disabled forUser=" + off);
            } else {
                legacy.invoke(lm, GPS, false);
                Log.i(TAG, "provider disabled legacy");
            }
        } catch (Throwable t) {
            Log.w(TAG, "disable provider failed: " + describe(t));
            return false;
        }
        sleep(2000);
        // 一定要把它打开：开的时候出错要重试
        boolean on = false;
        for (int i = 0; i < 5 && !on; i++) {
            try {
                if (forUser != null) {
                    Object res = forUser.invoke(lm, GPS, true, user);
                    // 安卓 11 的 setProviderEnabledForUser 返回 boolean：
                    // 写 LOCATION_PROVIDERS_ALLOWED 成功才返回 true
                    on = res instanceof Boolean ? (Boolean) res : true;
                } else {
                    legacy.invoke(lm, GPS, true);
                    on = true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "enable provider attempt " + i + " failed: " + describe(t));
                sleep(1000);
            }
        }
        if (!on) {
            // 最后再试一次，并且明确告警：定位可能被留在关闭状态
            Log.e(TAG, "provider could not be re-enabled, gps may be off");
        }
        Log.i(TAG, "provider cycle on=" + on + " enabledNow=" + providerEnabled(lm));
        return on;
    }

    /** 回读 gps provider 当前是否打开。 */
    public static boolean providerEnabled(LocationManager lm) {
        if (lm == null) return false;
        try {
            return lm.isProviderEnabled(GPS);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 逐个下发厂商扩展命令。没有签名级权限就直接跳过。 */
    public static boolean extraCommands(LocationManager lm, boolean permitted) {
        if (lm == null) return false;
        if (!permitted) {
            Log.w(TAG, "ACCESS_LOCATION_EXTRA_COMMANDS not granted, skip extra commands");
            return false;
        }
        boolean any = false;
        for (String command : EXTRA_COMMANDS) {
            try {
                boolean accepted = lm.sendExtraCommand(GPS, command, null);
                any |= accepted;
                Log.i(TAG, "extra command " + command + " accepted=" + accepted);
            } catch (Throwable t) {
                Log.w(TAG, "extra command " + command + " failed: " + describe(t));
            }
        }
        return any;
    }

    /** 取当前进程的 UserHandle。白名单接口，拿不到就退回 user 0。 */
    static Object currentUser() {
        try {
            Class<?> process = Class.forName("android.os.Process");
            Method method = process.getMethod("myUserHandle");
            Object user = method.invoke(null);
            if (user != null) return user;
        } catch (Throwable ignored) { }
        try {
            Method of = UserHandle.class.getMethod("of", int.class);
            return of.invoke(null, 0);
        } catch (Throwable ignored) { }
        return null;
    }

    static Method findMethod(String name, Class<?>... types) {
        try {
            return LocationManager.class.getMethod(name, types);
        } catch (Throwable ignored) { }
        try {
            return LocationManager.class.getDeclaredMethod(name, types);
        } catch (Throwable ignored) { }
        return null;
    }

    /** 把异常链展开，打印服务端真正的拒绝原因。 */
    static String describe(Throwable t) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 5) {
            if (depth > 0) sb.append(" <- ");
            sb.append(cur.getClass().getSimpleName()).append(": ").append(cur.getMessage());
            cur = cur.getCause();
            depth++;
        }
        return sb.toString();
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
