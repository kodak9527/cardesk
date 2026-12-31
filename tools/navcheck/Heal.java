package com.cardesk.navcheck;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.io.FileWriter;
import java.io.PrintWriter;
import java.lang.reflect.Method;

/**
 * 定位自愈守护。跑在 com.cardesk.navcheck 自己的 uid 下，
 * 这样即便高德进程被系统杀掉，守护依然活着能把定位救回来。
 *
 * 它不碰车机底层：只调用原厂应用自己用的那套厂商权限接口
 * （android.app.HozonPermissionManager，具名服务 "hozon_permission"），
 * 动作与用户在原厂设置里手动"关闭定位 -> 打开定位 -> 选 364 天"完全一致。
 */
public class Heal extends Service {

    static final String TAG = "NavHeal";
    static final String PERM_FINE = "android.permission.ACCESS_FINE_LOCATION";
    static final String PERM_COARSE = "android.permission.ACCESS_COARSE_LOCATION";
    static final String VENDOR_SERVICE = "hozon_permission";
    static final String VENDOR_SWITCH = "SWITCH_PERMISSION_LOCATION_CHECKED";
    static final String VENDOR_AUTH_TIME = "SENSOR_LOCATION_AUTHORIZED_TIME";

    final Handler main = new Handler(Looper.getMainLooper());
    HandlerThread workerThread;
    Handler worker;

    LocationManager lm;
    PrintWriter history;

    volatile long obsStartAt, lastFixAt, lastSatAt, lastHealAt, healStartAt;
    volatile int visible, used;
    volatile boolean healing;
    volatile String lastResult = "none";

    final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location location) {
            lastFixAt = SystemClock.elapsedRealtime();
        }
        @Override public void onProviderEnabled(String provider) { }
        @Override public void onProviderDisabled(String provider) { }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    };

    final GnssStatus.Callback gnssCallback = new GnssStatus.Callback() {
        @Override public void onSatelliteStatusChanged(GnssStatus status) {
            lastSatAt = SystemClock.elapsedRealtime();
            visible = status.getSatelliteCount();
            used = 0;
            for (int i = 0; i < visible; i++) if (status.usedInFix(i)) used++;
        }
        @Override public void onStarted() { }
        @Override public void onStopped() {
            lastSatAt = 0; visible = 0; used = 0;
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (workerThread == null) {
            startForegroundNotification();
            try {
                history = new PrintWriter(openFileOutput("heal.log", MODE_APPEND), true);
            } catch (Exception e) {
                history = null;
            }
            lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            obsStartAt = SystemClock.elapsedRealtime();
            workerThread = new HandlerThread("navheal");
            workerThread.start();
            worker = new Handler(workerThread.getLooper());
            startWatching();
            worker.post(this::monitor);
        }
        if (intent != null) {
            String mode = intent.getStringExtra("mode");
            if ("grant".equals(mode) || "revokegrant".equals(mode)) {
                worker.post(() -> runHeal("manual:" + mode, mode));
            } else if ("dump".equals(mode)) {
                Log.i(TAG, "dump " + snapshot());
            } else if ("diag".equals(mode)) {
                worker.post(this::dumpVendor);
            }
        }
        return START_STICKY;
    }

    void startForegroundNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("heal", "导航定位守护",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "heal")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("导航定位守护运行中")
                .setContentText("系统定位停摆时自动恢复，无需手动操作")
                .build());
    }

    void startWatching() {
        try {
            lm.requestLocationUpdates("gps", 1000, 0, listener, Looper.getMainLooper());
            lm.registerGnssStatusCallback(gnssCallback, main);
            Log.i(TAG, "watching gps provider");
        } catch (Throwable t) {
            Log.w(TAG, "watch failed", t);
        }
    }

    /** 主循环：判定是否需要自愈。 */
    void monitor() {
        long now = SystemClock.elapsedRealtime();
        int decision = HealPolicy.decide(now, obsStartAt, lastFixAt, lastSatAt, visible, used,
                masterOn(), vendorOn(), healing, healStartAt, lastHealAt);
        if (decision == HealPolicy.TRIGGER) {
            Log.i(TAG, "TRIGGER " + snapshot());
            runHeal("policy", "revokegrant");
            return;
        }
        worker.postDelayed(this::monitor, 5000);
    }

    boolean masterOn() {
        try {
            return Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE, 0) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    boolean vendorOn() {
        try {
            return Settings.Global.getInt(getContentResolver(), VENDOR_SWITCH, 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 执行自愈。mode:
     *   grant       只重新授权
     *   revokegrant 先撤销再授权（等价于原厂"关闭定位 -> 打开定位 -> 选 364 天"）
     */
    void runHeal(String reason, String mode) {
        long t0 = SystemClock.elapsedRealtime();
        healing = true;
        healStartAt = t0;
        lastHealAt = t0;
        String before = snapshot();
        Log.i(TAG, "HEAL begin reason=" + reason + " mode=" + mode + " " + before);

        boolean revoked = true;
        boolean granted = true;
        if ("revokegrant".equals(mode)) {
            revoked = vendorCall("revoke", PERM_FINE);
            revoked &= vendorCall("revoke", PERM_COARSE);
            sleep(3000);
        }
        granted = vendorCall("grant", PERM_FINE);
        granted &= vendorCall("grant", PERM_COARSE);
        // 让原厂设置页里的开关状态与实际一致（写不进去就算了，权限本身已经生效）
        writeGlobalInt(VENDOR_SWITCH, 1);
        writeGlobalLong(VENDOR_AUTH_TIME, System.currentTimeMillis());

        boolean recovered = false;
        long deadline = t0 + HealPolicy.HEAL_WAIT_MS;
        while (SystemClock.elapsedRealtime() < deadline) {
            sleep(2000);
            if (lastFixAt > t0) { recovered = true; break; }
        }
        healing = false;
        lastResult = "recovered=" + recovered + " revoke=" + revoked + " grant=" + granted;
        Log.i(TAG, "HEAL end " + lastResult + " " + snapshot());
        write("HEAL " + reason + " mode=" + mode + " " + lastResult + " " + snapshot());

        worker.postDelayed(this::monitor, 5000);
    }

    /** 调厂商权限管理器的隐藏接口（实现见 Vendor.smali）。 */
    boolean vendorCall(String method, String permission) {
        try {
            if ("grant".equals(method)) {
                Vendor.grant(this, permission);
            } else if ("revoke".equals(method)) {
                Vendor.revoke(this, permission);
            } else {
                return false;
            }
            Log.i(TAG, "vendor " + method + "(" + permission + ") ok");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "vendor " + method + " failed: " + t);
            return false;
        }
    }

    /** 隐藏 API 的方法不一定是 public，getDeclaredMethod + setAccessible 更稳。 */
    static Method findMethod(Class<?> cls, String name, Class<?>... args) {
        try {
            Method m = cls.getDeclaredMethod(name, args);
            m.setAccessible(true);
            return m;
        } catch (Throwable ignored) { }
        try {
            Method m = cls.getMethod(name, args);
            m.setAccessible(true);
            return m;
        } catch (Throwable ignored) { }
        return null;
    }

    static String describe(Method m) {
        StringBuilder sb = new StringBuilder();
        sb.append(m.getName()).append('(');
        Class<?>[] ps = m.getParameterTypes();
        for (int i = 0; i < ps.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(ps[i].getName());
        }
        sb.append(") -> ").append(m.getReturnType().getName());
        return sb.toString();
    }

    /** 把厂商权限管理器的方法签名全部打出来，便于对照。 */
    void dumpVendor() {
        try {
            Object svc = getSystemService(VENDOR_SERVICE);
            Log.i(TAG, "vendor svc=" + (svc == null ? "null" : svc.getClass().getName()));
            if (svc == null) return;
            Class<?> cls = svc.getClass();
            Log.i(TAG, "vendor super=" + cls.getSuperclass() + " ifaces=" + java.util.Arrays.toString(cls.getInterfaces()));
            for (Method m : cls.getDeclaredMethods()) {
                Log.i(TAG, "vendor declared " + describe(m));
            }
            for (Method m : cls.getMethods()) {
                Log.i(TAG, "vendor public " + describe(m));
            }
        } catch (Throwable t) {
            Log.w(TAG, "dumpVendor failed", t);
        }
    }

    void writeGlobalInt(String key, int value) {
        try {
            Settings.Global.putInt(getContentResolver(), key, value);
        } catch (Throwable t) {
            Log.w(TAG, "putInt " + key + " failed: " + t);
        }
    }

    void writeGlobalLong(String key, long value) {
        try {
            Settings.Global.putLong(getContentResolver(), key, value);
        } catch (Throwable t) {
            Log.w(TAG, "putLong " + key + " failed: " + t);
        }
    }

    void write(String line) {
        if (history == null) return;
        history.println(line);
        history.flush();
    }

    String snapshot() {
        long now = SystemClock.elapsedRealtime();
        return "master=" + masterOn() + " vendor=" + vendorOn()
                + " fixAge=" + (lastFixAt == 0 ? "none" : String.valueOf(now - lastFixAt))
                + " satAge=" + (lastSatAt == 0 ? "none" : String.valueOf(now - lastSatAt))
                + " sats=" + visible + " used=" + used
                + " healing=" + healing + " last=" + lastResult;
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (worker != null) {
            worker.removeCallbacksAndMessages(null);
            worker.post(() -> {
                try {
                    lm.removeUpdates(listener);
                    lm.unregisterGnssStatusCallback(gnssCallback);
                } catch (Throwable ignored) { }
                if (history != null) history.close();
                workerThread.quitSafely();
            });
        }
        super.onDestroy();
    }
}
