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

import java.io.PrintWriter;
import java.lang.reflect.Method;

/**
 * 定位自愈守护。跑在 com.cardesk.navcheck 自己的 uid 下，
 * 这样即便高德进程被系统杀掉，守护依然活着能把定位救回来。
 *
 * 它不碰车机底层：不改系统分区、不改 SELinux、不改系统设置文件、不重启车机。
 * 恢复阶梯从软到硬：换一次 provider 会话 -> 下发厂商扩展命令 ->
 * 最后才是重启 GNSS HAL 服务（这一步由用户明确授权，每次停摆只做一次）。
 */
public class Heal extends Service {

    static final String TAG = "NavHeal";
    static final String PERM_FINE = "android.permission.ACCESS_FINE_LOCATION";
    static final String PERM_COARSE = "android.permission.ACCESS_COARSE_LOCATION";
    static final String VENDOR_SERVICE = "hozon_permission";
    static final String VENDOR_SWITCH = "SWITCH_PERMISSION_LOCATION_CHECKED";
    static final String VENDOR_AUTH_TIME = "SENSOR_LOCATION_AUTHORIZED_TIME";
    /** 高德离开前台多久后守护自行退出 */
    static final long IDLE_EXIT_MS = 20 * 60 * 1000L;

    final Handler main = new Handler(Looper.getMainLooper());
    HandlerThread workerThread;
    Handler worker;

    LocationManager lm;
    PrintWriter history;

    volatile long obsStartAt, lastFixAt, lastSatAt, lastHealAt, healStartAt;
    /** 高德最近一次回到前台的时刻；超过这个空闲时间后守护自行退出，避免常驻通知 */
    volatile long lastForegroundAt;
    volatile int visible, used;
    volatile boolean healing;
    /** 本次停摆是否已经自愈过；引擎恢复后清零 */
    volatile boolean recoveryUsed;
    volatile String lastResult = "none";

    final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location location) {
            lastFixAt = SystemClock.elapsedRealtime();
            // 系统 GPS 重新出点，说明这次停摆结束了，允许下一次停摆再触发
            recoveryUsed = false;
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
            if (intent.getIntExtra("foreground", 0) == 1) {
                lastForegroundAt = SystemClock.elapsedRealtime();
            }
            String mode = intent.getStringExtra("mode");
            if ("ladder".equals(mode)) {
                worker.post(() -> runRecovery("manual:ladder"));
            } else if ("cycle".equals(mode)) {
                worker.post(() -> {
                    GnssActions.providerCycle(lm);
                    Log.i(TAG, "manual provider cycle " + snapshot());
                });
            } else if ("hal".equals(mode)) {
                worker.post(() -> {
                    boolean ok = GnssActions.restartHal();
                    Log.i(TAG, "manual HAL restart ok=" + ok + " " + snapshot());
                });
            } else if ("shell".equals(mode) || "adbroot".equals(mode)) {
                worker.post(() -> {
                    String su = Su.run("id -u", 6000);
                    String adb = AdbShell.run("id -u", 5000);
                    String pid = GnssActions.pidFromProc();
                    Shell channel = Shell.pick();
                    Log.i(TAG, "su uid=" + (su == null ? "null" : su.trim())
                            + " adbd uid=" + (adb == null ? "null" : adb.trim())
                            + " hal pid=" + (pid == null ? "null" : pid)
                            + " channel=" + (channel == null ? "none" : channel.name()));
                });
            } else if ("dump".equals(mode)) {
                Log.i(TAG, "dump " + snapshot());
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
        // 高德长时间不在前台且没有正在进行的自愈：守护自行退出，避免常驻通知
        if (!healing && lastForegroundAt != 0 && now - lastForegroundAt > IDLE_EXIT_MS) {
            Log.i(TAG, "idle, guard exits " + snapshot());
            stopSelf();
            return;
        }
        int decision = HealPolicy.decide(now, obsStartAt, lastFixAt, lastSatAt, visible, used,
                masterOn(), vendorOn(), healing, healStartAt, lastHealAt, recoveryUsed);
        if (decision == HealPolicy.TRIGGER) {
            Log.i(TAG, "TRIGGER " + snapshot());
            runRecovery("policy");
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
     * 恢复阶梯：
     *   1) 让 gps provider 完整停一次再起，换一次与 HAL 的会话
     *   2) 下发厂商 GNSS 扩展命令
     *   3) 重启 GNSS HAL 服务（用户授权：每次停摆只做一次）
     * 每一步之后都等系统 GPS 真的出新定位才算成功。
     */
    void runRecovery(String reason) {
        long t0 = SystemClock.elapsedRealtime();
        healing = true;
        healStartAt = t0;
        lastHealAt = t0;
        recoveryUsed = true;
        Log.i(TAG, "RECOVERY begin reason=" + reason + " " + snapshot());

        boolean recovered = false;
        GnssActions.providerCycle(lm);
        recovered = waitFix(t0, 25_000);
        Log.i(TAG, "RECOVERY step1 providerCycle recovered=" + recovered);

        if (!recovered) {
            GnssActions.extraCommands(lm);
            recovered = waitFix(t0 + 25_000, 25_000);
            Log.i(TAG, "RECOVERY step2 extraCommands recovered=" + recovered);
        }
        if (!recovered) {
            boolean restarted = GnssActions.restartHal();
            recovered = waitFix(t0 + 50_000, 90_000);
            Log.i(TAG, "RECOVERY step3 halRestart restarted=" + restarted + " recovered=" + recovered);
        }

        healing = false;
        lastResult = "recovered=" + recovered;
        Log.i(TAG, "RECOVERY end " + lastResult + " " + snapshot());
        write("RECOVERY " + reason + " " + lastResult + " " + snapshot());

        worker.postDelayed(this::monitor, 5000);
    }

    /** 等待系统 GPS 出现比 from 更新的定位。 */
    boolean waitFix(long from, long durationMs) {
        long deadline = SystemClock.elapsedRealtime() + durationMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            GnssActions.sleep(2000);
            if (lastFixAt > from) return true;
        }
        return false;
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
                + " healing=" + healing + " used_recovery=" + recoveryUsed + " last=" + lastResult;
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
