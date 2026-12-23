package com.cardesk.launcher.core.dock

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * 哪吒 L 全局 Dock 的窗口 Token 提供者。
 *
 * 本机 `INTERNAL_SYSTEM_WINDOW` 是纯 signature 权限，privapp 白名单无法授予，
 * 因此 `TYPE_NAVIGATION_BAR_PANEL(2024)` 和直接 `TYPE_ACCESSIBILITY_OVERLAY(2032)`
 * 都拿不到合法 WindowToken。系统只给已启用的 AccessibilityService 分配
 * `getOverlayWindowToken()`（层级 31，高于原厂 `Launcher NavBar` 的 24）。
 *
 * 本服务不读取、不注入、不监听任何界面内容，只反射读取 AccessibilityService
 * 自己 `WindowManager` 上的默认 overlay token，交给 [GlobalDockService]。
 */
class NetaDockAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        val token = readOverlayToken()
        overlayToken = token
        Log.i(TAG, "Neta 无障碍悬浮层 token=${if (token != null) "已获取" else "null"}")
        GlobalDockService.onAccessibilityTokenChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        overlayToken = null
        GlobalDockService.onAccessibilityTokenChanged()
        super.onDestroy()
    }

    private fun readOverlayToken(): IBinder? = runCatching {
        val wm = getSystemService(WINDOW_SERVICE)
        val field = wm.javaClass.getDeclaredField("mDefaultToken")
        field.isAccessible = true
        field.get(wm) as? IBinder
    }.onFailure {
        Log.w(TAG, "读取无障碍悬浮层 token 失败", it)
    }.getOrNull()

    companion object {
        private const val TAG = "CarDesk/Dock"

        @Volatile
        var overlayToken: IBinder? = null
            private set

        /**
         * 特权安装（持有 WRITE_SECURE_SETTINGS）时自动把本服务加入无障碍列表，
         * 保留车机已有的其它无障碍服务；普通安装没有该权限，静默失败并继续走 2038。
         */
        fun ensureEnabled(context: Context): Boolean {
            val resolver = context.contentResolver
            val self = ComponentName(context, NetaDockAccessibilityService::class.java)
            return runCatching {
                val current = Settings.Secure.getString(
                    resolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ).orEmpty()
                // 系统/其它工具可能写成短格式（pkg/.Class），按 ComponentName 归一化比较。
                val entries = current.split(':').mapNotNull { ComponentName.unflattenFromString(it) }
                if (entries.any { it == self }) return true
                val next = if (current.isBlank()) self.flattenToShortString()
                else "$current:${self.flattenToShortString()}"
                Settings.Secure.putString(
                    resolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    next,
                )
                Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                Log.i(TAG, "已为全局 Dock 启用无障碍悬浮层 token 服务")
                true
            }.getOrElse {
                Log.w(TAG, "启用无障碍悬浮层 token 服务失败（普通安装或无 WRITE_SECURE_SETTINGS）")
                false
            }
        }
    }
}
