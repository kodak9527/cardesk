package com.cardesk.launcher.core

/**
 * 纯 Kotlin 解析器：不依赖 Android，方便单测。
 *
 * 两层来源：
 * 1. 原厂 HMI `locationInfoStorage.xml` 中的最近融合定位（常见为 float/long 或 JSON 字符串）；
 * 2. 车机 gpsinfo 桥接的 NMEA（GGA/RMC）。
 */

internal data class ParsedFactoryLocation(
    val lat: Double,
    val lon: Double,
    val accuracyMeters: Float?,
    val timeMs: Long?,
    val key: String,
)

internal data class ParsedNmeaFix(
    val lat: Double,
    val lon: Double,
    val accuracyMeters: Float,
    val altitudeMeters: Double?,
    val speedMps: Float?,
    val bearingDeg: Float?,
    val satellites: Int?,
)

internal object NetaLocationParsers {

    fun isValidLatLon(lat: Double, lon: Double): Boolean {
        if (lat.isNaN() || lon.isNaN() || lat.isInfinite() || lon.isInfinite()) return false
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return false
        return !(lat == 0.0 && lon == 0.0)
    }

    // ------------------------------------------------------------------ NMEA

    class NmeaAccumulator {
        var lastHdop: Float? = null
        var lastAltitude: Double? = null
        private var lastRmcSpeedMps: Float? = null
        private var lastRmcBearing: Float? = null

        fun reset() {
            lastHdop = null
            lastAltitude = null
            lastRmcSpeedMps = null
            lastRmcBearing = null
        }

        /** 喂入一整行 NMEA；只有有效定位（GGA quality>=1 / RMC status=A）才返回结果。 */
        fun feed(rawLine: String): ParsedNmeaFix? {
            val line = rawLine.trim()
            if (line.length < 7 || !line.startsWith("$")) return null
            if (!verifyChecksum(line)) return null
            val star = line.indexOf('*')
            val body = line.substring(1, if (star > 0) star else line.length)
            if (body.length < 5) return null
            val type = body.substring(2, 5)
            val f = body.split(',')
            return when (type) {
                "GGA" -> parseGga(f)
                "RMC" -> parseRmc(f)
                else -> null
            }
        }

        private fun parseGga(f: List<String>): ParsedNmeaFix? {
            if (f.size < 10) return null
            val quality = f[6].toIntOrNull() ?: 0
            if (quality < 1) return null
            val lat = parseCoord(f[2], f[3]) ?: return null
            val lon = parseCoord(f[4], f[5]) ?: return null
            if (!isValidLatLon(lat, lon)) return null
            val hdop = f[8].toFloatOrNull()
            lastHdop = hdop
            val alt = f[9].toDoubleOrNull()
            lastAltitude = alt
            val satellites = f[7].toIntOrNull()
            val acc = if (hdop != null && hdop > 0f) (hdop * 4f).coerceIn(3f, 100f) else 15f
            return ParsedNmeaFix(
                lat = lat,
                lon = lon,
                accuracyMeters = acc,
                altitudeMeters = alt,
                speedMps = lastRmcSpeedMps,
                bearingDeg = lastRmcBearing,
                satellites = satellites,
            )
        }

        private fun parseRmc(f: List<String>): ParsedNmeaFix? {
            if (f.size < 9) return null
            if (!f[2].equals("A", ignoreCase = true)) return null
            val lat = parseCoord(f[3], f[4]) ?: return null
            val lon = parseCoord(f[5], f[6]) ?: return null
            if (!isValidLatLon(lat, lon)) return null
            val knots = f[7].toFloatOrNull()
            val course = f[8].toFloatOrNull()
            if (knots != null && knots >= 0f) lastRmcSpeedMps = knots * 0.514444f
            if (course != null && course.isFinite()) {
                lastRmcBearing = ((course % 360f) + 360f) % 360f
            }
            val hdop = lastHdop
            val acc = if (hdop != null && hdop > 0f) (hdop * 4f).coerceIn(3f, 100f) else 15f
            return ParsedNmeaFix(
                lat = lat,
                lon = lon,
                accuracyMeters = acc,
                altitudeMeters = lastAltitude,
                speedMps = lastRmcSpeedMps,
                bearingDeg = lastRmcBearing,
                satellites = null,
            )
        }
    }

    private fun verifyChecksum(line: String): Boolean {
        val star = line.lastIndexOf('*')
        if (star < 1 || star + 2 >= line.length) return false
        val hex = line.substring(star + 1, star + 3)
        var expected = 0
        for (i in 1 until star) expected = expected xor line[i].code
        val actual = hex.toIntOrNull(16) ?: return false
        return expected == actual
    }

    private fun parseCoord(raw: String, hemi: String): Double? {
        if (raw.isEmpty() || hemi.isEmpty()) return null
        val dot = raw.indexOf('.')
        val degLen = if (dot >= 0) dot - 2 else raw.length - 2
        if (degLen <= 0 || degLen >= raw.length) return null
        val deg = raw.substring(0, degLen).toDoubleOrNull() ?: return null
        val min = raw.substring(degLen).toDoubleOrNull() ?: return null
        if (min < 0.0 || min >= 60.0) return null
        var v = deg + min / 60.0
        val h = hemi.trim()[0].uppercaseChar()
        if (h != 'N' && h != 'S' && h != 'E' && h != 'W') return null
        if (h == 'S' || h == 'W') v = -v
        return v
    }

    // ------------------------------------------------------------------ 原厂缓存 XML

    private data class Candidate(
        val lat: Double,
        val lon: Double,
        val accuracy: Float?,
        val timeMs: Long?,
        val key: String,
        val score: Int,
    )

    fun parseFactoryXml(
        xml: String,
        fileModifiedMs: Long,
        hintLat: Double? = null,
        hintLon: Double? = null,
    ): ParsedFactoryLocation? {
        if (xml.isBlank()) return null
        val decoded = unescapeXml(xml)
        val candidates = ArrayList<Candidate>()
        collectJsonCandidates(decoded, fileModifiedMs, candidates)
        collectKeyValueCandidates(decoded, fileModifiedMs, candidates)
        if (candidates.isEmpty()) return null
        val best = candidates.maxWithOrNull(compareBy<Candidate> { it.score }
            .thenBy { c ->
                if (hintLat != null && hintLon != null && isValidLatLon(hintLat, hintLon)) {
                    -distanceMeters(hintLat, hintLon, c.lat, c.lon)
                } else {
                    0.0
                }
            }
            .thenBy { it.timeMs ?: 0L }) ?: return null
        return ParsedFactoryLocation(
            lat = best.lat,
            lon = best.lon,
            accuracyMeters = best.accuracy,
            timeMs = best.timeMs,
            key = best.key,
        )
    }

    private fun collectJsonCandidates(
        decoded: String,
        fileModifiedMs: Long,
        out: MutableList<Candidate>,
    ) {
        val objectRegex = Regex("\\{[^{}]{0,2000}\\}")
        for (m in objectRegex.findAll(decoded)) {
            val obj = m.value
            val latM = Regex("\"(?:lat|latitude)\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(obj) ?: continue
            val lonM = Regex("\"(?:lon|lng|longitude)\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(obj) ?: continue
            val lat = latM.groupValues[1].toDoubleOrNull() ?: continue
            val lon = lonM.groupValues[1].toDoubleOrNull() ?: continue
            if (!isValidLatLon(lat, lon)) continue
            val ctx = obj.lowercase()
            var score = 80
            if (Regex("\"(?:lat|lon|lng|latitude|longitude|current_lat|current_lon|last_lat|last_lon)\"\\s*:").containsMatchIn(obj)) {
                score += 10
            }
            if (listOf("home", "work", "company", "poi", "start", "end", "from", "to", "history", "dest").any { ctx.contains("\"$it") }) {
                score -= 35
            }
            val acc = Regex("\"(?:accuracy|acc|hacc)\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(obj)
                ?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f && it <= 5000f }
            val timeRaw = Regex("\"(?:time|timestamp|update_?time|location_?time|time_?stamp)\"\\s*:\\s*(\\d{10,16})")
                .find(obj)?.groupValues?.get(1)?.toLongOrNull()
            out.add(Candidate(lat, lon, acc, normalizeTime(timeRaw, fileModifiedMs), "json:lat/lon", score))
        }
    }

    private fun collectKeyValueCandidates(
        decoded: String,
        fileModifiedMs: Long,
        out: MutableList<Candidate>,
    ) {
        val map = LinkedHashMap<String, String>()
        val entryRegex = Regex("<(?:string|float|double|int|long)\\s+name=\"([^\"]+)\"(?:\\s+value=\"([^\"]*)\")?\\s*(?:/>|>([^<]*)</)")
        for (m in entryRegex.findAll(decoded)) {
            val key = m.groupValues[1]
            val value = if (m.groupValues[2].isNotEmpty()) m.groupValues[2] else m.groupValues[3]
            map[key] = value
        }
        if (map.isEmpty()) return
        val latEntries = ArrayList<Pair<String, Double>>()
        val lonEntries = ArrayList<Pair<String, Double>>()
        for ((k, v) in map) {
            val norm = normalizeKey(k)
            val value = v.trim().toDoubleOrNull() ?: continue
            if (!value.isFinite()) continue
            if (isLatKey(norm)) latEntries.add(k to value)
            if (isLonKey(norm)) lonEntries.add(k to value)
        }
        if (latEntries.isEmpty() || lonEntries.isEmpty()) return
        val accuracy = map.entries.firstOrNull { isAccuracyKey(normalizeKey(it.key)) }
            ?.value?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f && it <= 5000f }
        val timeRaw = map.entries.firstOrNull { isTimeKey(normalizeKey(it.key)) }
            ?.value?.trim()?.toDoubleOrNull()?.toLong()
        val timeMs = normalizeTime(timeRaw, fileModifiedMs)
        for ((latKey, lat) in latEntries) {
            for ((lonKey, lon) in lonEntries) {
                if (!isValidLatLon(lat, lon)) continue
                val latNorm = normalizeKey(latKey)
                val lonNorm = normalizeKey(lonKey)
                val latPrefix = latNorm.removeSuffix("latitude").removeSuffix("lat").trimEnd('_')
                val lonPrefix = lonNorm.removeSuffix("longitude").removeSuffix("lng").removeSuffix("lon").trimEnd('_')
                var score = 55
                if (latPrefix == lonPrefix) score += 25
                if (latNorm in setOf("lat", "latitude", "current_lat", "last_lat", "location_lat", "loc_lat") ||
                    lonNorm in setOf("lon", "lng", "longitude", "current_lon", "current_lng", "last_lon", "last_lng", "location_lon", "loc_lon")
                ) score += 20
                val combined = latNorm + "_" + lonNorm
                if (listOf("home", "work", "company", "poi", "start", "end", "from", "to", "history", "dest", "geocode", "reverse", "city").any { combined.contains(it) }) {
                    score -= 35
                }
                out.add(Candidate(lat, lon, accuracy, timeMs, "$latKey/$lonKey", score))
            }
        }
    }

    private fun normalizeKey(key: String): String =
        key.lowercase().replace('-', '_').replace(' ', '_').trim('_')

    private fun isLatKey(k: String): Boolean =
        k == "lat" || k == "latitude" || k.endsWith("_lat") || k.endsWith("latitude") || k.contains("latitude")

    private fun isLonKey(k: String): Boolean =
        k == "lon" || k == "lng" || k == "longitude" || k.endsWith("_lon") || k.endsWith("_lng") ||
            k.endsWith("longitude") || k.contains("longitude")

    private fun isAccuracyKey(k: String): Boolean =
        k == "accuracy" || k == "acc" || k == "hacc" || k.endsWith("_accuracy") || k.endsWith("_acc") ||
            k == "radius" || k == "location_accuracy"

    private fun isTimeKey(k: String): Boolean =
        (k.contains("time") || k == "timestamp" || k == "updated_at") &&
            !k.contains("timezone") && !k.contains("time_zone")

    private fun normalizeTime(raw: Long?, fileModifiedMs: Long): Long {
        val t = raw ?: return fileModifiedMs.coerceAtLeast(0L)
        if (t <= 0L) return fileModifiedMs.coerceAtLeast(0L)
        val ms = when {
            t < 10_000_000_000L -> t * 1000L
            else -> t
        }
        return if (ms in 946_684_800_000L..4_102_444_800_000L) ms else fileModifiedMs.coerceAtLeast(0L)
    }

    private fun unescapeXml(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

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
