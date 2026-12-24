package com.cardesk.launcher.ui.pages

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.cardesk.launcher.core.CarModels
import com.cardesk.launcher.core.CarStatus
import com.cardesk.launcher.core.Glass
import com.cardesk.launcher.core.Palette
import com.cardesk.launcher.core.Palettes
import com.cardesk.launcher.core.Shape
import com.cardesk.launcher.core.VehicleStats
import com.cardesk.launcher.core.car3d.Car3dAssets
import com.cardesk.launcher.core.car3d.Car3dPainter
import com.cardesk.launcher.core.car3d.Car3dSettings
import com.cardesk.launcher.core.car3d.CarPose
import com.cardesk.launcher.core.log.LogTags
import com.cardesk.launcher.core.log.Logx
import com.cardesk.launcher.core.nav.AmapTrafficLight
import com.cardesk.launcher.core.nav.DesktopGuide
import com.cardesk.launcher.vehicle.NetaAssist
import com.cardesk.launcher.vehicle.VehicleInfo
import com.cardesk.launcher.ui.Ui
import java.util.Locale
import kotlin.math.abs

object IdealHomePrefs {
    const val LEFT_ASSIST = "ideal_left_assist"
    const val LEFT_CAR = "ideal_left_car"
    const val LEFT_CONTROLS = "ideal_left_controls"
    const val LEFT_MUSIC = "ideal_left_music"
    const val RIGHT_WEATHER = "ideal_right_weather"
    const val RIGHT_RANGE = "ideal_right_range"
    const val RIGHT_TRIP = "ideal_right_trip"
    const val RIGHT_STATUS = "ideal_right_status"
    const val SWAP_SIDES = "ideal_swap_sides"
}

private object IdealStyle {
    val bgDark = 0xC2121923.toInt()
    val bgDark2 = 0xD4161E2B.toInt()
    val stroke = 0x2EFFFFFF
    val strokeStrong = 0x4DFFFFFF
    val text = 0xFFF3F7FA.toInt()
    val dim = 0xA8C2CDD8.toInt()
    val faint = 0x668B98A8.toInt()
    val accent = 0xFF5AD8C8.toInt()
    val accent2 = 0xFF6EB7FF.toInt()
    val ok = 0xFF56D68B.toInt()
    val warn = 0xFFFFB454.toInt()
    val danger = 0xFFFF6B6B.toInt()
    val radius = 30f

    fun card(canvas: Canvas, rect: RectF, strong: Boolean = false) {
        Glass.card(
            canvas, rect, radius,
            fill = if (strong) bgDark2 else bgDark,
            shadow = true, sheen = true, stroke = stroke,
        )
        val save = canvas.save()
        val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        canvas.clipPath(clip)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(
            rect.left + rect.width() * 0.18f, rect.top + rect.height() * 0.05f,
            rect.width() * 0.85f,
            intArrayOf(0x305AD8C8, 0x125AD8C8, 0x00000000),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRect(rect, p)
        p.shader = RadialGradient(
            rect.right, rect.bottom, rect.width() * 0.8f,
            intArrayOf(0x246EB7FF, 0x0A6EB7FF, 0x00000000),
            floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRect(rect, p)
        p.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0x99FFFFFF.toInt(), 0x22FFFFFF, 0x0DFFFFFF, 0x336EB7FF),
            floatArrayOf(0f, 0.35f, 0.72f, 1f), Shader.TileMode.CLAMP,
        )
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.5f
        canvas.drawRoundRect(
            RectF(rect.left + 0.75f, rect.top + 0.75f, rect.right - 0.75f, rect.bottom - 0.75f),
            radius - 0.75f, radius - 0.75f, p,
        )
        canvas.restoreToCount(save)
    }
}

abstract class IdealBaseCard(context: Context) : View(context) {
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    protected val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
    }
    protected val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
    }
    protected val hits = LinkedHashMap<String, RectF>()
    private var downKey: String? = null
    var palette: Palette = Palettes.night

    protected fun hit(key: String, l: Float, t: Float, r: Float, b: Float) {
        hits[key] = RectF(l, t, r, b)
    }

    protected fun pill(canvas: Canvas, r: RectF, color: Int, alpha: Int = 0x1E) {
        fill.color = (color and 0x00FFFFFF) or (alpha shl 24)
        canvas.drawRoundRect(r, r.height() / 2f, r.height() / 2f, fill)
    }

    abstract fun onCardTap(key: String)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val k = hits.entries.firstOrNull { it.value.contains(event.x, event.y) }?.key
                downKey = k
                if (k != null) {
                    isPressed = true
                    invalidate()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                val k = downKey
                downKey = null
                isPressed = false
                invalidate()
                if (k != null) onCardTap(k)
                return k != null
            }
            MotionEvent.ACTION_CANCEL -> {
                downKey = null
                isPressed = false
                invalidate()
                return true
            }
        }
        return true
    }
}

private fun NetaAssist?.primaryText(): String {
    val a = this ?: return "辅助驾驶待机"
    if (!a.hasAny) return "辅助驾驶待机"
    val nnp = NetaAssist.nnpStateLabel(a.nnpState)
    if (!nnp.isNullOrBlank() && (a.nnpState ?: 0) != 0) return "NNP · $nnp"
    if (a.pilotOn == true || (a.pilotState ?: 0) != 0) {
        return "LCC · ${NetaAssist.pilotStateLabel(a.pilotState) ?: if (a.pilotOn == true) "开启" else "待机"}"
    }
    if (a.accOn == true || (a.accState ?: 0) != 0) {
        return "ACC · ${NetaAssist.accStateLabel(a.accState) ?: if (a.accOn == true) "开启" else "待机"}"
    }
    return "辅助驾驶待机"
}

private fun NetaAssist?.bitsText(): String {
    val a = this ?: return "设定 --  ·  车距 --  ·  限速 --"
    val speed = a.accSpeedSet?.let { "设定 $it km/h" } ?: "设定 --"
    val dist = NetaAssist.accDistanceLabel(a.accDistanceSet)?.let { "车距 $it" } ?: "车距 --"
    val limit = NetaAssist.tsrSpeedLimit(a.tsrSpeedSign)?.let { "限速 $it" } ?: "限速 --"
    val extra = listOfNotNull(
        if (a.lcaOn == true) "LCA" else null,
        if (a.alcOn == true) "ALC" else null,
    )
    return (listOf(speed, dist, limit) + extra).joinToString("  ·  ")
}

class IdealLeftCard(context: Context) : IdealBaseCard(context) {
    var info: VehicleInfo? = null
        set(v) { field = v; invalidate() }
    var carModel: String = CarModels.MODEL_03
        set(v) {
            val next = CarModels.normalize(v)
            if (field == next) return
            field = next
            invalidate()
        }
    var showAssist = true
    var showCar = true
    var showControls = true
    var showMusic = true
    var trackTitle: String = "暂无播放"
        set(v) { if (field != v) { field = v; invalidate() } }
    var trackArtist: String = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var playing: Boolean = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var artwork: Bitmap? = null
        set(v) { if (field !== v) { field = v; invalidate() } }

    var onAssist: (() -> Unit)? = null
    var onOpenVehicle: (() -> Unit)? = null
    var onOpenClimate: (() -> Unit)? = null
    var onOpen360: (() -> Unit)? = null
    var onEditCards: (() -> Unit)? = null
    var onPlayToggle: (() -> Unit)? = null
    var onPrev: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null

    private val car3d = Car3dPainter.Scene(this)

    private fun d(i: Int) = i.toFloat()

    override fun onCardTap(key: String) {
        when (key) {
            "assist" -> onAssist?.invoke()
            "climate" -> onOpenClimate?.invoke()
            "vehicle" -> onOpenVehicle?.invoke()
            "cam360" -> onOpen360?.invoke()
            "edit" -> onEditCards?.invoke()
            "prev" -> onPrev?.invoke()
            "play" -> onPlayToggle?.invoke()
            "next" -> onNext?.invoke()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        hits.clear()
        val pad = d(26)
        IdealStyle.card(canvas, RectF(0f, 0f, w, h))
        var y = pad + d(4)
        val i = info

        // 顶部标题 + 驾驶模式
        text.typeface = Typeface.DEFAULT
        text.textAlign = Paint.Align.LEFT
        text.textSize = d(19)
        text.color = IdealStyle.dim
        canvas.drawText("智能驾驶", pad, y + d(20), text)
        val mode = i?.driveModeLabel ?: "待命"
        text.textSize = d(15)
        val modeText = "驾驶模式 · $mode"
        val mw = text.measureText(modeText) + d(28)
        val mr = RectF(w - pad - mw, y, w - pad, y + d(34))
        pill(canvas, mr, IdealStyle.accent, 0x26)
        text.color = IdealStyle.accent
        canvas.drawText(modeText, mr.left + d(14), mr.centerY() + d(5), text)

        if (showAssist) {
            y += d(52)
            hit("assist", pad, y - d(8), w - pad, y + d(76))
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text.textSize = d(33)
            text.color = IdealStyle.text
            canvas.drawText(fitText((i?.netaAssist).primaryText(), w - pad * 2f), pad, y + d(30), text)
            text.typeface = Typeface.DEFAULT
            text.textSize = d(15)
            text.color = IdealStyle.dim
            canvas.drawText(fitText((i?.netaAssist).bitsText(), w - pad * 2f), pad, y + d(62), text)
            y += d(82)
        }

        // 车模 / 车辆状态区
        val controlsH = if (showControls) d(64) else 0f
        val musicH = if (showMusic) d(86) else 0f
        val carBottom = h - pad - controlsH - musicH - d(8)
        if (showCar && carBottom > y + d(80)) {
            val carArea = RectF(pad, y, w - pad, carBottom)
            // 挡位大字
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text.textSize = d(44)
            text.color = IdealStyle.text
            canvas.drawText(i?.gear ?: "P", pad + d(4), y + d(48), text)
            text.typeface = Typeface.DEFAULT
            text.textSize = d(13)
            text.color = IdealStyle.faint
            canvas.drawText("挡位", pad + d(6), y + d(68), text)
            val box = RectF(carArea.left + d(40), carArea.top + d(6), carArea.right - d(6), carArea.bottom)
            drawCar(canvas, box, i)
            hit("vehicle", carArea.left, carArea.top, carArea.right, carArea.bottom)
            y = carBottom
        }

        if (showControls) {
            y = h - pad - musicH - controlsH
            val gap = d(10)
            val bw = (w - pad * 2f - gap * 3f) / 4f
            val labels = listOf(
                "climate" to "空调",
                "vehicle" to "车况",
                "cam360" to "360",
                "edit" to "编辑",
            )
            labels.forEachIndexed { idx, (key, label) ->
                val l = pad + idx * (bw + gap)
                val r = RectF(l, y, l + bw, y + d(46))
                hit(key, l, y, l + bw, y + d(50))
                pill(canvas, r, IdealStyle.text, 0x14)
                stroke.color = IdealStyle.stroke
                stroke.strokeWidth = 1.2f
                canvas.drawRoundRect(r, r.height() / 2f, r.height() / 2f, stroke)
                text.textAlign = Paint.Align.CENTER
                text.textSize = d(16)
                text.color = IdealStyle.text
                canvas.drawText(label, r.centerX(), r.centerY() + d(6), text)
            }
            text.textAlign = Paint.Align.LEFT
        }

        if (showMusic) {
            val r = RectF(pad, h - pad - d(74), w - pad, h - pad)
            pill(canvas, r, IdealStyle.bgDark2, 0xB8)
            stroke.color = IdealStyle.stroke
            stroke.strokeWidth = 1.1f
            canvas.drawRoundRect(r, d(20), d(20), stroke)
            val art = RectF(r.left + d(10), r.top + d(10), r.left + d(64), r.bottom - d(10))
            if (artwork != null) {
                canvas.save()
                val clip = Path().apply { addRoundRect(art, d(14), d(14), Path.Direction.CW) }
                canvas.clipPath(clip)
                canvas.drawBitmap(artwork!!, null, art, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            } else {
                fill.color = 0x22FFFFFF
                canvas.drawRoundRect(art, d(14), d(14), fill)
                text.textAlign = Paint.Align.CENTER
                text.textSize = d(25)
                text.color = IdealStyle.dim
                canvas.drawText("♪", art.centerX(), art.centerY() + d(9), text)
                text.textAlign = Paint.Align.LEFT
            }
            val tx = art.right + d(12)
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text.textSize = d(17)
            text.color = IdealStyle.text
            canvas.drawText(fitText(trackTitle, r.right - tx - d(96)), tx, r.top + d(31), text)
            text.typeface = Typeface.DEFAULT
            text.textSize = d(13)
            text.color = IdealStyle.dim
            canvas.drawText(fitText(trackArtist, r.right - tx - d(96)), tx, r.top + d(52), text)
            val btnY = r.centerY()
            val prevCx = r.right - d(98)
            val playCx = r.right - d(62)
            val nextCx = r.right - d(26)
            hit("prev", prevCx - d(18), r.top + d(8), prevCx + d(18), r.bottom - d(8))
            hit("play", playCx - d(20), r.top + d(4), playCx + d(20), r.bottom - d(4))
            hit("next", nextCx - d(18), r.top + d(8), nextCx + d(18), r.bottom - d(8))
            text.textAlign = Paint.Align.CENTER
            text.textSize = d(22)
            text.color = IdealStyle.dim
            canvas.drawText("‹", prevCx, btnY + d(8), text)
            canvas.drawText("›", nextCx, btnY + d(8), text)
            fill.color = IdealStyle.accent
            canvas.drawCircle(playCx, btnY, d(17), fill)
            fill.color = 0xFF0E141C.toInt()
            val tri = Path().apply {
                if (playing) {
                    addRect(RectF(playCx - d(5), btnY - d(7), playCx - d(1), btnY + d(7)), Path.Direction.CW)
                    addRect(RectF(playCx + d(1), btnY - d(7), playCx + d(5), btnY + d(7)), Path.Direction.CW)
                } else {
                    moveTo(playCx - d(4), btnY - d(7)); lineTo(playCx + d(7), btnY); lineTo(playCx - d(4), btnY + d(7)); close()
                }
            }
            canvas.drawPath(tri, fill)
            text.textAlign = Paint.Align.LEFT
        }
    }

    private fun drawCar(canvas: Canvas, area: RectF, info: VehicleInfo?) {
        if (area.width() <= 0 || area.height() <= 0) return
        val assetDir = CarModels.assetDir(carModel)
        val dir = if (Car3dSettings.enabled) assetDir else null
        val topDown = Car3dAssets.topDownOnly(context, assetDir)
        val viewName = if (topDown) Car3dAssets.VIEW_CARDTOP else Car3dSettings.cardView
        val pose = CarPose.of(info?.doorsClosed, info?.windowsOpen, info?.hoodClosed, info?.trunkClosed)
        val painted = runCatching {
            car3d.setPose(context, dir, pose, rich = true, view = viewName)
            val slot = Car3dAssets.slotOf(context, dir, Car3dAssets.usedView(context, dir, viewName))
            val fit = if (slot != null && slot.second > 0) fitIn(area, slot.first.toFloat() / slot.second, 0.86f) else area
            car3d.paint(canvas, context, viewName, fit, fit = false)
        }.getOrDefault(false)
        if (painted) return
        // 兜底：自绘俯视车模
        val cx = area.centerX()
        val cy = area.centerY()
        val bw = area.width() * 0.42f
        val bh = area.height() * 0.78f
        fill.color = 0x33000000
        canvas.drawOval(RectF(cx - bw * 0.58f, cy + bh * 0.28f, cx + bw * 0.58f, cy + bh * 0.52f), fill)
        fill.shader = LinearGradient(cx, cy - bh / 2, cx, cy + bh / 2, 0xFFEDF2F6.toInt(), 0xFFB9C5D0.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2), bw * 0.28f, bw * 0.28f, fill)
        fill.shader = null
        fill.color = 0xFF26313D.toInt()
        canvas.drawRoundRect(RectF(cx - bw * 0.34f, cy - bh * 0.30f, cx + bw * 0.34f, cy - bh * 0.02f), bw * 0.1f, bw * 0.1f, fill)
        canvas.drawRoundRect(RectF(cx - bw * 0.32f, cy + bh * 0.07f, cx + bw * 0.32f, cy + bh * 0.29f), bw * 0.1f, bw * 0.1f, fill)
        fill.color = 0xFF1A2028.toInt()
        for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) {
            canvas.drawRoundRect(
                RectF(cx + sx * bw * 0.49f - bw * 0.07f, cy + sy * bh * 0.26f - bh * 0.08f,
                    cx + sx * bw * 0.49f + bw * 0.07f, cy + sy * bh * 0.26f + bh * 0.08f),
                bw * 0.05f, bw * 0.05f, fill,
            )
        }
        fill.color = IdealStyle.accent
        canvas.drawRoundRect(RectF(cx - bw * 0.2f, cy - bh * 0.46f, cx - bw * 0.06f, cy - bh * 0.42f), bw * 0.02f, bw * 0.02f, fill)
        canvas.drawRoundRect(RectF(cx + bw * 0.06f, cy - bh * 0.46f, cx + bw * 0.2f, cy - bh * 0.42f), bw * 0.02f, bw * 0.02f, fill)
    }

    private fun fitIn(area: RectF, aspect: Float, scale: Float): RectF {
        val maxW = area.width() * scale
        val maxH = area.height() * scale
        var w = maxW
        var h = w / aspect
        if (h > maxH) { h = maxH; w = h * aspect }
        return RectF(area.centerX() - w / 2f, area.centerY() - h / 2f, area.centerX() + w / 2f, area.centerY() + h / 2f)
    }

    private fun fitText(s: String, maxWidth: Float): String {
        if (text.measureText(s) <= maxWidth) return s
        var end = s.length
        while (end > 1 && text.measureText(s.substring(0, end) + "…") > maxWidth) end--
        return s.substring(0, end) + "…"
    }
}

class IdealRightCard(context: Context) : IdealBaseCard(context) {
    var info: VehicleInfo? = null
        set(v) { field = v; invalidate() }
    var city: String = ""
    var sky: String = ""
    var temp: Int? = null
    var clockText: String = "--:--"
    var dateText: String = ""
    var showWeather = true
    var showRange = true
    var showTrip = true
    var showStatus = true
    var onOpenVehicle: (() -> Unit)? = null
    var onOpenClimate: (() -> Unit)? = null
    var onEditCards: (() -> Unit)? = null

    private fun d(i: Int) = i.toFloat()

    override fun onCardTap(key: String) {
        when (key) {
            "vehicle" -> onOpenVehicle?.invoke()
            "climate" -> onOpenClimate?.invoke()
            "edit" -> onEditCards?.invoke()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        hits.clear()
        val pad = d(26)
        IdealStyle.card(canvas, RectF(0f, 0f, w, h))
        val i = info
        var y = pad

        if (showWeather) {
            text.textAlign = Paint.Align.LEFT
            text.typeface = Typeface.DEFAULT
            text.textSize = d(16)
            text.color = IdealStyle.dim
            val loc = listOf(city.ifBlank { "定位中" }, sky).filter { it.isNotBlank() }.joinToString(" · ")
            canvas.drawText(loc, pad, y + d(17), text)
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text.textSize = d(62)
            text.color = IdealStyle.text
            canvas.drawText(clockText, pad - d(2), y + d(84), text)
            text.typeface = Typeface.DEFAULT
            text.textSize = d(15)
            text.color = IdealStyle.dim
            canvas.drawText(dateText, pad, y + d(114), text)
            val t = temp
            text.textAlign = Paint.Align.RIGHT
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text.textSize = d(40)
            text.color = IdealStyle.accent
            canvas.drawText(t?.let { "$it°" } ?: "--°", w - pad, y + d(62), text)
            text.typeface = Typeface.DEFAULT
            text.textSize = d(14)
            text.color = IdealStyle.dim
            canvas.drawText(sky.ifBlank { "天气" }, w - pad, y + d(88), text)
            text.textAlign = Paint.Align.LEFT
            y += d(138)
        }

        if (showRange) {
            sectionTitle(canvas, "续航", pad, y, w)
            y += d(28)
            val e = i?.netaEnergy
            val ev = e?.electricKm ?: i?.rangeKm?.takeIf { it >= 0 }
            val fuel = e?.fuelKm
            val evPct = e?.batteryPct
            val fuelPct = e?.fuelPct ?: i?.fuelPercent
            rangeRow(canvas, pad, y, w, "纯电续航", ev?.let { "$it km" } ?: "--", evPct, IdealStyle.accent)
            y += d(54)
            rangeRow(canvas, pad, y, w, "燃油续航", fuel?.let { "$it km" } ?: "--", fuelPct, IdealStyle.accent2)
            y += d(48)
        }

        if (showTrip) {
            sectionTitle(canvas, "自启动行程", pad, y, w)
            y += d(28)
            val tripKm = VehicleStats.formatTripDistanceKm(i?.tripKm)
            val tripTime = VehicleStats.formatTripDuration(i?.tripDurationMs)
            val avg = i?.avgFuelConsumption?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1f L/100km", it) } ?: "--"
            val colW = (w - pad * 2f) / 3f
            val values = listOf("里程" to tripKm, "时长" to tripTime, "平均油耗" to avg)
            values.forEachIndexed { idx, (label, value) ->
                val l = pad + idx * colW
                text.textAlign = Paint.Align.LEFT
                text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                text.textSize = d(19)
                text.color = IdealStyle.text
                canvas.drawText(fitText(value, colW - d(6)), l, y + d(19), text)
                text.typeface = Typeface.DEFAULT
                text.textSize = d(12)
                text.color = IdealStyle.faint
                canvas.drawText(label, l, y + d(37), text)
            }
            y += d(58)
        }

        if (showStatus) {
            sectionTitle(canvas, "车辆状态", pad, y, w)
            y += d(26)
            val tires = i?.tires
            val names = arrayOf("左前", "右前", "左后", "右后")
            val cellW = (w - pad * 2f) / 4f
            for (idx in 0 until 4) {
                val t = tires?.getOrNull(idx)?.takeIf { it.isFinite() && it > 0f }
                val l = pad + idx * cellW
                text.textAlign = Paint.Align.LEFT
                text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                text.textSize = d(17)
                text.color = IdealStyle.text
                canvas.drawText(t?.let { "${Math.round(it)}" } ?: "--", l, y + d(18), text)
                text.typeface = Typeface.DEFAULT
                text.textSize = d(11)
                text.color = IdealStyle.faint
                canvas.drawText("${names[idx]} kPa", l, y + d(34), text)
            }
            y += d(48)
            val items = CarStatus.items(i?.doorsClosed, i?.windowsOpen, i?.hoodClosed, i?.trunkClosed)
            val openCount = items.count { it.open == true }
            val doorsText = if (items.isEmpty()) "车门/车窗 --" else if (openCount == 0) "车门、车窗、后备箱已关闭" else "有 $openCount 项未关闭：${items.filter { it.open == true }.take(2).joinToString("、") { it.label }}"
            text.textAlign = Paint.Align.LEFT
            text.textSize = d(14)
            text.color = if (openCount == 0) IdealStyle.ok else IdealStyle.warn
            canvas.drawText(fitText(doorsText, w - pad * 2f), pad, y + d(14), text)
            y += d(40)
        }

        // 底部操作
        val btnY = h - pad - d(44)
        val gap = d(10)
        val bw = (w - pad * 2f - gap * 2f) / 3f
        listOf("vehicle" to "车辆详情", "climate" to "空调", "edit" to "编辑卡片").forEachIndexed { idx, (key, label) ->
            val l = pad + idx * (bw + gap)
            val r = RectF(l, btnY, l + bw, btnY + d(44))
            hit(key, l, btnY, l + bw, btnY + d(48))
            pill(canvas, r, IdealStyle.accent, if (idx == 2) 0x2A else 0x16)
            text.textAlign = Paint.Align.CENTER
            text.typeface = Typeface.DEFAULT
            text.textSize = d(15)
            text.color = if (idx == 2) IdealStyle.accent else IdealStyle.text
            canvas.drawText(label, r.centerX(), r.centerY() + d(5), text)
        }
        text.textAlign = Paint.Align.LEFT
    }

    private fun sectionTitle(canvas: Canvas, label: String, x: Float, y: Float, w: Float) {
        text.textAlign = Paint.Align.LEFT
        text.typeface = Typeface.DEFAULT
        text.textSize = d(14)
        text.color = IdealStyle.faint
        canvas.drawText(label, x, y + d(14), text)
        stroke.color = IdealStyle.stroke
        stroke.strokeWidth = 1f
        canvas.drawLine(x + text.measureText(label) + d(10), y + d(9), x + w - 52f, y + d(9), stroke)
    }

    private fun rangeRow(canvas: Canvas, x: Float, y: Float, w: Float, label: String, value: String, pct: Int?, color: Int) {
        text.textAlign = Paint.Align.LEFT
        text.typeface = Typeface.DEFAULT
        text.textSize = d(15)
        text.color = IdealStyle.dim
        canvas.drawText(label, x, y + d(16), text)
        text.textAlign = Paint.Align.RIGHT
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        text.textSize = d(19)
        text.color = IdealStyle.text
        canvas.drawText(value, x + w, y + d(17), text)
        val bar = RectF(x, y + d(26), x + w, y + d(33))
        fill.color = 0x1FFFFFFF
        canvas.drawRoundRect(bar, bar.height() / 2f, bar.height() / 2f, fill)
        val p = (pct ?: 0).coerceIn(0, 100) / 100f
        if (p > 0f) {
            fill.color = color
            canvas.drawRoundRect(RectF(bar.left, bar.top, bar.left + bar.width() * p, bar.bottom), bar.height() / 2f, bar.height() / 2f, fill)
        }
        text.textSize = d(12)
        text.color = IdealStyle.faint
        canvas.drawText(if (pct != null) "$pct%" else "--", x + w, y + d(49), text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun fitText(s: String, maxWidth: Float): String {
        if (text.measureText(s) <= maxWidth) return s
        var end = s.length
        while (end > 1 && text.measureText(s.substring(0, end) + "…") > maxWidth) end--
        return s.substring(0, end) + "…"
    }
}

class IdealMapOverlay(context: Context) : View(context) {
    var guide: DesktopGuide? = null
        set(v) { field = v; invalidate() }
    var fullscreen: Boolean = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var onToggleFullscreen: (() -> Unit)? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f }
    private var down = false
    private var header = RectF()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down = header.contains(event.x, event.y)
                if (down) { isPressed = true; invalidate(); return true }
            }
            MotionEvent.ACTION_UP -> {
                if (down) { isPressed = false; invalidate(); onToggleFullscreen?.invoke(); return true }
                down = false
            }
            MotionEvent.ACTION_CANCEL -> { down = false; isPressed = false; invalidate() }
        }
        return down
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val headerH = 64f
        header = RectF(0f, 0f, w, headerH)
        val save = canvas.save()
        val clip = Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), 30f, 30f, Path.Direction.CW)
        }
        canvas.clipPath(clip)
        fill.shader = LinearGradient(0f, 0f, 0f, headerH, 0xE60B1119.toInt(), 0x000B1119, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, headerH, fill)
        fill.shader = null

        val pad = 22f
        val cy = headerH / 2f
        val g = guide
        val title = if (g == null) "高德地图 · 未在导航" else if (g.cruise) "巡航 · ${g.road}" else "${g.road}  ·  剩余 ${g.remainKm} km / ${g.remainTime}"
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        text.textSize = 17f
        text.color = 0xFFF3F7FA.toInt()
        text.textAlign = Paint.Align.LEFT
        val pillRight = w - pad - 96f
        val maxTextW = pillRight - pad - 18f
        var t = title
        if (text.measureText(t) > maxTextW) {
            var end = t.length
            while (end > 1 && text.measureText(t.substring(0, end) + "…") > maxTextW) end--
            t = t.substring(0, end) + "…"
        }
        canvas.drawText(t, pad, cy + 6f, text)

        // 红绿灯读秒
        val sig = g?.trafficLight
        if (sig != null) {
            val lampColor = when (sig.lamp) {
                AmapTrafficLight.Lamp.RED -> 0xFFFF5A5A.toInt()
                AmapTrafficLight.Lamp.GREEN -> 0xFF55E08C.toInt()
                AmapTrafficLight.Lamp.AMBER -> 0xFFFFC04D.toInt()
                else -> 0xFF9BA8B7.toInt()
            }
            val lampText = when (sig.lamp) {
                AmapTrafficLight.Lamp.RED -> "红灯"
                AmapTrafficLight.Lamp.GREEN -> "绿灯"
                AmapTrafficLight.Lamp.AMBER -> "黄灯"
                else -> "信号灯"
            } + (sig.countdownSeconds?.let { " ${it}s" } ?: "")
            val lw = text.measureText(lampText) + 42f
            val lr = RectF(pillRight - 10f - lw, cy - 16f, pillRight - 10f, cy + 16f)
            fill.color = 0xCC0B1119.toInt()
            canvas.drawRoundRect(lr, lr.height() / 2f, lr.height() / 2f, fill)
            fill.color = lampColor
            canvas.drawCircle(lr.left + 14f, cy, 6f, fill)
            text.textSize = 14f
            text.color = lampColor
            canvas.drawText(lampText, lr.left + 26f, cy + 5f, text)
            text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text.textSize = 17f
        }

        // 全屏/还原按钮
        val br = RectF(w - pad - 92f, cy - 17f, w - pad, cy + 17f)
        fill.color = if (fullscreen) 0xCC5AD8C8.toInt() else 0xCC1A2430.toInt()
        canvas.drawRoundRect(br, br.height() / 2f, br.height() / 2f, fill)
        stroke.color = if (fullscreen) 0xFF5AD8C8.toInt() else 0x66FFFFFF
        canvas.drawRoundRect(br, br.height() / 2f, br.height() / 2f, stroke)
        text.typeface = Typeface.DEFAULT
        text.textSize = 14f
        text.color = if (fullscreen) 0xFF0C141C.toInt() else 0xFFF3F7FA.toInt()
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(if (fullscreen) "还原地图" else "全屏地图", br.centerX(), cy + 5f, text)
        text.textAlign = Paint.Align.LEFT
        canvas.restoreToCount(save)
    }
}
