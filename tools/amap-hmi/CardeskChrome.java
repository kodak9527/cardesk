package com.autonavi.amapauto;

import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import java.lang.ref.WeakReference;

/** Only the map window owns a display mode. Leave dialogs and other activities alone. */
public final class CardeskChrome {
    private static final int LAYOUT = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
    private static final int HIDE = View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
    private static final int CONTROLLED = HIDE | View.SYSTEM_UI_FLAG_IMMERSIVE
            | View.SYSTEM_UI_FLAG_LOW_PROFILE;
    private static final int WINDOW_FULL = WindowManager.LayoutParams.FLAG_FULLSCREEN;
    private static WeakReference<View> owner = new WeakReference<>(null);
    private static boolean expanded;

    private CardeskChrome() {}

    static void select(View decor, boolean fullscreen) {
        owner = new WeakReference<>(decor);
        expanded = fullscreen;
    }

    // During Activity.onCreate the app can request immersive mode before install().
    private static boolean isMap(View root) {
        if (root == owner.get()) return true;
        Context c = root.getContext();
        while (c instanceof ContextWrapper) {
            if (c instanceof android.app.Activity) {
                android.app.Activity a = (android.app.Activity)c;
                return a.getClass().getName().equals("com.autonavi.amapauto.MainMapActivity")
                        && a.getWindow().peekDecorView() == root;
            }
            Context next = ((ContextWrapper)c).getBaseContext();
            if (next == c) break;
            c = next;
        }
        return false;
    }

    static int flags(int requested, boolean fullscreen) {
        return (requested & ~CONTROLLED) | LAYOUT | (fullscreen ? HIDE : 0);
    }

    public static void setSysUi(View view, int requested) {
        if (view == null) return;
        View root = view.getRootView();
        int value = requested;
        if (isMap(root)) {
            // Only the decor owns hide bits. A child must not retain them after restore.
            value = view == root ? flags(requested, root == owner.get() && expanded)
                                 : requested & ~CONTROLLED;
        }
        if (view.getSystemUiVisibility() != value) view.setSystemUiVisibility(value);
    }

    private static int filterWindow(Window window, int bits, boolean adding) {
        if ((bits & WINDOW_FULL) == 0) return bits;
        View decor = window.peekDecorView();
        if (decor != null && isMap(decor) && adding != (decor == owner.get() && expanded)) {
            return bits & ~WINDOW_FULL;
        }
        return bits;
    }

    public static void addFlags(Window window, int bits) {
        int value = filterWindow(window, bits, true);
        if (value != 0) window.addFlags(value);
    }

    public static void clearFlags(Window window, int bits) {
        int value = filterWindow(window, bits, false);
        if (value != 0) window.clearFlags(value);
    }
}
