package com.cardesk.hmi;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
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
import android.os.Parcel;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 定位链路守护。
 *
 * 数据面：系统 GPS 为主源，只有系统定位过期或缺失时才向应用补充原厂 INavInfoService 读数。
 *
 * 守护面：高德向系统注册 GPS 监听后可能立刻注销且不再注册（用户手动拨一次定位开关才会恢复）。
 *         本类自带一个独立于高德的系统定位订阅，只用来判断"系统是否还在正常出定位"。
 *         一旦判定系统有定位而高德没有监听，自动用高德上一次注册的参数和它自己的监听对象
 *         替它重新注册。全程无界面、无需用户操作，只调用标准定位 API，不改系统设置。
 */
public final class Hmi implements ServiceConnection {
    private static final String TAG = "CardeskHmi";
    private static long lastGuardStart;
    private static final String ROOT = "com.hozonauto.maplibs.INavi";
    private static final String INFO = "com.hozonauto.maplibs.navinfo.INavInfoService";
    private static final ConcurrentHashMap<LocationListener, Handler> sinks = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<LocationListener, Wrapper> wrappers = new ConcurrentHashMap<>();
    private static volatile Hmi instance;
    private static final ThreadLocal<Location> injecting = new ThreadLocal<>();
    // 原厂补点的 provider 名也是 "gps"，SDK 若异步分发就绕开了 injecting。
    // 用一个独立标记让补点在任何路径下都不会被当成系统 GPS 点。
    private static final String COMPENSATED = "cardesk.hmi.compensated";

    private static boolean compensated(Location fix) {
        Bundle extras = fix == null ? null : fix.getExtras();
        return extras != null && extras.getBoolean(COMPENSATED);
    }

    // 守护参数
    private static final long QUIET_MS = 20000;         // 高德注销后多久没重新注册算异常
    private static final long BACKOFF_MS = 45000;       // 两次自动恢复的最小间隔
    private static final long WINDOW_MS = 600000;       // 自动恢复次数统计窗口
    private static final int MAX_REVIVE = 3;            // 窗口内最多自动恢复次数
    private static final long VERIFY_MS = 20000;        // 恢复后多久验证高德是否真的收到回调
    private static final int HMI_STREAK = 10;           // 原厂接口连续读到坐标多少次算"链路活着"

    private final Context ctx;
    private final Handler worker;
    private final String process;
    private final boolean serviceProcess;

    private volatile IBinder info;
    private volatile boolean bound;
    private LocationManager lm;
    private Monitor monitor;
    private final FixPolicy course = new FixPolicy();
    private long lastMonitorFixAt, lastSatelliteAt;
    private int satellites, used;
    private volatile long lastSdkFixAt;
    private volatile long lastSystemFixAt;
    private Location monitorFix;
    private boolean statusAttached;
    private volatile boolean resumedCheck;
    private long lastMonitorTry;
    private volatile boolean foreground;
    private int resumed;
    private boolean lifecycleReady;

    private Registration lastReg;
    private long lastRemoveAt, lastReviveAt, reviveCheckAt, windowStart, lastSilentSnapshot, lastStillPush;
    private int reviveCount;
    private boolean gaveUp;
    private int hmiStreak;

    private long bindingAt, previousAt, anchorAt, lastDiag;
    private volatile long lastDelivered, lastDeliveryLog;
    private Location previous, anchor, pure;
    private long pureAt;
    private int moving;

    private static final class Registration {
        final String provider;
        final long minTime;
        final float minDistance;
        final LocationListener listener;
        final Looper looper;

        Registration(String provider, long minTime, float minDistance, LocationListener listener, Looper looper) {
            this.provider = provider;
            this.minTime = minTime;
            this.minDistance = minDistance;
            this.listener = listener;
            this.looper = looper;
        }
    }

    private static long gpsTime(Location fix, long now) {
        if (fix == null) return 0;
        boolean real = FixPolicy.systemFix(fix.getProvider(), fix.isFromMockProvider(), compensated(fix));
        if (!real) return 0;
        long time = fix.getElapsedRealtimeNanos() / 1000000;
        return time > 0 && time <= now ? time : 0;
    }

    /** Called at the AutoLite GPS listener entry, before the SDK dispatches the point. */
    public static void observeGps(LocationListener listener, Location fix) {
        Hmi h = instance;
        if (h == null || !sinks.containsKey(listener) || injecting.get() == fix) return;
        if (compensated(fix)) return;   // 这是我们补进去的原厂点，不是系统 GPS
        long now = SystemClock.elapsedRealtime();
        long at = gpsTime(fix, now);
        if (FixPolicy.fresh(now, at)) h.lastSdkFixAt = Math.max(at, h.lastSdkFixAt);
    }

    private final GnssStatus.Callback satelliteStatus = new GnssStatus.Callback() {
        @Override public void onSatelliteStatusChanged(GnssStatus status) {
            lastSatelliteAt = SystemClock.elapsedRealtime();
            satellites = status.getSatelliteCount();
            used = 0;
            for (int i = 0; i < satellites; i++) if (status.usedInFix(i)) used++;
        }
        @Override public void onStopped() { lastSatelliteAt = 0; }
    };

    /** Use the fix timestamp, never the arrival time of a delayed callback. */
    private final class Monitor implements LocationListener {
        @Override public void onLocationChanged(Location location) {
            long now = SystemClock.elapsedRealtime();
            long at = gpsTime(location, now);
            if (this != monitor || !FixPolicy.fresh(now, at) || at <= lastMonitorFixAt) return;
            lastMonitorFixAt = at;
            monitorFix = new Location(location);
            lastSystemFixAt = Math.max(at, lastSystemFixAt);
        }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
        @Override public void onProviderEnabled(String provider) { }
        @Override public void onProviderDisabled(String provider) {
            if (this != monitor) return;
            monitorFix = null;
            lastMonitorFixAt = lastSystemFixAt = lastSdkFixAt = lastSatelliteAt = 0;
            course.reset();
            Log.w(TAG, "monitor: gps provider disabled");
        }
    }

    /** 自动恢复时替高德注册的转发器：系统回调照原样转给高德自己的监听对象。 */
    private static final class Wrapper implements LocationListener {
        final LocationListener inner;
        volatile long lastAt;

        Wrapper(LocationListener inner) { this.inner = inner; }

        @Override public void onLocationChanged(Location location) {
            lastAt = SystemClock.elapsedRealtime();
            try {
                inner.onLocationChanged(location);
            } catch (RuntimeException e) {
                Log.w(TAG, "wrapper forward failed", e);
            }
        }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {
            try { inner.onStatusChanged(provider, status, extras); } catch (RuntimeException ignored) { }
        }
        @Override public void onProviderEnabled(String provider) {
            try { inner.onProviderEnabled(provider); } catch (RuntimeException ignored) { }
        }
        @Override public void onProviderDisabled(String provider) {
            try { inner.onProviderDisabled(provider); } catch (RuntimeException ignored) { }
        }
    }

    private final Application.ActivityLifecycleCallbacks callbacks =
            new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityCreated(Activity a, Bundle b) { }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityResumed(Activity a) {
            if (!foreground) resumedCheck = true;
            resumed++;
            foreground = true;
            startGuard(a.getApplicationContext());
        }
        @Override public void onActivityPaused(Activity a) {
            resumed = Math.max(0, resumed - 1);
            if (resumed == 0) foreground = false;
        }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) { }
    };

    private Hmi(Context c) {
        ctx = c;
        process = processName();
        serviceProcess = process != null && process.contains(":locationservice");
        HandlerThread thread = new HandlerThread(TAG);
        thread.start();
        worker = new Handler(thread.getLooper());
        worker.post(this::setup);
        worker.post(this::tick);
        Log.i(TAG, "worker started process=" + process);
    }

    /**
     * 启动独立进程里的定位自愈守护（com.cardesk.navcheck）。
     * 守护跑在自己的 uid 下，高德进程被系统杀掉时它依然活着。
     * 守护自己判断是否需要自愈，高德这边只负责在回到前台时把它叫醒。
     */
    private static void startGuard(Context app) {
        if (app == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastGuardStart < 60000L) return;
        lastGuardStart = now;
        sendGuardIntent(app, "resume");
    }

    /**
     * 前台心跳。一次长时间导航里 Activity 不会重新 resumed，
     * 守护会以为高德早就退到后台、20 分钟后自行退出。
     * 所以前台期间定时叫醒一次守护，让它知道车还在用导航。
     */
    private void heartbeatGuard() {
        if (ctx == null || !foreground) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastGuardStart < 300000L) return;
        lastGuardStart = now;
        sendGuardIntent(ctx, "heartbeat");
    }

    private static void sendGuardIntent(Context app, String why) {
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName("com.cardesk.navcheck", "com.cardesk.navcheck.Heal"));
            intent.putExtra("foreground", 1);
            app.startForegroundService(intent);
            Log.i(TAG, "location guard requested why=" + why);
        } catch (Throwable t) {
            Log.w(TAG, "location guard unavailable", t);
        }
    }

    private static String processName() {
        try {
            return (String) Application.class.getMethod("getProcessName").invoke(null);
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static synchronized void init(Context c) {
        try {
            if (instance == null) {
                Context app = c.getApplicationContext();
                instance = new Hmi(app != null ? app : c);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "init", e);
        }
    }

    public static void add(String provider, long minTime, float minDistance,
                           LocationListener listener, Looper looper) {
        if (!"gps".equals(provider) || listener == null) return;
        if (looper == null) looper = Looper.myLooper();
        if (looper == null) return;
        sinks.put(listener, new Handler(looper));
        Hmi h = instance;
        if (h != null) {
            Wrapper old = wrappers.remove(listener);
            if (old != null) h.dropWrapper(old);
            h.remember(new Registration(provider, minTime, minDistance, listener, looper));
        }
        Log.i(TAG, "GPS listener attached sinks=" + sinks.size()
                + " minTime=" + minTime + " minDist=" + minDistance);
    }

    public static void remove(LocationListener listener) {
        if (listener == null) return;
        boolean had = sinks.remove(listener) != null;
        Wrapper w = wrappers.remove(listener);
        Hmi h = instance;
        if (h != null) {
            if (w != null) h.dropWrapper(w);
            if (had) h.noteRemove();
        }
        if (had) Log.i(TAG, "GPS listener detached sinks=" + sinks.size());
    }

    private void remember(final Registration r) {
        worker.post(() -> {
            lastReg = r;
            lastRemoveAt = 0;
            gaveUp = false;
            Log.i(TAG, "registration remembered provider=" + r.provider
                    + " minTime=" + r.minTime + " minDist=" + r.minDistance);
        });
    }

    private void noteRemove() {
        worker.post(() -> lastRemoveAt = SystemClock.elapsedRealtime());
    }

    private void dropWrapper(final Wrapper w) {
        worker.post(() -> {
            if (lm == null) return;
            try {
                lm.removeUpdates(w);
            } catch (Throwable ignored) { }
        });
    }

    private void setup() {
        try {
            lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        } catch (Exception e) {
            lm = null;
        }
        try {
            Application app = null;
            if (ctx instanceof Application) {
                app = (Application) ctx;
            } else {
                Context ac = ctx.getApplicationContext();
                if (ac instanceof Application) app = (Application) ac;
            }
            if (app == null) {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object o = at.getMethod("currentApplication").invoke(null);
                if (o instanceof Application) app = (Application) o;
            }
            if (app != null) {
                app.registerActivityLifecycleCallbacks(callbacks);
                lifecycleReady = true;
                Log.i(TAG, "lifecycle attached");
            } else {
                Log.w(TAG, "lifecycle unavailable: no Application");
            }
        } catch (Throwable t) {
            Log.w(TAG, "lifecycle unavailable", t);
        }
        attachMonitor();
    }

    private void attachMonitor() {
        if (lm == null) return;
        lastMonitorTry = SystemClock.elapsedRealtime();
        try {
            if (!lm.isProviderEnabled("gps")) {
                Log.i(TAG, "monitor waiting: gps provider off");
                return;
            }
            if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "monitor blocked: ACCESS_FINE_LOCATION not granted");
                return;
            }
            // Replace only our own subscription. Leave the original SDK listener
            // and every other location client alone, including on failed retries.
            Monitor old = monitor;
            Monitor next = new Monitor();
            lm.requestLocationUpdates("gps", 1000, 0, next, worker.getLooper());
            monitor = next;
            if (old != null) lm.removeUpdates(old);
            Log.i(TAG, old == null ? "monitor attached" : "monitor resubscribed");
            if (!serviceProcess && !statusAttached) {
                statusAttached = lm.registerGnssStatusCallback(satelliteStatus, worker);
            }
        } catch (Throwable t) {
            Log.w(TAG, "monitor attach failed", t);
        }
    }

    /** 故障现场快照：下一次再断，日志里直接能看到断在哪一环。 */
    private void snapshot(String why) {
        long now = SystemClock.elapsedRealtime();
        StringBuilder sb = new StringBuilder("SNAPSHOT ").append(why);
        sb.append(" process=").append(process);
        sb.append(" foreground=").append(foreground).append(" resumed=").append(resumed);
        try {
            sb.append(" locationMode=").append(Settings.Secure.getInt(
                    ctx.getContentResolver(), Settings.Secure.LOCATION_MODE, -1));
        } catch (Throwable t) {
            sb.append(" locationMode=?");
        }
        try {
            sb.append(" gpsEnabled=").append(lm != null && lm.isProviderEnabled("gps"));
        } catch (Throwable t) {
            sb.append(" gpsEnabled=?");
        }
        sb.append(" fine=").append(granted(Manifest.permission.ACCESS_FINE_LOCATION));
        sb.append(" coarse=").append(granted(Manifest.permission.ACCESS_COARSE_LOCATION));
        sb.append(" background=").append(granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION));
        sb.append(" sinks=").append(sinks.size()).append(" wrappers=").append(wrappers.size());
        sb.append(" bound=").append(bound).append(" info=").append(info != null);
        sb.append(" monitorFixAge=").append(lastMonitorFixAt == 0 ? "none" : String.valueOf(now - lastMonitorFixAt));
        sb.append(" lastReg=").append(lastReg == null ? "none"
                : (lastReg.provider + "/" + lastReg.minTime + "/" + lastReg.minDistance));
        sb.append(" lastRemoveAge=").append(lastRemoveAt == 0 ? "none" : String.valueOf(now - lastRemoveAt));
        sb.append(" hmiStreak=").append(hmiStreak);
        sb.append(" reviveCount=").append(reviveCount).append(" gaveUp=").append(gaveUp);
        sb.append(" moving=").append(moving);
        sb.append(" anchor=").append(anchor != null).append(" pure=").append(pure != null);
        Log.i(TAG, sb.toString());
    }

    private boolean granted(String permission) {
        try {
            return ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 断链判定：系统或原厂有数据、高德却不再监听，就替它重新注册。
     * 判据保守，全部不成立时不做任何动作，避免误触。
     */
    private void watch(long now) {
        if (reviveCheckAt != 0 && now >= reviveCheckAt) {
            reviveCheckAt = 0;
            Wrapper w = lastReg == null ? null : wrappers.get(lastReg.listener);
            boolean systemAlive = freshGps(now);
            boolean delivered = w != null && w.lastAt != 0;
            Log.i(TAG, "revive verify systemAlive=" + systemAlive + " wrapperDelivered=" + delivered
                    + " sinks=" + sinks.size() + " wrappers=" + wrappers.size());
            // 系统本身停摆时收不到回调是正常的，此时补偿通道仍然可用，不算失败。
            if (systemAlive && !delivered) snapshot("revive-ineffective");
        }
        if (monitor != null && now - lastMonitorTry > 60000 && !freshGps(now)
                && now - lastSilentSnapshot > 300000) {
            lastSilentSnapshot = now;
            snapshot("system-gps-silent");
        }
        if (lastReg == null) return;        // 高德从未注册过：不是断链
        if (!sinks.isEmpty()) return;       // 高德正在监听：正常
        if (lastRemoveAt == 0) return;
        if (now - lastRemoveAt < QUIET_MS) return;   // 刚注销：给它自己重连的时间
        if (now - lastReviveAt < BACKOFF_MS) return;
        if (now - windowStart > WINDOW_MS) {
            windowStart = now;
            reviveCount = 0;
            gaveUp = false;
        }
        if (reviveCount >= MAX_REVIVE) {
            if (!gaveUp) {
                gaveUp = true;
                snapshot("revive-gave-up");
            }
            return;
        }
        boolean systemFresh = freshGps(now);
        // 系统停摆时重新注册同样收不到系统回调，但仍然必须注册：补偿推送需要高德的监听对象作为通道。
        boolean hmiAlive = hmiStreak >= HMI_STREAK;
        if (!systemFresh && !hmiAlive) return;      // 系统和原厂都没数据：不是高德断链
        // 只有确认拿得到前台状态时才用它拦；拿不到就不拦，宁可多恢复一次也不能让地图不动。
        if (lifecycleReady && !foreground && !serviceProcess) return;
        reviveCount++;
        revive(systemFresh ? "system-fresh" : "hmi-alive");
    }

    private void revive(String why) {
        long now = SystemClock.elapsedRealtime();
        lastReviveAt = now;
        snapshot("revive:" + why);
        if (lm == null || lastReg == null) return;
        Registration r = lastReg;
        try {
            try {
                lm.removeUpdates(r.listener);
            } catch (Throwable ignored) { }
            Wrapper old = wrappers.remove(r.listener);
            if (old != null) {
                try {
                    lm.removeUpdates(old);
                } catch (Throwable ignored) { }
            }
            Wrapper w = new Wrapper(r.listener);
            lm.requestLocationUpdates(r.provider, r.minTime, r.minDistance, w, r.looper);
            wrappers.put(r.listener, w);
            sinks.put(r.listener, new Handler(r.looper));
            // The OEM track continues while the SDK listener is absent. Do not
            // discard its last reliable direction just because the sink changed.
            reviveCheckAt = now + VERIFY_MS;
            Log.i(TAG, "REVIVED provider=" + r.provider + " minTime=" + r.minTime
                    + " minDist=" + r.minDistance + " sinks=" + sinks.size());
        } catch (Throwable t) {
            Log.w(TAG, "revive failed", t);
        }
    }

    @Override public void onServiceConnected(ComponentName name, IBinder b) {
        Log.i(TAG, "service connected");
        worker.post(() -> {
            try {
                if (!bound) {
                    Log.w(TAG, "late connect ignored");
                    return;
                }
                read(b, true);
            } catch (Exception e) {
                Log.w(TAG, "root read failed", e);
                disconnect();
            }
        });
    }

    @Override public void onServiceDisconnected(ComponentName name) { worker.post(this::disconnect); }
    @Override public void onBindingDied(ComponentName name) { worker.post(this::disconnect); }

    private void disconnect() {
        if (bound) {
            try {
                ctx.unbindService(this);
            } catch (Exception ignored) { }
        }
        bound = false;
        info = null;
        previous = anchor = pure = null;
        course.reset();
        moving = 0;
        hmiStreak = 0;
        Log.i(TAG, "disconnected");
    }

    private Location read(IBinder b, boolean root) throws Exception {
        Parcel p = Parcel.obtain(), r = Parcel.obtain();
        try {
            String desc = root ? ROOT : INFO;
            String actual = b.getInterfaceDescriptor();
            if (!desc.equals(actual)) {
                Log.w(TAG, "descriptor mismatch want=" + desc + " got=" + actual);
                return null;
            }
            p.writeInterfaceToken(desc);
            if (root) p.writeString("info");
            if (!b.transact(root ? 1 : 4, p, r, 0)) {
                Log.w(TAG, "transact refused");
                return null;
            }
            r.readException();
            if (root) {
                info = r.readStrongBinder();
                Log.i(TAG, "info connected=" + (info != null));
            } else if (r.readInt() != 0) {
                double x = r.readDouble(), y = r.readDouble();
                if (x > 72 && x < 138 && y > 1 && y < 56) {
                    double[] w = Coords.inverse(y, x);
                    Location l = new Location("gps");
                    l.setLatitude(w[0]);
                    l.setLongitude(w[1]);
                    return l;
                }
                Log.w(TAG, "implausible OEM coordinate");
            }
            return null;
        } catch (Exception e) {
            Log.w(TAG, "read failed", e);
            throw e;
        } finally {
            p.recycle();
            r.recycle();
        }
    }

    private boolean freshGps(long now) {
        return FixPolicy.fresh(now, lastSystemFixAt) || FixPolicy.fresh(now, lastSdkFixAt);
    }

    private void tick() {
        try {
            long now = SystemClock.elapsedRealtime();
            if (monitor == null && now - lastMonitorTry > 10000) attachMonitor();
            heartbeatGuard();

            // 1. 始终保持与原厂导航服务的连接，与 GPS 开关、监听器数量无关。
            if (info == null && now - bindingAt > 5000) {
                if (bound) disconnect();
                bindingAt = now;
                try {
                    bound = ctx.bindService(new Intent("com.hozoauto.map.remote").setClassName(
                            "com.hozonauto.launcher", "com.neta.auto.service.remote.NaviService"),
                            this, Context.BIND_AUTO_CREATE);
                } catch (Exception e) {
                    Log.w(TAG, "bind failed", e);
                    bound = false;
                }
                Log.i(TAG, "bind attempt result=" + bound);
            }

            // 2. Only deliver while the user permits precise location.
            boolean providerOn = false;
            try {
                providerOn = lm != null && lm.isProviderEnabled("gps");
            } catch (Exception ignored) { }
            if (!providerOn || !granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
                previous = anchor = pure = monitorFix = null;
                lastMonitorFixAt = lastSystemFixAt = lastSdkFixAt = 0;
                hmiStreak = moving = 0;
                course.reset();
                return;
            }
            Location g = null;
            try {
                g = lm.getLastKnownLocation("gps");
            } catch (Exception ignored) { }
            Location h = null;
            if (info != null) {
                try {
                    h = read(info, false);
                } catch (Exception e) {
                    disconnect();
                }
            }
            hmiStreak = h != null ? hmiStreak + 1 : 0;

            long t = SystemClock.elapsedRealtime();
            // Whichever source sees a fresh fix first wins, even when the monitor
            // callback is late. Do not use the age of a callback for a cached fix.
            long knownAt = gpsTime(g, t);
            long knownAge = knownAt == 0 ? -1 : t - knownAt;
            if (lastMonitorFixAt > knownAt) g = monitorFix;
            long gpsAt = Math.max(lastMonitorFixAt, knownAt);
            lastSystemFixAt = Math.max(lastSystemFixAt, gpsAt);
            boolean gpsPresent = FixPolicy.fresh(t, gpsAt);
            boolean systemAlive = freshGps(t);
            if (systemAlive) pure = null;
            float gap = gpsPresent && h != null ? h.distanceTo(g) : Float.MAX_VALUE;
            boolean resumedNow = resumedCheck || (previousAt > 0 && t - previousAt > 15000);
            resumedCheck = false;
            if (monitor != null && foreground && !serviceProcess
                    && FixPolicy.retry(t, lastMonitorTry, lastMonitorFixAt, resumedNow)) {
                attachMonitor();
            }
            watch(t);

            if (t - lastDiag > 10000) {
                lastDiag = t;
                Log.i(TAG, "diag sinks=" + sinks.size() + " bound=" + bound + " info=" + (info != null)
                        + " gpsOn=" + providerOn + " systemAlive=" + systemAlive
                        + " knownAge=" + (knownAge < 0 ? "none" : String.valueOf(knownAge))
                        + " gpsFix=" + gpsPresent + " hmi=" + (h != null)
                        + " gap=" + (gap == Float.MAX_VALUE ? "none" : String.valueOf((int) gap))
                        + " moving=" + moving + " anchor=" + (anchor != null) + " pure=" + (pure != null)
                        + " monitorFixAge=" + (lastMonitorFixAt == 0 ? "none" : String.valueOf(t - lastMonitorFixAt))
                        + " sdkGpsAge=" + (lastSdkFixAt == 0 ? "none" : String.valueOf(t - lastSdkFixAt))
                        + " svUsedTotal=" + (FixPolicy.fresh(t, lastSatelliteAt) ? used + "/" + satellites : "unknown")
                        + " source=" + (FixPolicy.fresh(t, lastSdkFixAt) ? "GPS"
                            : systemAlive ? "GPS_PENDING"
                            : lastDelivered != 0 && t - lastDelivered < 6500 ? "HMI" : "WAIT")
                        + " revive=" + reviveCount);
            }

            if (h == null) return;
            if (t - now > 700 || previous == null || t - previousAt > 2500) {
                previous = t - now > 700 ? null : h;
                previousAt = t;
                moving = 0;
                course.reset();
                anchor = null;
                pure = null;
                return;
            }
            Location old = previous;
            float step = old.distanceTo(h);
            long dt = t - previousAt;
            previous = h;
            previousAt = t;
            if (dt < 700 || step > 55 * dt / 1000f) {
                course.reset();
                moving = 0;
                anchor = null;
                pure = null;
                return;
            }
            course.step(t, dt, step, old.bearingTo(h));
            moving = step >= FixPolicy.MIN_STEP ? moving + 1 : 0;

            // 3. 可信基准有两种来源：
            //    GPS 校验锚点：系统定位新鲜且与原厂坐标差距 < 25m，证明坐标系换算一致。
            //    原厂自洽锚点：系统定位完全没有数据（重启后缓存清空、地库无解），
            //                  无法与系统坐标比对，改用原厂坐标自身的运动一致性判断。
            if (gpsPresent && t - gpsAt < 2000 && gap < 25 && g.hasAccuracy() && g.getAccuracy() < 35) {
                anchor = h;
                anchorAt = t;
                if (g.hasSpeed() && g.hasBearing()) course.gps(g.getBearing(), g.getSpeed());
            }
            if (systemAlive || sinks.isEmpty()) return;
            if (anchor == null && pure == null) {
                pure = h;
                pureAt = t;
            }

            Location base;
            long baseAt;
            if (anchor != null) {
                base = anchor;
                baseAt = anchorAt;
            } else if (pure != null) {
                base = pure;
                baseAt = pureAt;
            } else {
                return;
            }
            if (t - baseAt > 300000) {
                anchor = null;
                pure = null;
                return;
            }
            if (moving == 0) {
                if (t - lastStillPush < 5000) return;
                lastStillPush = t;
            } else if (!course.readyToMove(moving)) {
                return;
            }
            if (base.distanceTo(h) > 30 * (t - baseAt) / 1000f + 50) return;

            h.setTime(System.currentTimeMillis());
            h.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            h.setAccuracy(30f);
            h.setSpeed(course.speed());
            if (Float.isFinite(course.bearing())) h.setBearing(course.bearing());
            final long stamp = t;
            final Location payload = new Location(h);
            sinks.forEach((listener, handler) -> handler.post(() -> {
                long dispatchAt = SystemClock.elapsedRealtime();
                if (sinks.get(listener) != handler || dispatchAt - stamp > 1200 || freshGps(dispatchAt)) return;
                try {
                    Location copy = new Location(payload);
                    Bundle mark = new Bundle();
                    mark.putBoolean(COMPENSATED, true);
                    copy.setExtras(mark);
                    injecting.set(copy);
                    listener.onLocationChanged(copy);
                    lastDelivered = stamp;
                    if (stamp - lastDeliveryLog > 5000) {
                        lastDeliveryLog = stamp;
                        Log.i(TAG, "HMI listener delivered bearing=" + payload.hasBearing()
                                + " moving=" + (payload.getSpeed() > 0));
                    }
                } catch (RuntimeException e) {
                    Log.w(TAG, "listener rejected", e);
                } finally {
                    injecting.remove();
                }
            }));
        } catch (Exception e) {
            Log.w(TAG, "source unavailable", e);
            disconnect();
        } finally {
            worker.postDelayed(this::tick, 1000);
        }
    }
}
