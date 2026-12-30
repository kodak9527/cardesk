package com.autonavi.amapauto;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * 新版高德（com.autonavi.amapautolite）的「全屏 / 还原」补丁。
 *
 * ## 为什么需要它
 *
 * 实车实测（2026-12-30，dumpsys window）：
 *   - 高德主窗口 mSystemUiVisibility=0x251d
 *     = IMMERSIVE_STICKY | HIDE_NAVIGATION | FULLSCREEN | LAYOUT_HIDE_NAVIGATION
 *       | LAYOUT_FULLSCREEN | LAYOUT_STABLE
 *   - 哪吒顶部系统状态栏 HzStatusBar（1920x60，package=com.hozonauto.systemui）
 *     因此被 systemui 隐藏，底部 Launcher NavBar（1920x90）同样被隐藏。
 *
 * 也就是说：**只要高德请求了 FULLSCREEN，顶部那条系统通知栏就永远不出现**。
 * 用户要的是：放大（��图）时可以隐藏，缩小（还原）时必须把通知栏显示出来。
 *
 * ## 现在的行为
 *
 * - 放大：splitState=2 + FLAG_FULLSCREEN + 沉浸式 flags → 状态栏与底部栏都隐藏，全图铺满；
 * - 还原：splitState=0 + 清 FLAG_FULLSCREEN + **不带 FULLSCREEN / IMMERSIVE_STICKY**
 *   的 flags → 顶部系统状态栏重新出现（底部导航条继续隐藏，地图铺到底）。
 *
 * ## 为什么要持续纠正
 *
 * 高德自己在 onResume / onWindowFocusChanged 里会重新请求沉浸式（江淮适配层
 * JiangHuaiS811Impl 还会对 systemUiVisibility 做 |= 0x2），一次性的设置会被覆盖回去。
 * 所以这里用一个 400ms 的巡检：放大态确保沉浸位齐全，还原态确保 FULLSCREEN /
 * IMMERSIVE_STICKY 不在位，并且 insets controller 没有把状态栏藏起来。
 *
 * ## 为什么不碰串口定位
 *
 * 老版本这个类里会调 CardeskSerialLocation.start()（直读 /dev/pts/0 的 NMEA）。
 * 那套方案已经被放弃：现在高德的定位由 com/cardesk/hmi/Hmi 从原厂
 * INavInfoService.getLastLocation() 取数（见 tools/amap-hmi/Hmi.java），
 * 两套定位同时存在会打架，所以这里**不再**引用 CardeskSerialLocation。
 */
public final class CardeskFullscreenHelper {
    private static final String TAG = "CardeskAmapHelper";
    private static final int BTN_ID = 0x7f0f0ff1;
    private static final int SIZE_DP = 48;

    /** 放大（全图）：状态栏 + 底部导航条一起隐藏。 */
    private static final int IMMERSIVE_FLAGS =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

    /**
     * 还原（缩小）：**故意不带** FULLSCREEN(0x100) 与 IMMERSIVE_STICKY(0x2000)。
     * 这两位就是让 systemui 隐藏顶部系统状态栏的原因，去掉它通知栏就回来了。
     * HIDE_NAVIGATION 保留 —— 底部那条是原厂系统导航条，地图要铺到底。
     */
    private static final int RESTORE_FLAGS =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_VISIBLE;

    /** 这两位在位 = 顶部系统状态栏被隐藏。 */
    private static final int MASK_HIDES_STATUS_BAR =
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

    public static void install(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.findViewById(BTN_ID) != null) return;
        ExpandButton button = new ExpandButton(activity);
        button.setId(BTN_ID);
        button.setContentDescription("全屏/还原");
        int size = dp(activity, SIZE_DP);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        lp.topMargin = dp(activity, 146);
        // 48 + 16：贴在高德自带的全屏按钮**左边**并排，两个按钮互不遮挡。
        lp.rightMargin = dp(activity, 72);
        button.setLayoutParams(lp);
        final FullscreenState state = new FullscreenState(activity, button);
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                state.toggle();
            }
        });
        content.addView(button);
        Log.i(TAG, "expand button installed in " + activity.getClass().getName()
                + " splitState=" + currentSplitState(activity));
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static final class FullscreenState {
        final Activity activity;
        final View button;
        final Handler handler = new Handler(Looper.getMainLooper());
        boolean fullscreen;
        int lastSystemNight = -1;

        /**
         * 巡检：放大态补齐沉浸位，还原态清掉「会藏状态栏」的两位。
         * 高德随时可能在 onResume 里把沉浸式加回来，所以这里必须持续盯着。
         */
        final Runnable enforce = new Runnable() {
            @Override public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                View decor = activity.getWindow().getDecorView();
                int cur = decor.getSystemUiVisibility();
                if (fullscreen) {
                    if ((cur & IMMERSIVE_FLAGS) != IMMERSIVE_FLAGS) {
                        applyFullscreen(activity, true);
                        Log.i(TAG, "enforce immersive sysui=0x" + Integer.toHexString(cur));
                    }
                } else if ((cur & MASK_HIDES_STATUS_BAR) != 0) {
                    decor.setSystemUiVisibility((cur & ~MASK_HIDES_STATUS_BAR) | RESTORE_FLAGS);
                    showStatusBar(activity);
                    decor.requestLayout();
                    Log.i(TAG, "enforce restore sysui=0x" + Integer.toHexString(cur)
                            + " -> 0x" + Integer.toHexString(decor.getSystemUiVisibility()));
                }
                handler.postDelayed(this, 400);
            }
        };

        final Runnable dayNightSync = new Runnable() {
            @Override public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                int night = systemNight(activity) ? 1 : 0;
                if (night != lastSystemNight) {
                    lastSystemNight = night;
                    applySystemDayNight(activity, night == 1);
                }
                handler.postDelayed(this, 800);
            }
        };

        FullscreenState(Activity activity, View button) {
            this.activity = activity;
            this.button = button;
            button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {
                    handler.removeCallbacks(dayNightSync);
                    handler.post(dayNightSync);
                    // 初始状态跟系统给的 splitState 走；读不到就按「还原」处理，
                    // 保证一打开高德通知栏就在（用户明确要的默认态）。
                    if (fullscreen) handler.post(enforce); else handler.post(enforce);
                }
                @Override public void onViewDetachedFromWindow(View v) {
                    handler.removeCallbacks(dayNightSync);
                    handler.removeCallbacks(enforce);
                }
            });
            int state = currentSplitState(activity);
            fullscreen = state == 2;
            applyFullscreen(activity, fullscreen);
            handler.post(enforce);
        }

        void toggle() {
            fullscreen = !fullscreen;
            applyFullscreen(activity, fullscreen);
            handler.removeCallbacks(enforce);
            handler.post(enforce);
            Log.i(TAG, "fullscreen toggle -> " + fullscreen);
        }
    }

    private static boolean systemNight(Context context) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class)
                    .invoke(null, "persist.sys.theme_night_mode", "");
            if ("night_mode_on".equals(v)) return true;
            if ("night_mode_off".equals(v)) return false;
        } catch (Throwable ignored) { }
        try {
            int mode = Settings.Secure.getInt(context.getContentResolver(), "ui_night_mode", -1);
            if (mode == 2) return true;
            if (mode == 1) return false;
        } catch (Throwable ignored) { }
        try {
            Configuration cfg = context.getResources().getConfiguration();
            return (cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void applySystemDayNight(Context context, boolean night) {
        try {
            android.content.Intent intent = new android.content.Intent("AUTONAVI_STANDARD_BROADCAST_RECV");
            intent.putExtra("KEY_TYPE", 0x2740);
            int mode = night ? 2 : 1;
            intent.putExtra("EXTRA_DAY_NIGHT_MODE", mode);
            context.sendBroadcast(intent);
            Log.i(TAG, "system night=" + night + " -> broadcast dayNightMode=" + mode);
        } catch (Throwable t) {
            Log.w(TAG, "send dayNightMode broadcast failed", t);
        }
    }

    /** 读当前窗口的 splitState（哪吒分屏协议）：2=全屏，0/1=分屏；读不到返回 -1。 */
    private static int currentSplitState(Activity activity) {
        try {
            Window window = activity.getWindow();
            if (window == null) return -1;
            WindowManager.LayoutParams attrs = window.getAttributes();
            java.lang.reflect.Field field = attrs.getClass().getField("splitState");
            return field.getInt(attrs);
        } catch (Throwable t) {
            Log.i(TAG, "splitState unsupported: " + t);
            return -1;
        }
    }

    private static void setNetaSplitState(Activity activity, int state) {
        try {
            Window window = activity.getWindow();
            if (window == null) return;
            WindowManager.LayoutParams attrs = window.getAttributes();
            java.lang.reflect.Field field = attrs.getClass().getField("splitState");
            field.setInt(attrs, state);
            window.setAttributes(attrs);
            Log.i(TAG, "Neta splitState -> " + state);
        } catch (Throwable t) {
            Log.i(TAG, "Neta splitState unsupported: " + t);
        }
    }

    /** 强制把顶部系统状态栏请回来（Android 11 起 insets controller 才是真开关）。 */
    private static void showStatusBar(Activity activity) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            WindowInsetsController c = activity.getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.show(WindowInsets.Type.statusBars());
            }
        } catch (Throwable t) {
            Log.w(TAG, "show status bar failed", t);
        }
    }

    private static void applyFullscreen(Activity activity, boolean on) {
        Window window = activity.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams lp = window.getAttributes();
        View decor = window.getDecorView();
        if (on) {
            setNetaSplitState(activity, 2);
            lp.flags |= WindowManager.LayoutParams.FLAG_FULLSCREEN;
            try { window.setAttributes(lp); } catch (Throwable ignored) { }
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    window.setDecorFitsSystemWindows(false);
                    WindowInsetsController c = window.getInsetsController();
                    if (c != null) {
                        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                        c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "insets controller hide failed", t);
                }
            }
            decor.setSystemUiVisibility(IMMERSIVE_FLAGS);
        } else {
            setNetaSplitState(activity, 0);
            lp.flags &= ~WindowManager.LayoutParams.FLAG_FULLSCREEN;
            try { window.setAttributes(lp); } catch (Throwable ignored) { }
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    window.setDecorFitsSystemWindows(true);
                    WindowInsetsController c = window.getInsetsController();
                    if (c != null) {
                        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                        // 只恢复顶部状态栏；底部原厂导航条继续隐藏，地图铺到底。
                        c.show(WindowInsets.Type.statusBars());
                    }
                } catch (Throwable ignored) { }
            }
            decor.setSystemUiVisibility(RESTORE_FLAGS);
            showStatusBar(activity);
        }
        decor.requestLayout();
        Log.i(TAG, "chrome " + (on ? "immersive" : "restore")
                + " sysui=0x" + Integer.toHexString(decor.getSystemUiVisibility()));
    }

    private static final class ExpandButton extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        ExpandButton(Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
            bg.setColor(0xB3101822);
            fg.setColor(Color.WHITE);
            fg.setStyle(Paint.Style.STROKE);
            fg.setStrokeCap(Paint.Cap.ROUND);
            fg.setStrokeJoin(Paint.Join.ROUND);
            setElevation(dp(context, 6));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float pad = w * 0.07f;
            rect.set(pad, pad, w - pad, h - pad);
            canvas.drawRoundRect(rect, w * 0.28f, w * 0.28f, bg);
            fg.setStrokeWidth(Math.max(2f, w * 0.045f));
            float cx = w / 2f;
            float cy = h / 2f;
            float gap = w * 0.05f;
            float d = w * 0.22f;
            float head = w * 0.13f;
            // arrow to top-right
            canvas.drawLine(cx + gap, cy - gap, cx + d, cy - d, fg);
            canvas.drawLine(cx + d, cy - d, cx + d - head, cy - d, fg);
            canvas.drawLine(cx + d, cy - d, cx + d, cy - d + head, fg);
            // arrow to bottom-left
            canvas.drawLine(cx - gap, cy + gap, cx - d, cy + d, fg);
            canvas.drawLine(cx - d, cy + d, cx - d + head, cy + d, fg);
            canvas.drawLine(cx - d, cy + d, cx - d, cy + d - head, fg);
        }
    }
}
