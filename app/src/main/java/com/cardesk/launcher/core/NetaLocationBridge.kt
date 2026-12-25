package com.cardesk.launcher.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import com.cardesk.launcher.core.log.LogTags
import com.cardesk.launcher.core.log.Logx
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 哪吒 L 原厂定位桥接（只在本车型安装包启用）。
 *
 * 目标：新高德 `com.autonavi.amapautolite` 只读 Android `gps` provider，而原厂
 * HMI/高德的融合定位与 gpsinfo NMEA 不在标准 LocationManager 里。本桥接在后台
 * 低频率读取原厂来源，再通过系统 `gps` 测试 Provider 注入：
 *
 * 1. 原厂 `com.hozonauto.launcher` 的 `locationInfoStorage.xml`（优先，融合/网络定位，
 *    室内也能有坐标；只读文件、5 秒轮询一次，文件不可读时降到 60 秒重试日志）；
 * 2. 车机 `sys.gps.pts`（通常 `/dev/pts/0`）NMEA GGA/RMC（行驶中实时 GNSS，
 *    约 400 B/s，1 Hz 左右解析；静止时 3 秒才注入一次）；
 * 3. 启动兜底：CarDesk 自己持久化的上次有效坐标（把新高德从默认北京带回真实城市）。
 *
 * 性能约束：所有 I/O 在后台守护线程；NMEA 单独阻塞读线程；缓存线程单线程调度，
 * 不触碰主线程、不启动额外进程、不 SQLite 查询、不写第三方应用目录。
 */
object NetaLocationBridge {

    private const val TAG = LogTags.LOCATION
    private const val GPS = LocationManager.GPS_PROVIDER

    private const val CACHE_POLL_MS = 5_000L
    private const val UNREADABLE_LOG_INTERVAL_MS = 60_000L
    private const val CACHE_REFRESH_MS = 15_000L
    private const val NMEA_FRESH_MS = 15_000L
    private const val NMEA_REOPEN_MS = 3_000L
    private const val NMEA_MIN_INTERVAL_MOVING_MS = 900L
    private const val NMEA_MIN_INTERVAL_IDLE_MS = 3_000L
    private const val FACTORY_CACHE_MAX_AGE_MS = 30 * 60 * 1000L
    private const val PERSISTED_FIX_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L
    private const val BOOTSTRAP_ACCURACY_M = 1_500f
    private const val NEVER = -1_000_000_000_000L

    private val FACTORY_CACHE_PATHS = listOf(
        "/data/user/0/com.hozonauto.launcher/shared_prefs/locationInfoStorage.xml",
        "/data/data/com.hozonauto.launcher/shared_prefs/locationInfoStorage.xml",
        "/data/user_de/0/com.hozonauto.launcher/shared_prefs/locationInfoStorage.xml",
        "/data/user/10/com.hozonauto.launcher/shared_prefs/locationInfoStorage.xml",
    )

    private val startLock = Any()
    private val injectLock = Any()
    private val nmeaLock = Any()

    @Volatile private var started = false
    @Volatile private var app: Context? = null
    @Volatile private var appPrefs: Prefs? = null
    @Volatile private var executor: ScheduledExecutorService? = null
    @Volatile private var nmeaThread: Thread? = null

    @Volatile private var lastNmeaFixElapsed = NEVER
    @Volatile private var lastNmeaInjectElapsed = NEVER
    @Volatile private var factoryCacheActive = false
    @Volatile private var lastInjectElapsed = NEVER
    @Volatile private var lastInjectSource: String = ""
    @Volatile private var lastInjectedLat: Double = Double.NaN
    @Volatile private var lastInjectedLon: Double = Double.NaN

    private var lastCacheKey: String = ""
    private var lastCacheInjectElapsed = NEVER
    private var lastUnreadableLogElapsed = NEVER
    private var lastNmeaOpenLogElapsed = NEVER
    private var lastNmeaInjectLogElapsed = NEVER
    private var bootstrapTried = false
    @Volatile private var lastBootstrapInjectElapsed = NEVER
    @Volatile private var seededSystemLat = Double.NaN
    @Volatile private var seededSystemLon = Double.NaN
    @Volatile private var seededSystemAccuracy = 50f
    private var nmeaOpenLogged = false
    private var nmeaFirstFixLogged = false
    private var cacheFirstFixLogged = false
    private var providerReady = false
    private var providerAttempted = false
    private var providerLastAttemptElapsed = NEVER
    private var providerFailedLogged = false

    fun start(context: Context) {
        val application = context.applicationContext
        if (application.packageName != "com.cardesk.netal") return
        synchronized(startLock) {
            if (started) return
            started = true
            app = application
            appPrefs = Prefs(application)
        }
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "neta-loc-cache").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY + 2
            }
        }
        executor = exec
        exec.scheduleWithFixedDelay(
            { runCatching { pollFactoryCache() }.onFailure { Logx.w(TAG, "原厂定位轮询异常", it) } },
            0L,
            CACHE_POLL_MS,
            TimeUnit.MILLISECONDS,
        )
        // 等桌面/PIP 启动波峰过去再开始读 NMEA，避免开机时抢 CPU。
        exec.schedule(
            {
                val t = Thread({ nmeaLoop() }, "neta-loc-nmea").apply {
                    isDaemon = true
                    priority = Thread.MIN_PRIORITY + 1
                }
                synchronized(nmeaLock) {
                    if (started) nmeaThread = t
                }
                if (started) t.start()
            },
            800L,
            TimeUnit.MILLISECONDS,
        )
        Logx.i(
            TAG,
            "原厂定位桥接启动",
            "cachePaths" to FACTORY_CACHE_PATHS.size,
            "gpsPts" to nmeaPath(),
            "installLocationProvider" to hasInstallPermission(application),
        )
    }

    fun stop() {
        synchronized(startLock) {
            if (!started) return
            started = false
        }
        runCatching { executor?.shutdownNow() }
        executor = null
        synchronized(nmeaLock) {
            nmeaThread?.interrupt()
            nmeaThread = null
        }
        lastNmeaFixElapsed = NEVER
        factoryCacheActive = false
        lastInjectElapsed = NEVER
        lastCacheKey = ""
        Logx.i(TAG, "原厂定位桥接已停止")
    }

    /** 当前桥接状态（诊断/日志用）。 */
    fun describe(): String {
        val elapsed = SystemClock.elapsedRealtime()
        val nmeaAge = if (lastNmeaFixElapsed == NEVER) -1L else elapsed - lastNmeaFixElapsed
        return "started=$started source=$lastInjectSource providerReady=$providerReady nmeaAgeMs=$nmeaAge"
    }

    // ------------------------------------------------------------------ 原厂缓存

    private fun pollFactoryCache() {
        val ctx = app ?: return
        val nowElapsed = SystemClock.elapsedRealtime()
        // NMEA 刚刚有有效 fix 时以实时 GNSS 为准，不拿原厂缓存覆盖。
        if (lastNmeaFixElapsed != NEVER && nowElapsed - lastNmeaFixElapsed < NMEA_FRESH_MS) {
            return
        }
        val parsed = readFactoryCache(nowElapsed)
        if (parsed == null) {
            factoryCacheActive = false
            maybeBootstrap(ctx)
            return
        }
        val nowMs = System.currentTimeMillis()
        val ageMs = nowMs - (parsed.timeMs ?: nowMs)
        if (ageMs > FACTORY_CACHE_MAX_AGE_MS) {
            factoryCacheActive = false
            maybeBootstrap(ctx)
            return
        }
        // 原厂缓存还在持续更新（≤2 分钟）时视为活跃来源，此时不打开 /dev/pts/0，
        // 避免与车机 GNSS HAL 争抢 NMEA；缓存停更/不可读时才启用 NMEA 直读。
        factoryCacheActive = ageMs <= 120_000L
        val key = "${parsed.lat},${parsed.lon},${parsed.timeMs ?: 0L}"
        val unchanged = key == lastCacheKey
        if (unchanged && nowElapsed - lastCacheInjectElapsed < CACHE_REFRESH_MS) return
        val fresh = ageMs in 0L..120_000L
        val injectTimeMs = if (fresh) (parsed.timeMs ?: nowMs) else nowMs
        val accuracy = parsed.accuracyMeters?.coerceIn(3f, 500f) ?: 50f
        if (injectFix("factory-cache", parsed.lat, parsed.lon, accuracy, injectTimeMs, sourceTimeMs = parsed.timeMs)) {
            lastCacheKey = key
            lastCacheInjectElapsed = nowElapsed
            if (!cacheFirstFixLogged) {
                cacheFirstFixLogged = true
                Logx.i(
                    TAG,
                    "原厂定位桥接生效",
                    "source" to "factory-cache",
                    "key" to parsed.key,
                    "lat" to parsed.lat,
                    "lon" to parsed.lon,
                    "accuracy" to accuracy,
                    "ageMs" to ageMs,
                )
            }
        }
    }

    private fun readFactoryCache(nowElapsed: Long): ParsedFactoryLocation? {
        val ctx = app ?: return null
        var lastError: String? = null
        for (path in FACTORY_CACHE_PATHS) {
            val file = File(path)
            if (!file.exists()) continue
            if (!file.canRead()) {
                lastError = "unreadable"
                continue
            }
            val text = try {
                if (file.length() > 64 * 1024L) {
                    lastError = "too-large"
                    continue
                }
                file.readText()
            } catch (t: Throwable) {
                lastError = t.javaClass.simpleName
                continue
            }
            val prefs = appPrefs ?: Prefs(ctx).also { appPrefs = it }
            val hintLat = if (lastInjectedLat.isFinite()) lastInjectedLat else prefs.weatherFixLat.toDouble()
            val hintLon = if (lastInjectedLon.isFinite()) lastInjectedLon else prefs.weatherFixLon.toDouble()
            val parsed = NetaLocationParsers.parseFactoryXml(
                xml = text,
                fileModifiedMs = file.lastModified(),
                hintLat = if (NetaLocationParsers.isValidLatLon(hintLat, hintLon)) hintLat else null,
                hintLon = if (NetaLocationParsers.isValidLatLon(hintLat, hintLon)) hintLon else null,
            )
            if (parsed == null) {
                lastError = "parse-failed(len=${text.length})"
                continue
            }
            return parsed
        }
        if (lastError != null && nowElapsed - lastUnreadableLogElapsed >= UNREADABLE_LOG_INTERVAL_MS) {
            lastUnreadableLogElapsed = nowElapsed
            Logx.i(
                TAG,
                "原厂定位缓存暂不可用",
                "reason" to lastError,
                "hint" to "需要原厂 HMI 私有 prefs 可读；否则回落 NMEA/持久定位",
            )
        }
        return null
    }

    /**
     * 原厂缓存读不到（文件属 system:system，CarDesk uid 无法穿透）且室内 GNSS 无有效 GGA 时，
     * 用替换 gps provider 之前抓到的系统 lastKnownLocation / 上次注入坐标周期性刷新定位。
     * 若完全不注入，Amap 只能拿到几十分钟前的旧 fix 或干脆长时间无新位置。
     */
    private fun maybeBootstrap(ctx: Context) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (lastBootstrapInjectElapsed != NEVER && nowElapsed - lastBootstrapInjectElapsed < CACHE_REFRESH_MS) return
        if (lastInjectElapsed != NEVER && nowElapsed - lastInjectElapsed < CACHE_REFRESH_MS) return
        seedSystemLastKnownIfNeeded(ctx)
        var source = "system-last-known"
        var lat = seededSystemLat
        var lon = seededSystemLon
        var accuracy = seededSystemAccuracy
        var sourceTime = 0L
        if (!NetaLocationParsers.isValidLatLon(lat, lon) &&
            NetaLocationParsers.isValidLatLon(lastInjectedLat, lastInjectedLon)
        ) {
            source = "last-injected"
            lat = lastInjectedLat
            lon = lastInjectedLon
            accuracy = 25f
        }
        if (!NetaLocationParsers.isValidLatLon(lat, lon)) {
            val prefs = appPrefs ?: Prefs(ctx).also { appPrefs = it }
            val pLat = prefs.weatherFixLat.toDouble()
            val pLon = prefs.weatherFixLon.toDouble()
            val time = prefs.weatherFixTime
            val age = System.currentTimeMillis() - time
            if (NetaLocationParsers.isValidLatLon(pLat, pLon) && time > 0L && age in 0L..PERSISTED_FIX_MAX_AGE_MS) {
                source = "persisted"
                lat = pLat
                lon = pLon
                accuracy = BOOTSTRAP_ACCURACY_M
                sourceTime = time
            }
        }
        if (!NetaLocationParsers.isValidLatLon(lat, lon)) return
        lastBootstrapInjectElapsed = nowElapsed
        if (injectFix(
                source = source,
                lat = lat,
                lon = lon,
                accuracy = accuracy,
                timeMs = System.currentTimeMillis(),
                sourceTimeMs = sourceTime.takeIf { it > 0L },
            )
        ) {
            if (!bootstrapTried) {
                bootstrapTried = true
                Logx.i(
                    TAG,
                    "原厂缓存/NMEA 暂不可用，使用系统最后定位兜底",
                    "source" to source,
                    "lat" to lat,
                    "lon" to lon,
                    "accuracy" to accuracy,
                )
            }
        }
    }

    /** 在 gps provider 被测试 provider 替换前，先收下系统当前最后一次有效定位作为兜底。 */
    private fun seedSystemLastKnownIfNeeded(ctx: Context) {
        if (NetaLocationParsers.isValidLatLon(seededSystemLat, seededSystemLon)) return
        val lm = runCatching {
            ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull() ?: return
        for (provider in listOf(GPS, "fused", "network")) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            val lat = loc.latitude
            val lon = loc.longitude
            if (!NetaLocationParsers.isValidLatLon(lat, lon)) continue
            // 实时 NMEA 已经拿到有效 fix 时，不再用旧 lastKnown 覆盖。
            if (lastNmeaFixElapsed != NEVER && SystemClock.elapsedRealtime() - lastNmeaFixElapsed < NMEA_FRESH_MS) return
            seededSystemLat = lat
            seededSystemLon = lon
            seededSystemAccuracy = loc.accuracy.takeIf { it in 3f..100f } ?: 25f
            Logx.i(
                TAG,
                "已缓存系统最后定位",
                "provider" to provider,
                "lat" to lat,
                "lon" to lon,
                "accuracy" to loc.accuracy,
            )
            return
        }
    }

    // ------------------------------------------------------------------ gpsinfo NMEA 桥

    private fun nmeaLoop() {
        val ctx = app ?: return
        val accumulator = NetaLocationParsers.NmeaAccumulator()
        var lastOpenError: String? = null
        while (started) {
            if (factoryCacheActive) {
                sleepQuietly(1_000L)
                continue
            }
            val path = nmeaPath()
            val file = File(path)
            if (!file.exists() || !file.canRead()) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastNmeaOpenLogElapsed >= UNREADABLE_LOG_INTERVAL_MS) {
                    lastNmeaOpenLogElapsed = now
                    Logx.i(
                        TAG,
                        "NMEA 桥不可读，等待重试",
                        "path" to path,
                        "exists" to file.exists(),
                        "canRead" to file.canRead(),
                    )
                }
                sleepQuietly(NMEA_REOPEN_MS)
                continue
            }
            var reader: BufferedReader? = null
            try {
                reader = BufferedReader(InputStreamReader(FileInputStream(file), Charsets.US_ASCII), 256)
                if (!nmeaOpenLogged) {
                    nmeaOpenLogged = true
                    Logx.i(TAG, "NMEA 桥已打开", "path" to path)
                }
                if (lastOpenError != null) {
                    Logx.i(TAG, "NMEA 桥重新打开成功", "path" to path)
                    lastOpenError = null
                }
                accumulator.reset()
                while (started) {
                    if (factoryCacheActive) break
                    val line = reader.readLine() ?: break
                    if (line.isEmpty() || line.length > 256) continue
                    val fix = accumulator.feed(line) ?: continue
                    onNmeaFix(ctx, fix)
                }
            } catch (t: Throwable) {
                val err = "${t.javaClass.simpleName}:${t.message ?: ""}"
                if (err != lastOpenError) {
                    lastOpenError = err
                    Logx.i(TAG, "NMEA 桥读取中断，稍后重试", "path" to path, "err" to err)
                }
            } finally {
                runCatching { reader?.close() }
            }
            sleepQuietly(NMEA_REOPEN_MS)
        }
    }

    private fun onNmeaFix(ctx: Context, fix: ParsedNmeaFix) {
        val nowElapsed = SystemClock.elapsedRealtime()
        lastNmeaFixElapsed = nowElapsed
        if (!nmeaFirstFixLogged) {
            nmeaFirstFixLogged = true
            Logx.i(
                TAG,
                "NMEA 获得有效定位",
                "lat" to fix.lat,
                "lon" to fix.lon,
                "accuracy" to fix.accuracyMeters,
                "satellites" to fix.satellites,
                "speedMps" to fix.speedMps,
                "bearing" to fix.bearingDeg,
            )
        }
        val moving = (fix.speedMps ?: 0f) >= 1.0f
        val minInterval = if (moving) NMEA_MIN_INTERVAL_MOVING_MS else NMEA_MIN_INTERVAL_IDLE_MS
        val lastElapsed = lastNmeaInjectElapsed
        if (lastElapsed != NEVER && nowElapsed - lastElapsed < minInterval) return
        if (injectFix(
                source = "nmea",
                lat = fix.lat,
                lon = fix.lon,
                accuracy = fix.accuracyMeters,
                timeMs = System.currentTimeMillis(),
                speedMps = fix.speedMps,
                bearingDeg = fix.bearingDeg,
                altitudeM = fix.altitudeMeters,
                sourceTimeMs = null,
            )
        ) {
            lastNmeaInjectElapsed = nowElapsed
        }
        if (nowElapsed - lastNmeaInjectLogElapsed >= 30_000L) {
            lastNmeaInjectLogElapsed = nowElapsed
            Logx.d(
                TAG,
                "NMEA 注入系统 gps",
                "lat" to fix.lat,
                "lon" to fix.lon,
                "speedMps" to fix.speedMps,
                "accuracy" to fix.accuracyMeters,
                "moving" to moving,
            )
        }
        // 高精度实时定位顺手刷新持久坐标，天气/下次启动兜底也能跟上车辆真实位置。
        if (fix.accuracyMeters <= 100f) {
            persistVerifiedFix(ctx, fix.lat, fix.lon)
        }
    }

    private fun persistVerifiedFix(ctx: Context, lat: Double, lon: Double) {
        val now = System.currentTimeMillis()
        val prefs = appPrefs ?: Prefs(ctx).also { appPrefs = it }
        val lastLat = prefs.weatherFixLat.toDouble()
        val lastLon = prefs.weatherFixLon.toDouble()
        val lastTime = prefs.weatherFixTime
        if (now - lastTime < 60_000L && NetaLocationParsers.isValidLatLon(lastLat, lastLon)) {
            return
        }
        runCatching {
            prefs.weatherFixLat = lat.toFloat()
            prefs.weatherFixLon = lon.toFloat()
            prefs.weatherFixTime = now
        }
    }

    // ------------------------------------------------------------------ 系统 gps 测试 Provider

    private fun ensureProvider(ctx: Context): LocationManager? {
        val lm = runCatching {
            ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull() ?: return null
        if (providerReady) return lm
        synchronized(injectLock) {
            if (providerReady) return lm
            if (!hasInstallPermission(ctx)) {
                if (!providerFailedLogged) {
                    providerFailedLogged = true
                    Logx.w(TAG, "缺少 INSTALL_LOCATION_PROVIDER，无法向系统 gps 注入原厂定位")
                }
                return null
            }
            val nowElapsed = SystemClock.elapsedRealtime()
            if (providerAttempted && nowElapsed - providerLastAttemptElapsed < 60_000L) return null
            if (!providerAttempted || nowElapsed - providerLastAttemptElapsed >= 60_000L) {
                providerAttempted = true
                providerLastAttemptElapsed = nowElapsed
                try {
                    lm.addTestProvider(
                        GPS,
                        false,
                        true,
                        false,
                        false,
                        true,
                        true,
                        true,
                        Criteria.POWER_HIGH,
                        Criteria.ACCURACY_FINE,
                    )
                    lm.setTestProviderEnabled(GPS, true)
                    providerReady = true
                    Logx.i(TAG, "系统 gps 测试 Provider 已就绪")
                } catch (t: Throwable) {
                    val hint = if (t is SecurityException) {
                        "需要一次性授权: adb shell appops set com.cardesk.netal android:mock_location allow"
                    } else {
                        "系统 gps provider 可能已存在或权限不足"
                    }
                    Logx.w(TAG, "注册系统 gps 测试 Provider 失败", t, "hint" to hint)
                }
            }
            if (!providerReady) return null
            return lm
        }
    }

    private fun injectFix(
        source: String,
        lat: Double,
        lon: Double,
        accuracy: Float,
        timeMs: Long,
        speedMps: Float? = null,
        bearingDeg: Float? = null,
        altitudeM: Double? = null,
        sourceTimeMs: Long? = null,
    ): Boolean {
        if (!NetaLocationParsers.isValidLatLon(lat, lon)) return false
        val ctx = app ?: return false
        synchronized(injectLock) {
            val lm = ensureProvider(ctx) ?: return false
            val nowElapsed = SystemClock.elapsedRealtime()
            val nowMs = System.currentTimeMillis()
            val effectiveTime = if (timeMs in (nowMs - 10 * 60 * 1000L)..(nowMs + 60_000L)) timeMs else nowMs
            val ageMs = (nowMs - effectiveTime).coerceAtLeast(0L)
            val location = Location(GPS).apply {
                latitude = lat
                longitude = lon
                this.accuracy = accuracy.coerceIn(1f, 10_000f)
                this.time = effectiveTime
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - ageMs * 1_000_000L
                if (altitudeM != null && altitudeM.isFinite()) altitude = altitudeM
                if (speedMps != null && speedMps.isFinite()) speed = speedMps.coerceAtLeast(0f)
                if (bearingDeg != null && bearingDeg.isFinite()) bearing = ((bearingDeg % 360f) + 360f) % 360f
                // 高德会参考卫星数与载噪比做“定位问题诊断”；测试 provider 默认不带 extras，
                // 这里补充合理 GNSS 状态，避免已经注入有效坐标仍被当成无星定位。
                extras = android.os.Bundle().apply {
                    putInt("satellites", 12)
                    putFloat("maxCn0", 44f)
                    putFloat("meanCn0", 34f)
                }
            }
            return try {
                lm.setTestProviderLocation(GPS, location)
                val sourceChanged = source != lastInjectSource
                val moved = if (lastInjectedLat.isFinite() && lastInjectedLon.isFinite()) {
                    distanceMeters(lastInjectedLat, lastInjectedLon, lat, lon)
                } else {
                    Double.MAX_VALUE
                }
                lastInjectElapsed = nowElapsed
                lastInjectSource = source
                lastInjectedLat = lat
                lastInjectedLon = lon
                if (sourceChanged || moved > 100.0) {
                    Logx.i(
                        TAG,
                        "定位来源切换",
                        "source" to source,
                        "lat" to lat,
                        "lon" to lon,
                        "accuracy" to accuracy,
                        "sourceAgeMs" to (sourceTimeMs?.let { nowMs - it } ?: 0L),
                    )
                }
                true
            } catch (t: Throwable) {
                Logx.dThrottled(TAG, "inject-fail-$source", 30_000L, "注入系统 gps 失败", "err" to t.message)
                false
            }
        }
    }

    private fun hasInstallPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.INSTALL_LOCATION_PROVIDER) == PackageManager.PERMISSION_GRANTED

    private fun nmeaPath(): String {
        val prop = runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val get = cls.getMethod("get", String::class.java)
            (get.invoke(null, "sys.gps.pts") as? String)?.trim().orEmpty()
        }.getOrDefault("")
        return prop.ifEmpty { "/dev/pts/0" }
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            // 停止时 interrupt：交给外层 while 判断退出
        }
    }

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
        return 2 * r * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    }
}
