package com.cardesk.launcher.core

import android.content.Context
import android.os.SystemClock
import com.cardesk.launcher.core.log.LogTags
import com.cardesk.launcher.core.log.Logx
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 哪吒 L 全局全屏强制器。
 *
 * 原厂分屏会在其它应用（原厂设置、地图、空调等）成为前台时恢复左右分屏。
 * 这里使用 HZEP32 已知 ROM 私有 transaction（与 APP_HJ QuickOps 相同）：
 * `service call activity 221 s16 <package> i32 1 i32 0 i32 0`
 * 让前台应用保持全屏，隐藏原厂左侧/底部面板。
 */
object NetaFullscreenEnforcer {

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "cardesk-neta-fullscreen").apply { isDaemon = true }
    }

    @Volatile private var lastPackage: String? = null
    @Volatile private var lastAt = 0L
    @Volatile private var lastSuccess: Boolean? = null

    private val validPackage = Regex("^[A-Za-z0-9._]+$")

    /** 主进程（user 0）按当前前台包名周期强制全屏。 */
    fun tick(context: Context, topPackage: String?) {
        if (android.os.Process.myUid() / 100000 != 0) return
        val pkg = topPackage?.trim().orEmpty()
        if (pkg.isEmpty() || !validPackage.matches(pkg)) return
        val now = SystemClock.elapsedRealtime()
        if (pkg == lastPackage && now - lastAt < REPEAT_MS) return
        lastPackage = pkg
        lastAt = now
        enqueue(context.applicationContext, pkg)
    }

    /** 启动外部应用前预置包级全屏状态（不阻塞调用线程）。 */
    fun forcePackageAsync(context: Context, pkg: String?) {
        if (android.os.Process.myUid() / 100000 != 0) return
        val target = pkg?.trim().orEmpty()
        if (target.isEmpty() || !validPackage.matches(target)) return
        enqueue(context.applicationContext, target)
    }

    fun lastResult(): Boolean? = lastSuccess

    private fun enqueue(app: Context, pkg: String) {
        runCatching {
            executor.execute {
                val previous = lastSuccess
                val ok = runCatching { execute(app, pkg) }.getOrDefault(false)
                lastSuccess = ok
                if (previous != ok) logOnce(pkg, ok, if (ok) "ok" else "failed")
            }
        }.onFailure { Logx.w(LogTags.SYS, "提交全局全屏任务失败", it) }
    }

    private fun execute(app: Context, pkg: String): Boolean {
        val direct = runCatching { invokeServiceCall(pkg, useSu = false) }.getOrDefault(false)
        if (direct) return true
        return runCatching { invokeServiceCall(pkg, useSu = true) }.getOrDefault(false)
    }

    private fun invokeServiceCall(pkg: String, useSu: Boolean): Boolean {
        val serviceBin = if (File("/system/bin/service").exists()) "/system/bin/service" else "service"
        val args = arrayOf(
            serviceBin, "call", "activity", "221",
            "s16", pkg, "i32", "1", "i32", "0", "i32", "0",
        )
        val cmd = if (useSu) arrayOf("su", "-c", args.joinToString(" ")) else args
        val process = Runtime.getRuntime().exec(cmd)
        try {
            val finished = process.waitFor(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return false
            }
            val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val err = process.errorStream.bufferedReader().use { it.readText() }.trim()
            val ok = process.exitValue() == 0 &&
                out.contains("Result:", ignoreCase = true) &&
                !out.contains("Error", ignoreCase = true) &&
                !out.contains("Exception", ignoreCase = true) &&
                !err.contains("Permission Denial", ignoreCase = true) &&
                !err.contains("Exception", ignoreCase = true)
            if (!ok && out.isNotEmpty()) {
                Logx.d(LogTags.SYS, "全局全屏 transaction 返回", "pkg" to pkg, "out" to out.take(160))
            }
            return ok
        } finally {
            runCatching { process.destroy() }
        }
    }

    private fun logOnce(pkg: String, ok: Boolean, via: String) {
        if (ok) {
            Logx.i(LogTags.SYS, "全局全屏已强制", "pkg" to pkg, "via" to via)
        } else {
            Logx.w(LogTags.SYS, "全局全屏强制失败", "pkg" to pkg, "via" to via)
        }
    }

    private const val REPEAT_MS = 4_000L
    private const val TIMEOUT_MS = 2_500L
}
