package com.cardesk.launcher.core.dock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.ConcurrentHashMap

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
 *
 * 副驾屏（display 1）由 user 10 渲染，但系统的 AccessibilityManagerService
 * 只为当前 user 0 绑定无障碍服务。因此 user 0 的连接同时通过
 * `createDisplayContext(display 1)` 取得副驾屏的 overlay token，再由
 * [NetaCrossUser] 通过签名权限保护的跨用户广播交给 user 10 的 GlobalDockService。
 */
class NetaDockAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val mainToken = readOverlayToken(getSystemService(WINDOW_SERVICE))
        if (mainToken != null) putOverlayToken(Display.DEFAULT_DISPLAY, mainToken)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val dm = getSystemService(DISPLAY_SERVICE) as? DisplayManager
            dm?.displays?.forEach { display ->
                if (display.displayId == Display.DEFAULT_DISPLAY) return@forEach
                if (!display.isValid || display.state != Display.STATE_ON) return@forEach
                runCatching {
                    // 只创建显示上下文，不添加窗口：该调用会把本连接在该屏的
                    // overlay token 设为 WindowManager 的 defaultToken。
                    val displayContext = createDisplayContext(display)
                    val displayWm = displayContext.getSystemService(WINDOW_SERVICE)
                    val token = readOverlayToken(displayWm)
                    if (token != null) putOverlayToken(display.displayId, token)
                }.onFailure {
                    Log.w(TAG, "读取 display=${display.displayId} overlay token 失败", it)
                }
            }
        }
        Log.i(TAG, "Neta 无障碍悬浮层 token=${overlayTokens.keys.sorted()}")
        GlobalDockService.onAccessibilityTokenChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        overlayTokens.clear()
        GlobalDockService.onAccessibilityTokenChanged()
        super.onDestroy()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    private fun readOverlayToken(windowManager: Any?): IBinder? = runCatching {
        val wm = windowManager ?: return null
        val field = wm.javaClass.getDeclaredField("mDefaultToken")
        field.isAccessible = true
        field.get(wm) as? IBinder
    }.onFailure {
        Log.w(TAG, "读取无障碍悬浮层 token 失败", it)
    }.getOrNull()

    companion object {
        private const val TAG = "CarDesk/Dock"

        @Volatile
        private var instance: NetaDockAccessibilityService? = null

        /** 通过无障碍服务执行系统返回；比 INJECT_EVENTS 更可靠，且能跨到任意前台应用。 */
        fun performBack(): Boolean {
            val svc = instance ?: return false
            return runCatching { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }.getOrDefault(false)
        }

        fun isConnected(): Boolean = instance != null

        @Volatile
        private var reconnectScheduled = false
        private val reconnectHandler by lazy { Handler(Looper.getMainLooper()) }

        /**
         * 进程被系统更新/强杀后，AccessibilityManagerService 会把本服务标成 crashed
         * 并不再自动重绑（画中画触摸会全部失效）。启动后若 1.8s 仍未连上，
         * 仅把本组件从安全设置里移除再写回，触发系统重新绑定（不影响其它无障碍服务）。
         */
        fun ensureConnectedSoon(context: Context) {
            if (instance != null || reconnectScheduled) return
            reconnectScheduled = true
            val app = context.applicationContext
            reconnectHandler.postDelayed({
                reconnectScheduled = false
                if (instance != null) return@postDelayed
                ensureEnabled(app)
                if (instance != null) return@postDelayed
                forceRebind(app)
            }, 1800L)
        }

        private fun forceRebind(context: Context) {
            val resolver = context.contentResolver
            val self = ComponentName(context, NetaDockAccessibilityService::class.java)
            val current = Settings.Secure.getString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            val entries = current.split(':').filter { it.isNotBlank() }
            val selfShort = self.flattenToShortString()
            val others = entries.filter { ComponentName.unflattenFromString(it) != self }
            if (others.size == entries.size && entries.none { it == selfShort }) return
            Log.i(TAG, "无障碍服务未连接，触发重新绑定（保留其它服务）")
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                others.joinToString(":"),
            )
            reconnectHandler.postDelayed({
                val latest = Settings.Secure.getString(
                    resolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ).orEmpty()
                val latestEntries = latest.split(':').filter { it.isNotBlank() }
                val already = latestEntries.any { ComponentName.unflattenFromString(it) == self }
                val next = if (already) latest else (latestEntries + selfShort).joinToString(":")
                Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
                Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }, 350L)
        }

        /** 通过无障碍手势向指定显示屏注入触摸（Android 11 无 InputForwarder 时的画中画触摸通路）。 */
        fun dispatchGesture(
            gesture: GestureDescription,
            callback: AccessibilityService.GestureResultCallback? = null,
        ): Boolean {
            val svc = instance ?: return false
            return runCatching {
                svc.dispatchGesture(gesture, callback, Handler(Looper.getMainLooper()))
            }.getOrElse {
                Log.w(TAG, "无障碍手势派发失败", it)
                false
            }
        }

        private val overlayTokens = ConcurrentHashMap<Int, IBinder>()

        fun tokenForDisplay(displayId: Int): IBinder? = overlayTokens[displayId]

        fun putOverlayToken(displayId: Int, token: IBinder) {
            val old = overlayTokens.put(displayId, token)
            if (old !== token) {
                Log.i(TAG, "Neta 无障碍悬浮层 token 更新 display=$displayId")
                GlobalDockService.onAccessibilityTokenChanged()
            }
        }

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
