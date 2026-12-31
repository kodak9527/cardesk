package com.cardesk.navcheck;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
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

/**
 * 定位自愈守护。跑在 com.cardesk.navcheck 自己的 uid 下，
 * 这样即便高德进程被系统杀掉，守护依然活着能把定位救回来。
 *
 * 它不碰车机底层：不改系统分区、不改 SELinux、不改系统设置文件、
 * 不重启车机、不重启任何系统服务。恢复动作只有两类：
 *   1) 让 gps provider 完整停一次再起，换一次与 HAL 的会话（实车唯一有效的手段）
 *   2) 厂商 GNSS 扩展命令
 * 两类都要权限，做不到就跳过并如实记录，不做无效等待。
 */
public class Heal extends Service {

    static final String TAG = "NavHeal";
    static final String VENDOR_SWITCH = "SWITCH_PERMISSION_LOCATION_CHECKED";
    /** 高德离开前台多久后守护自行退出 */
    static final long IDLE_EXIT_MS = 20 * 60 * 1000L;
    /** 恢复阶梯里等待新定位的总时限 */
    static final long LADDER_BUDGET_MS = 180_000L;
    /** 单步等待新定位的时限 */
    static final long STEP_WAIT_MS = 45_000L;
    /** 采样超过这个时间就算旧点，不能当作恢复成功 */
    static final long FIX_MAX_AGE_MS = 30_000L;
    /** 判定"刚唤醒"：休眠时长增加超过这个值 */
    static final long WAKE_GAP_MS = 20_000L;

    final Handler main = new Handler(Looper.getMainLooper());
    HandlerThread workerThread;
    Handler worker;

    LocationManager lm;
    PrintWriter history;

    volatile long obsStartAt, lastFixAt, lastSatAt, lastHealAt, healStartAt, anomalySince;
    /** 最近一次系统定位的采样时刻（elapsedRealtime 毫秒），用来判断新旧 */
    volatile long lastFixSampleAt;
    /** 高德最近一次回到前台（或心跳）的时刻；超过这个空闲时间后守护自行退出 */
    volatile long lastForegroundAt;
    volatile boolean healing;
    /** 本次停摆是否已经消耗过恢复机会；引擎恢复后清零 */
    volatile boolean recoveryUsed;
    volatile boolean watching, satFlowed, satStopped;
    /** 服务已销毁：等待中的恢复阶梯要立刻收手 */
    volatile boolean destroyed;
    volatile String lastResult = "none";
    /** 卫星状态的原子快照，避免读到写了一半的中间值 */
    volatile Satellites sats = new Satellites(0, 0, 0);

    /** 一次卫星状态回调的完整快照。 */
    static final class Satellites {
        final int visible, used;
        final long at;
        Satellites(int visible, int used, long at) {
            this.visible = visible;
            this.used = used;
            this.at = at;
        }
    }

    final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location location) {
            // 只认真正新的采样点：旧点被延迟送达不算恢复
            long sampleAt = location.getElapsedRealtimeNanos() / 1000000L;
            if (sampleAt <= 0) sampleAt = SystemClock.elapsedRealtime();
            long now = SystemClock.elapsedRealtime();
            if (now - sampleAt > FIX_MAX_AGE_MS) {
                Log.w(TAG, "stale fix ignored age=" + (now - sampleAt) + "ms");
                return;
            }
            if (sampleAt <= lastFixSampleAt) return;
            lastFixSampleAt = sampleAt;
            lastFixAt = now;
            // 系统 GPS 重新出点，说明这次停摆结束了，允许下一次停摆再触发
            recoveryUsed = false;
        }
        @Override public void onProviderEnabled(String provider) { }
        @Override public void onProviderDisabled(String provider) { }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    };

    final GnssStatus.Callback gnssCallback = new GnssStatus.Callback() {
        @Override public void onSatelliteStatusChanged(GnssStatus status) {
            int visible = status.getSatelliteCount();
            int used = 0;
            for (int i = 0; i < visible; i++) if (status.usedInFix(i)) used++;
            long now = SystemClock.elapsedRealtime();
            // 整帧一起发布，读取方不会看到 visible/used 拼不成一对的值
            sats = new Satellites(visible, used, now);
            lastSatAt = now;
            satFlowed = true;
            satStopped = false;
            // 指纹 A 的起点：可见卫星够多却一颗都没用于解算
            if (visible >= HealPolicy.MIN_VISIBLE_SATS && used == 0) {
                if (anomalySince == 0) anomalySince = now;
            } else {
                anomalySince = 0;
            }
        }
        @Override public void onStarted() {
            satStopped = false;
            Log.i(TAG, "gnss status callback started");
        }
        @Override public void onStopped() {
            // 引擎主动停了回调，这不是"HAL 会话死了"，不能据此自愈
            satStopped = true;
            lastSatAt = 0;
            sats = new Satellites(0, 0, 0);
            anomalySince = 0;
            Log.w(TAG, "gnss status callback stopped");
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
            lastForegroundAt = obsStartAt;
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
            if ("dump".equals(intent.getStringExtra("mode"))) {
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
            lm.requestLocationUpdates(GnssActions.GPS, 1000, 0, listener, Looper.getMainLooper());
        } catch (Throwable t) {
            Log.w(TAG, "request location updates failed", t);
        }
        try {
            lm.registerGnssStatusCallback(gnssCallback, main);
            watching = true;
            Log.i(TAG, "watching gps provider");
        } catch (Throwable t) {
            watching = false;
            Log.w(TAG, "watch failed", t);
        }
    }

    /** 主循环：判定是否需要自愈。 */
    void monitor() {
        long now = SystemClock.elapsedRealtime();
        detectWake(now);
        // 高德长时间不在前台且没有正在进行的自愈：守护自行退出，避免常驻通知
        if (!healing && lastForegroundAt != 0 && now - lastForegroundAt > IDLE_EXIT_MS) {
            Log.i(TAG, "idle, guard exits " + snapshot());
            stopSelf();
            return;
        }
        Satellites s = sats;
        HealPolicy.Snapshot snap = new HealPolicy.Snapshot(
                now, obsStartAt, lastFixAt, lastSatAt, anomalySince, lastHealAt, healStartAt,
                s.visible, s.used, masterOn(), vendorOn(), healing, recoveryUsed,
                watching, satFlowed, satStopped);
        int decision = HealPolicy.decide(snap);
        if (decision == HealPolicy.TRIGGER) {
            Log.i(TAG, "TRIGGER " + snapshot());
            runRecovery("policy");
            return;
        }
        worker.postDelayed(this::monitor, 5000);
    }

    /**
     * 检测"刚唤醒"。elapsedRealtime 含休眠时间、uptimeMillis 不含，
     * 两者之差突然变大就是系统睡过。唤醒后重新给一段宽限期，
     * 但不会掩盖"唤醒后 HAL 会话真的死了"这种情况——
     * 那种情况下状态流会一直静默，宽限期过后照样触发。
     */
    void detectWake(long now) {
        long gap = HealPolicy.sleepGap(now, SystemClock.uptimeMillis());
        if (lastSleepGap != 0 && gap - lastSleepGap > WAKE_GAP_MS) {
            Log.i(TAG, "wake detected slept=" + (gap - lastSleepGap) + "ms, reset window");
            obsStartAt = now;
            lastSatAt = 0;
            satFlowed = false;
            satStopped = false;
            anomalySince = 0;
        }
        lastSleepGap = gap;
    }
    volatile long lastSleepGap;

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

    boolean hasPermission(String permission) {
        try {
            return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 恢复阶梯。每一步都先问一句"这台车允许我做吗"：
     * 不允许就直接跳过，不做无效等待，也不消耗恢复机会。
     */
    void runRecovery(String reason) {
        long t0 = SystemClock.elapsedRealtime();
        healing = true;
        healStartAt = t0;
        lastHealAt = t0;
        Log.i(TAG, "RECOVERY begin reason=" + reason + " " + snapshot());

        boolean executed = false;
        boolean recovered = false;
        try {
            long deadline = t0 + LADDER_BUDGET_MS;

            // 1) 重建 GPS provider 会话：2026-12-31 实测唯一有效的手段
            if (canToggleProvider()) {
                executed = true;
                GnssActions.providerCycle(lm);
                recovered = waitFix(t0, deadline);
                Log.i(TAG, "RECOVERY step1 providerCycle recovered=" + recovered);
            } else {
                Log.w(TAG, "RECOVERY step1 skipped: provider toggle needs WRITE_SECURE_SETTINGS");
            }

            // 2) 再来一次，防止一次没生效
            if (!recovered && canToggleProvider()) {
                long from = SystemClock.elapsedRealtime();
                GnssActions.providerCycle(lm);
                recovered = waitFix(from, deadline);
                Log.i(TAG, "RECOVERY step2 providerCycleAgain recovered=" + recovered);
            }

            // 3) 厂商扩展命令
            if (!recovered) {
                boolean permitted = hasPermission("android.permission.ACCESS_LOCATION_EXTRA_COMMANDS");
                long from = SystemClock.elapsedRealtime();
                boolean accepted = GnssActions.extraCommands(lm, permitted);
                executed |= accepted;
                recovered = accepted && waitFix(from, deadline);
                Log.i(TAG, "RECOVERY step3 extraCommands accepted=" + accepted + " recovered=" + recovered);
            }
        } catch (Throwable t) {
            Log.e(TAG, "RECOVERY failed " + GnssActions.describe(t), t);
        } finally {
            healing = false;
            // 只有真的动过手才消耗这次机会：什么都没做成的失败允许冷却后再来
            recoveryUsed = executed;
            lastResult = "recovered=" + recovered + " executed=" + executed;
            Log.i(TAG, "RECOVERY end " + lastResult + " " + snapshot());
            write("RECOVERY " + reason + " " + lastResult + " " + snapshot());
            worker.postDelayed(this::monitor, 5000);
        }
    }

    /** 这台车上的应用能不能改 provider 开关。改不了就别试。 */
    boolean canToggleProvider() {
        if (!hasPermission("android.permission.WRITE_SECURE_SETTINGS")) return false;
        return GnssActions.currentUser() != null
                && (GnssActions.findMethod("setProviderEnabledForUser", String.class, boolean.class,
                        android.os.UserHandle.class) != null
                    || GnssActions.findMethod("setProviderEnabled", String.class, boolean.class) != null);
    }

    /** 等待系统 GPS 出现比 from 更新、且采样时刻也新鲜的定位。 */
    boolean waitFix(long from, long deadline) {
        while (SystemClock.elapsedRealtime() < deadline) {
            if (destroyed) return false;
            GnssActions.sleep(2000);
            if (lastFixAt > from && lastFixSampleAt > from) return true;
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
        Satellites s = sats;
        return "master=" + masterOn() + " vendor=" + vendorOn()
                + " fixAge=" + (lastFixAt == 0 ? "none" : String.valueOf(now - lastFixAt))
                + " satAge=" + (lastSatAt == 0 ? "none" : String.valueOf(now - lastSatAt))
                + " sats=" + s.visible + " used=" + s.used
                + " watching=" + watching + " flowed=" + satFlowed + " stopped=" + satStopped
                + " healing=" + healing + " used_recovery=" + recoveryUsed + " last=" + lastResult;
    }

    @Override public void onDestroy() {
        destroyed = true;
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
