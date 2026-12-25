package com.cardesk.launcher.ui.pages

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.cardesk.launcher.core.Design
import com.cardesk.launcher.core.SceneQuickControls
import java.util.Locale
import kotlin.math.roundToInt

internal object LanDeckSpec {
    const val SCALE = 1.2f
    const val SCREEN_W = 1920f
    const val SCREEN_H = 1080f
    const val TOP_X = 0f
    const val TOP_Y = 0f
    const val TOP_W = 1600f
    const val TOP_H = 46f
    const val LEFT_X = 10f
    const val CONTENT_Y = 46f
    const val LEFT_W = 532f
    const val DRIVE_H = 638f
    const val STACK_H = 746f
    const val MUSIC_Y = 684f
    const val MUSIC_H = 108f
    const val MAP_X = 552f
    const val MAP_Y = 46f
    const val MAP_W = 1038f
    const val MAP_H = 746f
    const val DOCK_Y = 802f
    const val DOCK_H = 88f
    const val LEFT_DOCK_W = 532f
    const val RIGHT_DOCK_X = 552f
    const val RIGHT_DOCK_W = 1038f
    const val EXPANDED_LEFT_W = 1014f
    const val EXPANDED_MAP_X = 1034f
    const val EXPANDED_MAP_W = 556f

    fun actual(base: Float): Int = (base * SCALE).roundToInt()
}

internal abstract class LanBaseView(
    context: Context,
    var baseW: Float,
    var baseH: Float,
) : View(context) {
    protected val hits = LinkedHashMap<String, RectF>()
    private var downKey: String? = null
    var onAction: ((String) -> Unit)? = null

    protected fun hit(key: String, l: Float, t: Float, w: Float, h: Float) {
        hits[key] = RectF(l, t, l + w, t + h)
    }

    protected open fun onHit(key: String) {
        onAction?.invoke(key)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 0 || height <= 0) return false
        val bx = event.x * baseW / width
        val by = event.y * baseH / height
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val key = hits.entries.lastOrNull { it.value.contains(bx, by) }?.key
                downKey = key
                if (key != null) {
                    isPressed = true
                    invalidate()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                val key = downKey
                downKey = null
                isPressed = false
                invalidate()
                if (key != null && hits[key]?.contains(bx, by) == true) onHit(key)
                return key != null
            }
            MotionEvent.ACTION_CANCEL -> {
                downKey = null
                isPressed = false
                invalidate()
                return true
            }
        }
        return downKey != null
    }

    protected fun scaleCanvas(canvas: Canvas) {
        canvas.save()
        canvas.scale(width / baseW, height / baseH)
    }

    protected fun drawGlassCard(
        canvas: Canvas,
        s: LanDeckStyle,
        topRadius: Float = 17f,
        bottomRadius: Float = 17f,
        alpha: Float = s.alphaCard,
        warm: Boolean = false,
    ) {
        LanDraw.card(canvas, baseW, baseH, s, topRadius, bottomRadius, alpha, warm)
    }
}

internal class LanBackdropView(context: Context) : View(context) {
    var night: Boolean = false
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val s = LanDeckStyle(night)
        canvas.save()
        canvas.scale(width / 1600f, height / 900f)
        val all = RectF(0f, 0f, 1600f, 900f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, 900f,
                intArrayOf(if (night) 0xFF0B1226.toInt() else 0xFFD3E0EE.toInt(), if (night) 0xFF172741.toInt() else 0xFFF4F6FC.toInt()),
                null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(all, bg)
        LanDraw.radial(canvas, 160f, 80f, 760f, LanDeckStyle.alpha(s.halo, if (night) 0.52f else 0.95f), 0x00FFFFFF, all)
        LanDraw.radial(canvas, 1350f, 760f, 720f, LanDeckStyle.alpha(s.glow, if (night) 0.35f else 0.45f), 0x00FFFFFF, all)
        LanDraw.radial(canvas, 720f, 910f, 520f, if (night) 0x1A24A6C8 else 0x18F5A46B, 0x00FFFFFF, all)

        val land = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        land.color = LanDeckStyle.alpha(s.land, if (night) 0.72f else 0.66f)
        val hill1 = Path().apply {
            moveTo(0f, 610f); lineTo(150f, 500f); lineTo(300f, 565f); lineTo(470f, 450f); lineTo(660f, 590f)
            lineTo(850f, 520f); lineTo(1040f, 610f); lineTo(1260f, 485f); lineTo(1460f, 570f); lineTo(1600f, 505f)
            lineTo(1600f, 900f); lineTo(0f, 900f); close()
        }
        canvas.drawPath(hill1, land)
        land.color = LanDeckStyle.alpha(s.river, if (night) 0.52f else 0.55f)
        val hill2 = Path().apply {
            moveTo(0f, 690f); lineTo(220f, 600f); lineTo(420f, 665f); lineTo(640f, 575f); lineTo(900f, 690f)
            lineTo(1160f, 600f); lineTo(1420f, 670f); lineTo(1600f, 615f); lineTo(1600f, 900f); lineTo(0f, 900f); close()
        }
        canvas.drawPath(hill2, land)
        canvas.restore()
    }
}

internal class LanTopBarView(context: Context) : LanBaseView(context, 1600f, 46f) {
    var state: LanDeckState = LanDeckState()
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val s = LanDeckStyle(state.night)
        hits.clear()
        scaleCanvas(canvas)
        canvas.drawRect(0f, 0f, baseW, baseH, LanDraw.fill().apply { color = s.glassColor(s.alphaBar) })
        canvas.drawRect(0f, baseH - 1f, baseW, baseH, LanDraw.fill().apply { color = s.divider })
        canvas.drawLine(0f, 0.6f, baseW, 0.6f, LanDraw.stroke(1f).apply { color = LanDeckStyle.alpha(s.rim, 0.35f) })

        val cy = 23f
        var x = 14f
        if (state.gear == "P") {
            LanIcons.draw(canvas, "park", x + 11f, cy, 22f, s.danger, 2f)
            LanIcons.draw(canvas, "belt", x + 34f, cy, 22f, s.danger, 2f)
            hit("belt", x + 22f, 0f, 26f, 46f)
            x += 54f
        }
        hit("lights", x, 0f, 40f, 46f)
        LanIcons.draw(canvas, "beam", x + 20f, cy, 23f, s.ok, 2f)
        x += 42f
        if (state.driving) {
            hit("assist", x, 0f, 42f, 46f)
            LanIcons.draw(canvas, "wheel", x + 20f, cy, 23f, if (state.assistActive) s.accent else s.muted, 1.9f)
            x += 44f
        }
        if (state.electricKm != null || state.fuelKm != null) {
            val pillW = 264f
            val energyRect = RectF(x, 3f, x + pillW, 43f)
            hit("energy", x, 2f, pillW, 44f)
            LanDraw.pill(canvas, energyRect, s.subtle)
            drawBattery(canvas, x + 10f, 12f, s)
            val rangePaint = LanDraw.text(17f, s.text, medium = true)
            val eText = state.electricKm?.let { "电 $it km" } ?: "电 --"
            canvas.drawText(eText, x + 68f, 30f, rangePaint)
            val fuelX = x + 68f + rangePaint.measureText(eText) + 12f
            LanIcons.draw(canvas, "fuel", fuelX + 9f, 24f, 21f, s.muted, 1.9f)
            val fText = state.fuelKm?.let { "油 $it km" } ?: "油 --"
            canvas.drawText(fText, fuelX + 24f, 30f, rangePaint)
        } else {
            val energyRect = RectF(x, 3f, x + 136f, 43f)
            hit("energy", x, 2f, 136f, 44f)
            LanDraw.pill(canvas, energyRect, s.subtle)
            drawBattery(canvas, x + 10f, 12f, s)
            val rangePaint = LanDraw.text(18f, s.text, medium = true, mono = true)
            val rangeText = (state.rangeKm?.let { "$it km" } ?: "-- km")
            canvas.drawText(rangeText, x + 68f, 30f, rangePaint)
        }

        val clockPaint = LanDraw.text(21f, s.text, medium = true, mono = true)
        var r = 1594f
        hit("clock", r - 62f, 0f, 62f, 46f)
        canvas.drawText(state.clock.ifBlank { "--:--" }, r - 2f, 29f, clockPaint.apply { textAlign = Paint.Align.RIGHT })
        r -= 64f
        val weatherText = state.outsideTemp?.let { "${it}°C" } ?: "--°C"
        val weatherPaint = LanDraw.text(18f, s.muted, medium = true, mono = true)
        hit("weather", r - 56f, 0f, 56f, 46f)
        canvas.drawText(weatherText, r - 4f, 28f, weatherPaint.apply { textAlign = Paint.Align.RIGHT })
        r -= 58f
        hit("network", r - 92f, 0f, 92f, 46f)
        val netPaint = LanDraw.text(16f, s.muted, medium = true, mono = true)
        canvas.drawText("5G", r - 88f, 28f, netPaint)
        LanIcons.draw(canvas, "signal", r - 58f, cy, 22f, s.text, 2f)
        val wifiColor = when {
            !state.wifiKnown -> LanDeckStyle.alpha(s.faint, 0.30f)
            state.wifiConnected -> s.accent
            state.wifiEnabled -> LanDeckStyle.alpha(s.muted, 0.62f)
            else -> LanDeckStyle.alpha(s.faint, 0.38f)
        }
        LanIcons.draw(canvas, "wifi", r - 30f, cy, 22f, wifiColor, 1.9f)
        r -= 94f
        hit("theme", r - 38f, 0f, 38f, 46f)
        LanIcons.draw(canvas, if (state.night) "sun" else "moon", r - 19f, cy, 23f, s.text, 1.9f)
        r -= 40f
        val btColor = when {
            !state.btKnown -> LanDeckStyle.alpha(s.faint, 0.30f)
            state.btConnected -> s.accent
            state.btEnabled -> LanDeckStyle.alpha(s.muted, 0.62f)
            else -> LanDeckStyle.alpha(s.faint, 0.38f)
        }
        hit("bt", r - 38f, 0f, 38f, 46f)
        LanIcons.draw(canvas, "bt", r - 19f, cy, 22f, btColor, 1.9f)
        r -= 40f
        hit("volume", r - 38f, 0f, 38f, 46f)
        LanIcons.draw(canvas, "sound", r - 19f, cy, 23f, s.text, 1.9f)
        r -= 40f
        hit("wpc", r - 40f, 0f, 40f, 46f)
        drawWpc(canvas, r - 20f, cy, s)
        r -= 44f
        hit("mic", r - 38f, 0f, 38f, 46f)
        LanIcons.draw(canvas, "mic", r - 19f, cy, 23f, s.muted, 1.9f)
        r -= 40f
        hit("bell", r - 38f, 0f, 38f, 46f)
        LanIcons.draw(canvas, "bell", r - 19f, cy, 23f, s.muted, 1.9f)
        r -= 40f
        hit("settings", r - 38f, 0f, 38f, 46f)
        LanIcons.draw(canvas, "settings", r - 19f, cy, 23f, s.muted, 1.8f)

        val cx = baseW / 2f
        hit("console", cx - 60f, 0f, 120f, 46f)
        LanDraw.pill(canvas, RectF(cx - 29f, 3f, cx + 29f, 8f), s.divider)
        canvas.restore()
    }

    private fun drawWpc(canvas: Canvas, cx: Float, cy: Float, s: LanDeckStyle) {
        val wpc = state.wpcState
        val color = when (wpc) {
            1 -> s.accent
            2 -> s.ok
            else -> LanDeckStyle.alpha(s.faint, 0.55f)
        }
        val stroke = LanDraw.stroke(2f).apply { this.color = color }
        val fill = LanDraw.fill().apply { this.color = color }
        canvas.drawRoundRect(RectF(cx - 11f, cy - 11f, cx + 11f, cy + 3f), 4f, 4f, stroke)
        canvas.drawRoundRect(RectF(cx - 14f, cy + 6f, cx + 14f, cy + 9f), 1.5f, 1.5f, fill)
        if (wpc == 1) {
            val bolt = Path().apply {
                moveTo(cx + 2.5f, cy - 9.2f)
                lineTo(cx - 3f, cy - 4.2f)
                lineTo(cx + 0.5f, cy - 4.2f)
                lineTo(cx - 1.2f, cy + 0.6f)
                lineTo(cx + 4.2f, cy - 5.4f)
                lineTo(cx + 0.7f, cy - 5.4f)
                close()
            }
            canvas.drawPath(bolt, fill)
        } else if (wpc == 2) {
            canvas.drawLine(cx - 4.2f, cy - 4.6f, cx - 1f, cy - 1.6f, stroke)
            canvas.drawLine(cx - 1f, cy - 1.6f, cx + 4.8f, cy - 8.2f, stroke)
        } else {
            canvas.drawLine(cx - 5f, cy - 4f, cx + 5f, cy - 4f, stroke)
        }
    }

    private fun drawBattery(canvas: Canvas, x: Float, y: Float, s: LanDeckStyle) {
        val rawPct = state.batteryPct?.coerceIn(0, 100)
        val ratio = (rawPct ?: 0) / 100f
        val body = RectF(x, y, x + 50f, y + 22f)
        canvas.drawRoundRect(body, 5f, 5f, LanDraw.fill().apply { color = LanDeckStyle.alpha(s.battery, 0.16f) })
        canvas.drawRoundRect(body, 5f, 5f, LanDraw.stroke(1.6f).apply { color = LanDeckStyle.alpha(s.battery, 0.85f) })
        if (ratio > 0f) {
            canvas.drawRoundRect(
                RectF(x + 2.5f, y + 2.5f, x + 2.5f + 45f * ratio, y + 19.5f),
                3f, 3f, LanDraw.fill().apply { color = LanDeckStyle.alpha(s.battery, 0.45f) },
            )
        }
        canvas.drawRoundRect(RectF(x + 51.5f, y + 7f, x + 54f, y + 15f), 1.2f, 1.2f, LanDraw.fill().apply { color = LanDeckStyle.alpha(s.battery, 0.85f) })
        val pctText = rawPct?.let { "$it" } ?: "--"
        val tp = LanDraw.text(12f, s.text, bold = true, mono = true)
        tp.textAlign = Paint.Align.CENTER
        canvas.drawText(pctText, body.centerX(), body.centerY() + 4.3f, tp)
    }
}

internal class LanMediaCardView(context: Context) : LanBaseView(context, 532f, 108f) {
    var state: LanDeckState = LanDeckState()
        set(v) { if (field != v) { field = v; invalidate() } }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(canvas: Canvas) {
        val s = LanDeckStyle(state.night)
        hits.clear()
        scaleCanvas(canvas)
        drawGlassCard(canvas, s, 0f, 17f, s.alphaModal, warm = true)

        val art = RectF(16f, 18f, 88f, 90f)
        hit("media_open", 10f, 6f, baseW * 0.5f, 98f)
        drawCover(canvas, art, s, state.artwork)

        val titlePaint = LanDraw.text(22f, s.text, medium = true)
        val artistPaint = LanDraw.text(18f, s.muted)
        val textLeft = 104f
        val textMax = (baseW - 200f) - textLeft
        canvas.drawText(LanDraw.fitText(state.trackTitle.ifBlank { "暂无播放" }, titlePaint, textMax), textLeft, 47f, titlePaint)
        val artist = state.trackArtist.ifBlank { state.sourceLabel.ifBlank { "等待播放" } }
        canvas.drawText(LanDraw.fitText(artist, artistPaint, textMax), textLeft, 75f, artistPaint)

        val cy = 54f
        val sourceX = baseW - 36f
        hit("media_source", sourceX - 26f, cy - 30f, 52f, 66f)
        canvas.drawCircle(sourceX, cy, 20f, LanDraw.fill().apply { color = s.ok })
        LanIcons.draw(canvas, "music", sourceX, cy, 22f, s.onAccent, 2f)

        val nextX = sourceX - 62f
        hit("media_next", nextX - 26f, cy - 32f, 52f, 68f)
        LanIcons.draw(canvas, "next", nextX, cy, 30f, if (state.sourceLabel.contains("蓝牙")) s.text else s.text, 2f)

        val playX = nextX - 58f
        hit("media_play", playX - 28f, cy - 34f, 56f, 72f)
        LanIcons.draw(canvas, if (state.playing) "pause" else "play", playX, cy, 32f, s.text, 2.1f)

        val track = RectF(104f, baseH - 14f, baseW - 18f, baseH - 9f)
        canvas.drawRoundRect(track, 3f, 3f, LanDraw.fill().apply { color = s.divider })
        val prog = track.left + track.width() * state.progress.coerceIn(0f, 1f)
        canvas.drawRoundRect(RectF(track.left, track.top, prog.coerceAtLeast(track.left + 4f), track.bottom), 3f, 3f, LanDraw.fill().apply { color = LanDeckStyle.alpha(s.text, 0.72f) })
        canvas.restore()
    }

    private fun drawCover(canvas: Canvas, rect: RectF, s: LanDeckStyle, bitmap: Bitmap?) {
        canvas.save()
        val clip = Path().apply { addRoundRect(rect, 9f, 9f, Path.Direction.CW) }
        canvas.clipPath(clip)
        if (bitmap != null && !bitmap.isRecycled) {
            val bw = bitmap.width.toFloat()
            val bh = bitmap.height.toFloat()
            val scale = maxOf(rect.width() / bw, rect.height() / bh)
            val sw = rect.width() / scale
            val sh = rect.height() / scale
            val src = Rect(((bw - sw) / 2f).toInt(), ((bh - sh) / 2f).toInt(), ((bw + sw) / 2f).toInt(), ((bh + sh) / 2f).toInt())
            canvas.drawBitmap(bitmap, src, rect, bmpPaint)
        } else {
            canvas.drawRect(rect, LanDraw.fill().apply {
                shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(0xFFF2693F.toInt(), 0xFFF0A44F.toInt(), 0xFF9A3B47.toInt()),
                    null, Shader.TileMode.CLAMP,
                )
            })
            canvas.drawCircle(rect.left + rect.width() * 0.66f, rect.top + rect.height() * 0.34f, rect.width() * 0.19f, LanDraw.fill().apply { color = 0xFFFAD98A.toInt() })
            val hill = Path().apply {
                moveTo(rect.left, rect.bottom)
                lineTo(rect.left + rect.width() * 0.25f, rect.top + rect.height() * 0.58f)
                lineTo(rect.left + rect.width() * 0.48f, rect.top + rect.height() * 0.76f)
                lineTo(rect.left + rect.width() * 0.72f, rect.top + rect.height() * 0.54f)
                lineTo(rect.right, rect.top + rect.height() * 0.82f)
                lineTo(rect.right, rect.bottom)
                close()
            }
            canvas.drawPath(hill, LanDraw.fill().apply { color = 0xCC311B2B.toInt() })
        }
        canvas.restore()
    }
}

internal class LanDockLeftView(context: Context) : LanBaseView(context, 532f, 88f) {
    var state: LanDeckState = LanDeckState()
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val s = LanDeckStyle(state.night)
        hits.clear()
        scaleCanvas(canvas)
        drawGlassCard(canvas, s, 17f, 17f, s.alphaDock)
        val items = listOf(
            Triple("dock_home", "home", "主页"),
            Triple("dock_360", "camera", "全景影像"),
            Triple("dock_map", "pointer", "地图"),
            Triple("dock_vehicle", "car", "车辆"),
            Triple("dock_console", "console", "控制中心"),
            Triple("dock_apps", "apps", "应用"),
        )
        val cell = baseW / items.size
        items.forEachIndexed { i, item ->
            val cx = cell * i + cell / 2f
            val l = i * cell
            hit(item.first, l, 0f, cell, baseH)
            if (i == 0) {
                val tile = RectF(cx - 23f, 16f, cx + 23f, 72f)
                canvas.drawRoundRect(tile, 14f, 14f, LanDraw.fill().apply { color = s.surface })
                canvas.drawRoundRect(tile, 14f, 14f, LanDraw.stroke(1f).apply { color = s.border })
            }
            LanIcons.draw(canvas, item.second, cx, 44f, if (i == 0) 28f else 27f, if (i == 0) s.text else s.muted, 1.9f)
        }
        canvas.restore()
    }
}

internal class LanDockRightView(context: Context) : LanBaseView(context, 1038f, 88f) {
    var state: LanDeckState = LanDeckState()
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val s = LanDeckStyle(state.night)
        hits.clear()
        scaleCanvas(canvas)
        drawGlassCard(canvas, s, 17f, 17f, s.alphaDock)
        val cy = 44f
        var x = 14f

        hit("temp_minus", x, 0f, 32f, 88f)
        LanIcons.draw(canvas, "chevronLeft", x + 16f, cy, 22f, s.muted, 2f)
        x += 30f
        hit("temp_open", x, 0f, 76f, 88f)
        val tempText = if (state.acOn) String.format(Locale.US, "%.1f", state.tempLeft) else "OFF"
        val tempPaint = LanDraw.text(if (state.acOn) 30f else 24f, if (state.acOn) s.text else s.muted, medium = true, mono = true)
        canvas.drawText(tempText, x + 38f, cy + 10f, tempPaint.apply { textAlign = Paint.Align.CENTER })
        x += 76f
        hit("temp_plus", x, 0f, 34f, 88f)
        LanIcons.draw(canvas, "chevronRight", x + 17f, cy, 22f, s.muted, 2f)
        x += 44f

        hit("climate", x, 0f, 98f, 88f)
        LanIcons.draw(canvas, "fan", x + 20f, cy, 28f, s.text, 1.9f)
        val fanTop = LanDraw.text(16f, s.text, medium = true)
        val fanSub = LanDraw.text(16f, s.muted, medium = true)
        canvas.drawText("A/C", x + 44f, cy - 4f, fanTop)
        val fanLabel = if (!state.acOn) "OFF" else if (state.auto) "AUTO" else "${state.fanLevel} 档"
        canvas.drawText(fanLabel, x + 44f, cy + 16f, fanSub)
        x += 100f

        hit("seat", x, 0f, 60f, 88f)
        val seatLevel = when {
            state.seatHeatDriver > 0 -> state.seatHeatDriver
            state.seatVentDriver > 0 -> -state.seatVentDriver
            else -> 0
        }
        val seatColor = when {
            state.seatMassageDriver > 0 && seatLevel == 0 -> s.ok
            seatLevel > 0 -> s.warn
            seatLevel < 0 -> s.accent
            else -> s.text
        }
        LanIcons.draw(canvas, "seat", x + 28f, cy, 28f, seatColor, 1.9f)
        if (state.seatMassageDriver > 0 && seatLevel == 0) {
            val badge = LanDraw.text(13f, s.ok, bold = true, mono = true)
            canvas.drawText("M", x + 42f, cy - 8f, badge)
        } else if (seatLevel != 0) {
            val badge = LanDraw.text(14f, seatColor, bold = true, mono = true)
            canvas.drawText(kotlin.math.abs(seatLevel).toString(), x + 42f, cy - 8f, badge)
        }
        x += 64f

        hit("defrost", x, 0f, 62f, 88f)
        LanIcons.draw(canvas, "defrost", x + 28f, cy, 28f, if (state.defrostFront) s.accent else s.text, 1.9f)
        x += 64f

        val quickIds = state.quickControls.take(4)
        if (quickIds.isEmpty()) {
            canvas.restore()
            return
        }
        canvas.drawLine(x, 16f, x, baseH - 16f, LanDraw.stroke(1f).apply { color = s.divider })
        val rest = (baseW - 12f - x).coerceAtLeast(1f)
        val colW = rest / quickIds.size
        quickIds.forEachIndexed { i, id ->
            val l = x + i * colW
            hit("quick:$id", l, 0f, colW, 88f)
            val v = quickVisual(id, s)
            val cx = l + colW / 2f
            LanIcons.draw(canvas, v.icon, cx, 33f, 26f, if (v.active) s.accent else s.text, 1.9f)
            val lp = LanDraw.text(15f, if (v.active) s.accent else s.muted, medium = true)
            lp.textAlign = Paint.Align.CENTER
            canvas.drawText(LanDraw.fitText(v.label, lp, colW - 8f), cx, 67f, lp)
        }
        canvas.restore()
    }

    private data class QuickVisual(val icon: String, val label: String, val active: Boolean)

    private fun quickVisual(id: String, s: LanDeckStyle): QuickVisual = when (id) {
        SceneQuickControls.SEAT_HEAT_DRIVER -> QuickVisual("seat", "主驾加热", state.seatHeatDriver > 0)
        SceneQuickControls.SEAT_VENT_DRIVER -> QuickVisual("seat", "主驾通风", state.seatVentDriver > 0)
        SceneQuickControls.SEAT_HEAT_PASSENGER -> QuickVisual("seat", "副驾加热", state.seatHeatPassenger > 0)
        SceneQuickControls.SEAT_VENT_PASSENGER -> QuickVisual("seat", "副驾通风", state.seatVentPassenger > 0)
        SceneQuickControls.MAX_FAN -> QuickVisual("fan", "最大风量", false)
        SceneQuickControls.HVAC_POWER -> QuickVisual("fan", "空调电源", state.acOn)
        SceneQuickControls.HVAC_AC -> QuickVisual("fan", "A/C 制冷", state.acOn)
        SceneQuickControls.HVAC_AUTO -> QuickVisual("fan", "AUTO 自动", state.auto)
        SceneQuickControls.HVAC_CIRC -> QuickVisual("fan", "内外循环", false)
        SceneQuickControls.DEFROST_FRONT -> QuickVisual("defrost", "前除霜", state.defrostFront)
        SceneQuickControls.DEFROST_REAR -> QuickVisual("defrostRear", "后除霜", state.defrostRear)
        SceneQuickControls.HVAC_SYNC -> QuickVisual("fan", "双区同步", false)
        SceneQuickControls.CAM_360 -> QuickVisual("camera", "360 全景", false)
        SceneQuickControls.WINDOWS_CLOSE -> QuickVisual("window", "一键关窗", false)
        SceneQuickControls.WINDOWS_OPEN -> QuickVisual("window", "一键透气", false)
        SceneQuickControls.ISS_TOGGLE -> QuickVisual("mode", "自动启停", false)
        SceneQuickControls.MIRROR_FOLD -> QuickVisual("mirror", "后视镜折叠", state.mirrorFolded == true)
        SceneQuickControls.TRUNK_OPEN -> QuickVisual("trunk", "尾门", state.trunkOpen == true)
        SceneQuickControls.OIL_CAP_LOCK -> QuickVisual("fuel", "油箱锁", state.oilCapLocked == false)
        SceneQuickControls.DRIVE_MODE_CYCLE -> QuickVisual("mode", state.driveModeLabel.ifBlank { "驾驶模式" }, false)
        SceneQuickControls.AMBIENT_TOGGLE -> QuickVisual("ambient", "氛围灯", state.ambientOn)
        SceneQuickControls.HOTSPOT_TOGGLE -> QuickVisual("wifi", "车载热点", false)
        else -> QuickVisual("console", "快捷车控", false)
    }
}
