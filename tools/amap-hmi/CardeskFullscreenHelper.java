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

/** The button owns both system bars. The native top-right row is laid out in GFrame. */
public final class CardeskFullscreenHelper {
    private static final String TAG = "CardeskAmapHelper";
    private static final int BTN_ID = 0x7f0f0ff1;
    private static final int SIZE_DP = 48;

    public static void install(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.findViewById(BTN_ID) != null) return;
        ExpandButton button = new ExpandButton(activity);
        button.setId(BTN_ID);
        button.setContentDescription("全屏/还原");
        int size = dp(activity, SIZE_DP);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        lp.topMargin = dp(activity, 180);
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
            View content = activity.findViewById(android.R.id.content);
            final int originalBottom = content.getPaddingBottom();
            content.setOnApplyWindowInsetsListener((view, insets) -> {
                int status = Build.VERSION.SDK_INT >= 30
                        ? insets.getInsets(WindowInsets.Type.statusBars()).top
                        : insets.getSystemWindowInsetTop();
                int dock = Build.VERSION.SDK_INT >= 30
                        ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                        : insets.getSystemWindowInsetBottom();
                int top = fullscreen ? 0 : status;
                int bottom = originalBottom + (fullscreen ? 0 : dock);
                if (view.getPaddingTop() != top || view.getPaddingBottom() != bottom) {
                    view.setPadding(view.getPaddingLeft(), top, view.getPaddingRight(), bottom);
                    Log.i(TAG, "insets applied top=" + top + " bottom=" + bottom
                            + " statusInset=" + status + " navInset=" + dock);
                }
                return insets;
            });
            button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {
                    handler.removeCallbacks(dayNightSync);
                    handler.post(dayNightSync);
                    v.getViewTreeObserver().addOnWindowFocusChangeListener(focus);
                    restoreBars();
                }
                @Override public void onViewDetachedFromWindow(View v) {
                    handler.removeCallbacks(dayNightSync);
                    if (v.getViewTreeObserver().isAlive()) {
                        v.getViewTreeObserver().removeOnWindowFocusChangeListener(focus);
                    }
                }
            });
            applyMode();
        }

        final android.view.ViewTreeObserver.OnWindowFocusChangeListener focus = focused -> {
            if (focused) restoreBars();
        };

        void toggle() {
            fullscreen = !fullscreen;
            applyMode();
        }

        private void applyMode() {
            Window w = activity.getWindow();
            CardeskChrome.select(w.getDecorView(), fullscreen);
            setNetaSplitState(activity, fullscreen ? 2 : 0);
            if (fullscreen) w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            else w.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
            button.setTranslationY(fullscreen ? 0 : dp(activity, 26));
            button.setContentDescription(fullscreen ? "还原地图" : "全屏地图");
            restoreBars();
            Log.i(TAG, "chrome mode=" + (fullscreen ? "expanded" : "normal")
                    + " splitState=" + currentSplitState(activity)
                    + " flags=0x" + Integer.toHexString(w.getDecorView().getSystemUiVisibility()));
        }

        private void restoreBars() {
            Window window = activity.getWindow();
            View decor = window.getDecorView();
            CardeskChrome.setSysUi(decor, decor.getSystemUiVisibility());
            if (Build.VERSION.SDK_INT >= 30 && decor.isAttachedToWindow()) {
                WindowInsetsController controller = window.getInsetsController();
                if (controller != null) {
                    int bars = WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars();
                    if (fullscreen) {
                        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                        controller.hide(bars);
                    } else {
                        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_BARS_BY_TOUCH);
                        controller.show(bars);
                    }
                }
            }
            if (button.getParent() instanceof View) ((View)button.getParent()).requestApplyInsets();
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
