package com.cardesk.navcheck;

import android.app.HozonPermissionManager;
import android.content.Context;

/**
 * 调用车机厂商的隐藏权限接口。
 *
 * android.app.HozonPermissionManager 不在公开 SDK 里，ART 会把它的方法从反射列表中过滤掉，
 * 所以反射调用拿不到方法；这里用编译期桩类（stub/android/app/HozonPermissionManager.java）
 * 让 javac 生成直接的 invoke-virtual 调用，运行时解析到真机框架里的真类。
 * 应用 targetSdk 28，隐藏 API 只告警不拦截。
 *
 * 动作与原厂设置应用完全一致：关闭定位 = revokeRuntimePermission，打开定位 = grantRuntimePermission。
 */
public final class Vendor {

    private static final String SERVICE = "hozon_permission";

    private Vendor() { }

    public static void grant(Context context, String permission) {
        HozonPermissionManager manager =
                (HozonPermissionManager) context.getSystemService(SERVICE);
        manager.grantRuntimePermission(permission);
    }

    public static void revoke(Context context, String permission) {
        HozonPermissionManager manager =
                (HozonPermissionManager) context.getSystemService(SERVICE);
        manager.revokeRuntimePermission(permission);
    }
}
