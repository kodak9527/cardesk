package com.cardesk.launcher.core.dock

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.UserHandle
import android.util.Log

/**
 * 哪吒 L 多用户车机的跨用户 overlay token 通道。
 *
 * - user 0（主驾进程）的 AccessibilityService 同时持有 display 0 和 display 1 的 2032 token；
 * - user 10（副驾进程）的 AccessibilityService 不会得到系统绑定，因此启动时向 user 0
 *   请求 display 1 的 token，拿到后自己的 GlobalDockService 才能在副驾屏创建 2032 窗口；
 * - 收发双方都声明了 `INTERACT_ACROSS_USERS` 与同签名自定义权限，广播显式指定接收组件，
 *   只传一个 IBinder token 和 displayId，不传任何界面内容。
 */
object NetaCrossUser {
    const val ACTION_REQUEST_TOKEN = "com.cardesk.netal.action.REQUEST_OVERLAY_TOKEN"
    const val ACTION_PROVIDE_TOKEN = "com.cardesk.netal.action.PROVIDE_OVERLAY_TOKEN"
    private const val EXTRA_DISPLAY_ID = "display_id"
    private const val EXTRA_SOURCE_USER = "source_user"
    private const val EXTRA_TOKEN_BUNDLE = "token_bundle"
    private const val EXTRA_TOKEN = "token"
    private const val TAG = "CarDesk/Dock"

    fun myUserId(): Int = Process.myUid() / 100000

    fun requestToken(context: Context, displayId: Int, ownerUserId: Int) {
        val intent = Intent(ACTION_REQUEST_TOKEN).setComponent(
            ComponentName(context.packageName, NetaTokenReceiver::class.java.name),
        )
        intent.putExtra(EXTRA_DISPLAY_ID, displayId)
        intent.putExtra(EXTRA_SOURCE_USER, myUserId())
        sendAsUser(context, intent, ownerUserId)
    }

    fun provideToken(context: Context, displayId: Int, token: IBinder, targetUserId: Int) {
        val intent = Intent(ACTION_PROVIDE_TOKEN).setComponent(
            ComponentName(context.packageName, NetaTokenReceiver::class.java.name),
        )
        intent.putExtra(EXTRA_DISPLAY_ID, displayId)
        intent.putExtra(EXTRA_SOURCE_USER, myUserId())
        intent.putExtra(EXTRA_TOKEN_BUNDLE, Bundle().apply { putBinder(EXTRA_TOKEN, token) })
        sendAsUser(context, intent, targetUserId)
    }

    private fun sendAsUser(context: Context, intent: Intent, userId: Int) {
        runCatching {
            val target = userHandle(userId)
            val method = context.javaClass.getMethod(
                "sendBroadcastAsUser",
                Intent::class.java,
                UserHandle::class.java,
            )
            method.invoke(context, intent, target)
        }.onFailure {
            Log.w(TAG, "跨用户广播失败 action=${intent.action} user=$userId", it)
        }
    }

    private fun userHandle(userId: Int): UserHandle {
        runCatching {
            val method = UserHandle::class.java.getMethod("getUserHandleForUid", Integer.TYPE)
            return method.invoke(null, userId * 100000) as UserHandle
        }
        return UserHandle::class.java.getConstructor(Integer.TYPE)
            .newInstance(userId) as UserHandle
    }

    internal fun displayId(intent: Intent): Int = intent.getIntExtra(EXTRA_DISPLAY_ID, -1)
    internal fun sourceUser(intent: Intent): Int = intent.getIntExtra(EXTRA_SOURCE_USER, -1)
    internal fun token(intent: Intent): IBinder? =
        intent.getBundleExtra(EXTRA_TOKEN_BUNDLE)?.getBinder(EXTRA_TOKEN)
}

class NetaTokenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        if (intent == null) return
        val displayId = NetaCrossUser.displayId(intent)
        if (displayId < 0) return
        when (intent.action) {
            NetaCrossUser.ACTION_REQUEST_TOKEN -> {
                val token = NetaDockAccessibilityService.tokenForDisplay(displayId) ?: return
                val targetUser = NetaCrossUser.sourceUser(intent)
                if (targetUser >= 0 && targetUser != NetaCrossUser.myUserId()) {
                    Log.i("CarDesk/Dock", "跨用户提供 overlay token display=$displayId -> user=$targetUser")
                    NetaCrossUser.provideToken(ctx, displayId, token, targetUser)
                }
            }
            NetaCrossUser.ACTION_PROVIDE_TOKEN -> {
                val token = NetaCrossUser.token(intent) ?: return
                val sourceUser = NetaCrossUser.sourceUser(intent)
                if (sourceUser >= 0 && sourceUser != NetaCrossUser.myUserId()) {
                    Log.i("CarDesk/Dock", "收到跨用户 overlay token display=$displayId from user=$sourceUser")
                    NetaDockAccessibilityService.putOverlayToken(displayId, token)
                }
            }
        }
    }
}
