package com.cardesk.launcher.ui.pages

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import com.cardesk.launcher.core.nav.DesktopGuide
import com.cardesk.launcher.core.nav.NavGuideText
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class LanDriveCardView(context: Context) : LanBaseView(context, 532f, 638f) {
    var state: LanDeckState = LanDeckState()
        set(v) { if (field != v) { field = v; if (v.gear == "P") ensureCarBitmap(); invalidate() } }

    private var carBitmap: Bitmap? = null
    private var carLoading = false
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var phase = 0f

    private fun ensureCarBitmap() {
        if (carBitmap != null || carLoading) return
        carLoading = true
        Thread({
            val raw = runCatching {
                context.assets.open("lan_car.webp").use { input ->
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = 2
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeStream(input, null, opts)
                }
            }.getOrNull()
            if (raw != null) {
                val clean = stripWhite(raw)
                post {
                    carBitmap = clean
                    carLoading = false
                    invalidate()
                }
            } else {
                post { carLoading = false }
            }
        }, "lan-car-asset").apply { isDaemon = true }.start()
    }

    private fun stripWhite(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val mn = min(r, min(g, b))
            if (mn >= 236) {
                pixels[i] = c and 0x00FFFFFF
            } else if (mn >= 212) {
                val a = ((236 - mn) * 255 / 24).coerceIn(0, 255)
                pixels[i] = (a shl 24) or (c and 0x00FFFFFF)
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        src.recycle()
        return out
    }

    override fun onDraw(canvas: Canvas) {
        if (baseW <= 0f || baseH <= 0f) return
        val s = LanDeckStyle(state.night)
        hits.clear()
        scaleCanvas(canvas)
        drawGlassCard(canvas, s, 17f, 0f, s.alphaCard)
        if (state.gear == "P") drawPark(canvas, s) else drawDrive(canvas, s)
        canvas.restore()
        if (state.gear == "D" && state.speedKmh > 0 && isShown) postInvalidateDelayed(85L)
    }

    private fun drawPark(canvas: Canvas, s: LanDeckStyle) {
        val gearPaint = LanDraw.text(78f, s.text, medium = true)
        gearPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("P", baseW / 2f, 92f, gearPaint)

        val carW = if (baseW > 700f) 440f else baseW * 0.76f
        val carH = carW * 0.66f
        val carTop = if (baseW > 700f) 188f else 205f
        val carRect = RectF((baseW - carW) / 2f, carTop, (baseW + carW) / 2f, carTop + carH)
        hit("vehicle", carRect.left - 10f, carRect.top - 10f, carRect.width() + 20f, carRect.height() + 20f)
        LanDraw.radial(
            canvas, baseW / 2f, carRect.centerY() + carH * 0.25f, carW * 0.68f,
            if (s.night) 0x2A6CC6FF else 0x1A4C83D9, 0x00FFFFFF,
            RectF(carRect.left - 80f, carRect.top - 20f, carRect.right + 80f, carRect.bottom + 50f),
        )
        val car = carBitmap
        if (car != null && !car.isRecycled) {
            val bw = car.width.toFloat()
            val bh = car.height.toFloat()
            val scale = min(carRect.width() / bw, carRect.height() / bh)
            val dw = bw * scale
            val dh = bh * scale
            val dst = RectF(carRect.centerX() - dw / 2f, carRect.centerY() - dh / 2f, carRect.centerX() + dw / 2f, carRect.centerY() + dh / 2f)
            canvas.drawBitmap(car, Rect(0, 0, car.width, car.height), dst, bmpPaint)
        } else {
            ensureCarBitmap()
            drawRearCar(canvas, carRect.centerX(), carRect.centerY() + 20f, carW * 0.58f, s)
        }

        val tiles = listOf(
            LanTile("park_360", "camera", "360 影像", false),
            LanTile("park_mirror", "mirror", "后视镜", state.mirrorFolded == true),
            LanTile("park_trunk", "trunk", "尾门", state.trunkOpen == true),
            LanTile("park_oil", "fuel", "油箱盖", state.oilCapLocked == false),
        )
        val top = baseH - 108f
        val pad = 16f
        val gap = 10f
        val cell = (baseW - pad * 2f - gap * (tiles.size - 1)) / tiles.size
        tiles.forEachIndexed { i, tile ->
            val l = pad + i * (cell + gap)
            val r = RectF(l, top, l + cell, top + 84f)
            hit(tile.key, l, top - 6f, cell, 96f)
            canvas.drawRoundRect(r, 14f, 14f, LanDraw.fill().apply { color = if (tile.active) s.tint else s.subtle })
            canvas.drawRoundRect(r, 14f, 14f, LanDraw.stroke(1f).apply { color = if (tile.active) LanDeckStyle.alpha(s.accent, 0.45f) else s.border })
            LanIcons.draw(canvas, tile.icon, r.centerX(), top + 32f, 28f, if (tile.active) s.accent else s.text, 1.9f)
            val tp = LanDraw.text(16f, if (tile.active) s.accent else s.muted, medium = true)
            tp.textAlign = Paint.Align.CENTER
            canvas.drawText(LanDraw.fitText(tile.label, tp, cell - 8f), r.centerX(), top + 68f, tp)
        }
    }

    private data class LanTile(val key: String, val icon: String, val label: String, val active: Boolean)

    private fun drawDrive(canvas: Canvas, s: LanDeckStyle) {
        val cx = baseW / 2f
        val assistColor = when {
            state.takeover -> s.danger
            state.assistActive -> s.accent
            else -> s.muted
        }

        val limitCx = 72f
        val limitCy = 52f
        canvas.drawCircle(limitCx, limitCy, 27f, LanDraw.fill().apply { color = s.sign })
        canvas.drawCircle(limitCx, limitCy, 27f, LanDraw.stroke(5f).apply { color = s.danger })
        val limitPaint = LanDraw.text(24f, s.signText, bold = true, mono = true)
        limitPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(state.speedLimit?.toString() ?: "--", limitCx, limitCy + 8f, limitPaint)
        val cap = LanDraw.text(16f, s.muted, medium = true)
        cap.textAlign = Paint.Align.CENTER
        canvas.drawText("限速", limitCx, limitCy + 51f, cap)

        val speedPaint = LanDraw.text(86f, s.text, medium = true, mono = true)
        speedPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(state.speedKmh.coerceAtLeast(0).toString(), cx - 12f, 76f, speedPaint)
        val gearRect = RectF(cx - 62f, 84f, cx - 34f, 110f)
        canvas.drawRoundRect(gearRect, 7f, 7f, LanDraw.fill().apply { color = s.tint })
        canvas.drawRoundRect(gearRect, 7f, 7f, LanDraw.stroke(1.2f).apply { color = LanDeckStyle.alpha(s.accent, 0.45f) })
        val gearPaint = LanDraw.text(18f, s.accent, bold = true, mono = true)
        gearPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(state.gear, gearRect.centerX(), gearRect.centerY() + 6.5f, gearPaint)
        canvas.drawText("km/h", cx - 28f, 104f, LanDraw.text(18f, s.muted, medium = true))

        val setRect = RectF(baseW - 112f, 18f, baseW - 26f, 86f)
        canvas.drawRoundRect(setRect, 12f, 12f, LanDraw.fill().apply { color = s.surface })
        canvas.drawRoundRect(setRect, 12f, 12f, LanDraw.stroke(1.4f).apply { color = if (state.assistActive) LanDeckStyle.alpha(s.accent, 0.65f) else s.divider })
        val setPaint = LanDraw.text(34f, if (state.assistActive) s.text else s.muted, medium = true, mono = true)
        setPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(state.setSpeed?.toString() ?: "--", setRect.centerX(), setRect.centerY() + 12f, setPaint)
        val setCap = LanDraw.text(16f, s.muted, medium = true)
        setCap.textAlign = Paint.Align.CENTER
        canvas.drawText("巡航设定", setRect.centerX(), 107f, setCap)

        val labelPaint = LanDraw.text(22f, assistColor, medium = true)
        val label = state.assistLabel
        val labelW = labelPaint.measureText(label)
        val iconX = cx - labelW / 2f - 16f
        LanIcons.draw(canvas, "wheel", iconX, 128f, 23f, assistColor, 1.9f)
        canvas.drawText(label, cx - labelW / 2f, 136f, labelPaint)
        hit("assist", cx - labelW / 2f - 42f, 110f, labelW + 62f, 34f)

        val sceneTop = 150f
        val sceneBottom = baseH - 62f
        val sceneRect = RectF(0f, sceneTop, baseW, sceneBottom)
        hit("expand", 0f, sceneTop, baseW, sceneBottom - sceneTop)
        hit("expand_btn", baseW - 48f, baseH - 50f, 40f, 42f)
        canvas.save()
        canvas.clipRect(sceneRect)
        drawRoadScene(canvas, s, sceneTop, sceneBottom, cx)
        canvas.restore()

        val follow = if (state.assistMode > 0 || state.gap != null) {
            "跟车 ${state.gap ?: "-"} 档"
        } else {
            "手动驾驶"
        }
        val followPaint = LanDraw.text(20f, if (state.assistActive) s.text else s.muted, medium = true)
        followPaint.textAlign = Paint.Align.CENTER
        val fy = baseH - 24f
        val fw = followPaint.measureText(follow)
        LanIcons.draw(canvas, "car", cx - fw / 2f - 22f, fy - 7f, 22f, if (state.assistActive) s.text else s.muted, 1.8f)
        canvas.drawText(follow, cx + 8f, fy, followPaint)
        LanIcons.draw(canvas, "expand", baseW - 24f, baseH - 24f, 20f, s.muted, 1.8f)

        var chipRight = baseW - 14f
        if (state.alcOn) {
            val r = RectF(chipRight - 42f, 156f, chipRight, 180f)
            drawChip(canvas, r, "ALC", s)
            chipRight -= 48f
        }
        if (state.lcaOn) {
            val r = RectF(chipRight - 42f, 156f, chipRight, 180f)
            drawChip(canvas, r, "LCA", s)
        }
    }

    private fun drawChip(canvas: Canvas, r: RectF, text: String, s: LanDeckStyle) {
        canvas.drawRoundRect(r, 12f, 12f, LanDraw.fill().apply { color = s.tint })
        canvas.drawRoundRect(r, 12f, 12f, LanDraw.stroke(1f).apply { color = LanDeckStyle.alpha(s.accent, 0.4f) })
        val p = LanDraw.text(13f, s.accent, bold = true, mono = true)
        p.textAlign = Paint.Align.CENTER
        canvas.drawText(text, r.centerX(), r.centerY() + 4.5f, p)
    }

    private fun drawRoadScene(canvas: Canvas, s: LanDeckStyle, top: Float, bottom: Float, cx: Float) {
        val w = baseW
        phase = (SystemClock.uptimeMillis() * 0.08f * state.speedKmh.coerceIn(0, 180)) % 44f
        val scene = RectF(0f, top, w, bottom)
        canvas.drawRect(scene, LanDraw.fill().apply {
            shader = LinearGradient(
                0f, top, 0f, bottom,
                intArrayOf(if (s.night) 0xFF0C182B.toInt() else 0xFFF2F6FC.toInt(), if (s.night) 0xFF1A304E.toInt() else 0xFFDDE8F2.toInt()),
                null, Shader.TileMode.CLAMP,
            )
        })
        val horizon = top + 120f
        val cityPaint = LanDraw.fill().apply { color = LanDeckStyle.alpha(s.cityColor, if (s.night) 0.55f else 0.75f) }
        for (i in 0..15) {
            val bw = 20f + ((i * 17) % 26)
            val bh = 18f + ((i * 29) % 52)
            val bx = i * (w / 15f) - 8f + ((i * 11) % 9)
            canvas.drawRect(bx, horizon - bh, bx + bw, horizon + 2f, cityPaint)
        }
        LanDraw.radial(canvas, cx, horizon, 180f, if (s.night) 0x2468B8FF else 0x44FFFFFF, 0x00FFFFFF, RectF(0f, top, w, horizon + 20f))

        val groundPaint = LanDraw.fill().apply { color = if (s.night) 0xFF152440.toInt() else 0xFFE7EDF4.toInt() }
        canvas.drawRect(0f, horizon, w, bottom, groundPaint)

        val roadHalfBottom = if (w > 700f) 390f else 305f
        val vpHalf = 18f
        val vpY = horizon + 14f
        val roadPath = Path().apply {
            moveTo(cx - vpHalf, vpY)
            lineTo(cx + vpHalf, vpY)
            lineTo(cx + roadHalfBottom, bottom)
            lineTo(cx - roadHalfBottom, bottom)
            close()
        }
        canvas.drawPath(roadPath, LanDraw.fill().apply {
            shader = LinearGradient(
                0f, vpY, 0f, bottom,
                intArrayOf(s.roadFar, s.road, if (s.night) 0xFF1A2C47.toInt() else 0xFFD8E0EA.toInt()),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
            )
        })
        val edgeStroke = LanDraw.stroke(4f).apply { color = s.rail }
        canvas.drawLine(cx - vpHalf, vpY, cx - roadHalfBottom, bottom, edgeStroke)
        canvas.drawLine(cx + vpHalf, vpY, cx + roadHalfBottom, bottom, edgeStroke)
        val shoulder = LanDraw.stroke(3f).apply { color = LanDeckStyle.alpha(s.roadEdge, if (s.night) 0.8f else 0.95f) }
        canvas.drawLine(cx - vpHalf - 6f, vpY, cx - roadHalfBottom - 18f, bottom, shoulder)
        canvas.drawLine(cx + vpHalf + 6f, vpY, cx + roadHalfBottom + 18f, bottom, shoulder)

        if (state.assistMode >= 2 && state.gear == "D") {
            val corridorBottom = roadHalfBottom * 0.42f
            val corridorPath = Path().apply {
                moveTo(cx - 18f, vpY + 42f)
                lineTo(cx + 18f, vpY + 42f)
                lineTo(cx + corridorBottom, bottom)
                lineTo(cx - corridorBottom, bottom)
                close()
            }
            canvas.drawPath(corridorPath, LanDraw.fill().apply {
                shader = LinearGradient(
                    0f, vpY + 42f, 0f, bottom,
                    intArrayOf(if (s.night) 0x38449BFF else 0x3D2E8DFF, if (s.night) 0x66449BFF else 0x66368FFF),
                    null, Shader.TileMode.CLAMP,
                )
            })
            val arrowPaint = LanDraw.stroke(5f).apply { color = LanDeckStyle.alpha(0xFFFFFFFF.toInt(), 0.85f) }
            val arrowY = top + 240f
            canvas.drawLine(cx, arrowY, cx, arrowY - 46f, arrowPaint)
            canvas.drawLine(cx, arrowY - 46f, cx - 18f, arrowY - 26f, arrowPaint)
            canvas.drawLine(cx, arrowY - 46f, cx + 18f, arrowY - 26f, arrowPaint)
        }

        val dashPath = LanDraw.stroke(3.5f).apply {
            color = LanDeckStyle.alpha(s.laneLine, if (s.night) 0.75f else 0.95f)
            pathEffect = DashPathEffect(floatArrayOf(20f, 22f), -phase)
        }
        for (i in 1..3) {
            val f = i / 4f
            val bottomX = cx - roadHalfBottom + f * roadHalfBottom * 2f
            val topX = cx - vpHalf + f * vpHalf * 2f
            canvas.drawLine(topX, vpY + 30f, bottomX, bottom, dashPath)
        }

        if (state.assistMode > 0 && state.gear == "D") {
            val spread = if (w > 700f) 250f else 128f
            val leadW = if (w > 700f) 76f else 64f
            if (state.gap != null) {
                val pillW = 92f
                val pill = RectF(cx - pillW / 2f, top + 24f, cx + pillW / 2f, top + 52f)
                LanDraw.pill(canvas, pill, s.guide)
                val p = LanDraw.text(17f, s.turn, bold = true, mono = true)
                p.textAlign = Paint.Align.CENTER
                canvas.drawText("车距 ${state.gap} 档", pill.centerX(), pill.centerY() + 6f, p)
            }
            drawRearCar(canvas, cx - spread, bottom - 138f, 56f, s, brake = true, alpha = 0.92f)
            drawRearCar(canvas, cx + spread * 0.95f, bottom - 108f, 62f, s, brake = true, alpha = 0.95f)
            drawRearCar(canvas, cx, bottom - 232f, leadW, s, brake = true, alpha = 1f)
        }

        drawRearCar(canvas, cx, bottom - 68f, if (w > 700f) 132f else 118f, s, brake = false, alpha = 1f)
    }

    private fun drawRearCar(canvas: Canvas, cx: Float, cy: Float, w: Float, s: LanDeckStyle, brake: Boolean = false, alpha: Float = 1f) {
        val h = w * 0.74f
        val a = alpha.coerceIn(0f, 1f)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (s.night) 0x5549B7FF else 0x333B86E8
            style = Paint.Style.FILL
        }
        canvas.drawOval(RectF(cx - w * 0.68f, cy + h * 0.3f, cx + w * 0.68f, cy + h * 0.56f), glow)
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LanDeckStyle.alpha(0xFF0E1624.toInt(), 0.36f * a) }
        canvas.drawOval(RectF(cx - w * 0.55f, cy + h * 0.38f, cx + w * 0.55f, cy + h * 0.58f), shadow)

        val body = RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        canvas.drawRoundRect(body, w * 0.17f, w * 0.17f, LanDraw.fill().apply {
            color = LanDeckStyle.alpha(if (s.night) 0xFF9BB2CE.toInt() else 0xFFB8C7DA.toInt(), a)
        })
        val upper = RectF(cx - w * 0.40f, cy - h * 0.48f, cx + w * 0.40f, cy - h * 0.04f)
        canvas.drawRoundRect(upper, w * 0.14f, w * 0.14f, LanDraw.fill().apply {
            color = LanDeckStyle.alpha(if (s.night) 0xFF7D96B6.toInt() else 0xFFD5E0EE.toInt(), a)
        })
        val glass = RectF(cx - w * 0.31f, cy - h * 0.43f, cx + w * 0.31f, cy - h * 0.08f)
        canvas.drawRoundRect(glass, w * 0.10f, w * 0.10f, LanDraw.fill().apply { color = 0xFF12243B.toInt() })
        val reflect = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x336FB6FF; style = Paint.Style.FILL }
        canvas.drawRoundRect(RectF(glass.left + glass.width() * 0.12f, glass.top + glass.height() * 0.12f, glass.left + glass.width() * 0.5f, glass.top + glass.height() * 0.3f), 6f, 6f, reflect)
        val tail = LanDraw.stroke(max(2.2f, w * 0.055f)).apply { color = if (brake) 0xFFFF5B57.toInt() else 0xCCD6424B.toInt() }
        canvas.drawLine(cx - w * 0.37f, cy + h * 0.08f, cx + w * 0.37f, cy + h * 0.08f, tail)
        val tire = LanDraw.fill().apply { color = 0xFF0C1320.toInt() }
        canvas.drawRoundRect(RectF(cx - w * 0.48f, cy + h * 0.22f, cx - w * 0.28f, cy + h * 0.5f), 5f, 5f, tire)
        canvas.drawRoundRect(RectF(cx + w * 0.28f, cy + h * 0.22f, cx + w * 0.48f, cy + h * 0.5f), 5f, 5f, tire)
        val plate = LanDraw.fill().apply { color = 0xCC13233B.toInt() }
        canvas.drawRoundRect(RectF(cx - w * 0.10f, cy + h * 0.20f, cx + w * 0.10f, cy + h * 0.29f), 3f, 3f, plate)
    }
}

internal class LanMapOverlayView(context: Context) : LanBaseView(context, 1038f, 746f) {
    var state: LanDeckState = LanDeckState()
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        if (baseW <= 0f || baseH <= 0f) return
        val s = LanDeckStyle(state.night)
        hits.clear()
        scaleCanvas(canvas)
        val g = state.guide
        val expanded = baseW < 700f
        if (g != null) {
            drawGuide(canvas, s, g, expanded)
            if (!g.cruise && g.remainKm.isNotBlank()) drawSummary(canvas, s, g, expanded)
            drawFullscreenOnly(canvas, s)
        } else if (!state.pipReady) {
            drawIdle(canvas, s)
            drawMapControls(canvas, s, expanded)
        }
        canvas.restore()
    }

    private fun drawFullscreenOnly(canvas: Canvas, s: LanDeckStyle) {
        val btn = RectF(baseW - 70f, 14f, baseW - 14f, 70f)
        hit("map_fullscreen_btn", btn.left, btn.top, btn.width(), btn.height())
        LanDraw.glassButton(canvas, btn, s)
        LanIcons.draw(canvas, "expand", btn.centerX(), btn.centerY(), 25f, s.text, 2f)
    }

    private fun drawGuide(canvas: Canvas, s: LanDeckStyle, g: DesktopGuide, expanded: Boolean) {
        val w = if (expanded) min(280f, baseW - 86f) else 310f
        val r = RectF(14f, 14f, 14f + w, 134f)
        hit("map_nav", r.left, r.top, r.width(), r.height())
        canvas.drawRoundRect(r, 17f, 17f, LanDraw.fill().apply { color = s.guide })
        canvas.drawRoundRect(r, 17f, 17f, LanDraw.stroke(1.2f).apply { color = LanDeckStyle.alpha(s.turn, 0.25f) })
        val icon = when (g.icon) {
            NavGuideText.GuideIcon.LEFT, NavGuideText.GuideIcon.UTURN -> "turnLeft"
            NavGuideText.GuideIcon.RIGHT -> "turn"
            else -> "straight"
        }
        LanIcons.draw(canvas, icon, 48f, 52f, 44f, s.turn, 2.8f)
        val dist = (g.segmentText + g.segmentUnit).trim()
        val distPaint = LanDraw.text(if (expanded) 38f else 48f, 0xFFF2FBF7.toInt(), bold = true, mono = true)
        val roadPaint = LanDraw.text(if (expanded) 20f else 23f, 0xFFD5ECE2.toInt(), medium = true)
        if (g.cruise) {
            canvas.drawText(LanDraw.fitText(g.road.ifBlank { "巡航中" }, distPaint, w - 78f), 80f, 62f, distPaint)
            canvas.drawText("车道巡航", 80f, 96f, roadPaint)
        } else {
            canvas.drawText(LanDraw.fitText(dist, distPaint, w - 78f), 80f, 61f, distPaint)
            canvas.drawText(LanDraw.fitText(g.road.ifBlank { "继续直行" }, roadPaint, w - 76f), 80f, 100f, roadPaint)
        }
        val sig = g.trafficLight
        if (sig != null && !g.cruise) {
            val lampColor = when (sig.lamp) {
                com.cardesk.launcher.core.nav.AmapTrafficLight.Lamp.RED -> 0xFFFF6B63.toInt()
                com.cardesk.launcher.core.nav.AmapTrafficLight.Lamp.GREEN -> 0xFF65E6B4.toInt()
                com.cardesk.launcher.core.nav.AmapTrafficLight.Lamp.AMBER -> 0xFFFFC45C.toInt()
                else -> 0xFFB9C9C1.toInt()
            }
            val count = sig.countdownSeconds
            if (count != null) {
                val t = LanDraw.text(18f, lampColor, bold = true, mono = true)
                t.textAlign = Paint.Align.CENTER
                canvas.drawCircle(r.right - 28f, r.top + 28f, 13f, LanDraw.fill().apply { color = LanDeckStyle.alpha(lampColor, 0.18f) })
                canvas.drawText(count.toString(), r.right - 28f, r.top + 34f, t)
            }
        }
    }

    private fun drawIdle(canvas: Canvas, s: LanDeckStyle) {
        val r = RectF(14f, 14f, 336f, 86f)
        hit("map_idle", r.left, r.top, r.width(), r.height())
        canvas.drawRoundRect(r, 17f, 17f, LanDraw.fill().apply { color = s.glassColor(s.alphaSheet) })
        canvas.drawRoundRect(r, 17f, 17f, LanDraw.stroke(1f).apply { color = s.border })
        LanIcons.draw(canvas, "pointer", r.left + 28f, r.centerY(), 25f, s.accent, 2f)
        val city = state.city.ifBlank { "高德地图" }
        val t1 = LanDraw.text(22f, s.text, medium = true)
        canvas.drawText(city, r.left + 52f, r.centerY() - 4f, t1)
        val t2 = LanDraw.text(16f, s.muted, medium = true)
        canvas.drawText("未在导航 · 点击搜索目的地", r.left + 52f, r.centerY() + 18f, t2)
    }

    private fun drawSummary(canvas: Canvas, s: LanDeckStyle, g: DesktopGuide, expanded: Boolean) {
        val w = if (expanded) min(360f, baseW - 92f) else 382f
        val r = RectF(14f, baseH - 104f, 14f + w, baseH - 18f)
        hit("map_summary", r.left, r.top, r.width(), r.height())
        canvas.drawRoundRect(r, 17f, 17f, LanDraw.fill().apply { color = s.glassColor(s.alphaSheet) })
        canvas.drawRoundRect(r, 17f, 17f, LanDraw.stroke(1f).apply { color = s.border })
        val line1Top = "${g.remainTime}  ${g.remainKm} 公里"
        val p1 = LanDraw.text(if (expanded) 25f else 29f, s.text, medium = true, mono = true)
        canvas.drawText(LanDraw.fitText(line1Top, p1, w - 108f), r.left + 16f, r.top + 36f, p1)
        val dest = state.destination.ifBlank { "当前目的地" }
        val line2 = "${g.etaTime} 到达 · $dest".trim()
        val p2 = LanDraw.text(16f, s.muted, medium = true)
        canvas.drawText(LanDraw.fitText(line2, p2, w - 28f), r.left + 16f, r.top + 64f, p2)
        val btn = RectF(r.right - 84f, r.top + 16f, r.right - 12f, r.bottom - 16f)
        canvas.drawRoundRect(btn, 13f, 13f, LanDraw.fill().apply { color = LanDeckStyle.alpha(s.danger, 0.12f) })
        val p3 = LanDraw.text(16f, s.danger, medium = true)
        p3.textAlign = Paint.Align.CENTER
        canvas.drawText("打开", btn.centerX(), btn.centerY() + 6f, p3)
    }

    private fun drawMapControls(canvas: Canvas, s: LanDeckStyle, expanded: Boolean) {
        val topBtn = RectF(baseW - 70f, 14f, baseW - 14f, 70f)
        hit("map_search", topBtn.left, topBtn.top, topBtn.width(), topBtn.height())
        LanDraw.glassButton(canvas, topBtn, s)
        LanIcons.draw(canvas, "search", topBtn.centerX(), topBtn.centerY(), 25f, s.text, 2f)

        val tools = listOf("layers" to "map_pick", "expand" to "map_fullscreen", "search" to "map_open")
        val tw = 48f
        val th = tools.size * 50f + 10f
        val tx = baseW - 58f
        val ty = baseH - 86f - th
        val tr = RectF(tx, ty, tx + tw, ty + th)
        canvas.drawRoundRect(tr, 16f, 16f, LanDraw.fill().apply { color = s.glassColor(s.alphaSheet) })
        canvas.drawRoundRect(tr, 16f, 16f, LanDraw.stroke(1f).apply { color = s.border })
        tools.forEachIndexed { i, (icon, key) ->
            val cy = ty + 29f + i * 50f
            hit(key, tx, cy - 24f, tw, 48f)
            LanIcons.draw(canvas, icon, tx + tw / 2f, cy, 25f, s.text, 1.9f)
        }
    }
}

class LanDeckHomeView(context: Context) : FrameLayout(context) {
    internal val backdrop = LanBackdropView(context)
    internal val topBar = LanTopBarView(context)
    internal val driveView = LanDriveCardView(context)
    internal val mediaView = LanMediaCardView(context)
    internal val mapOverlay = LanMapOverlayView(context)
    internal val dockLeft = LanDockLeftView(context)
    internal val dockRight = LanDockRightView(context)
    val mapSlot = FrameLayout(context)

    var onAction: ((String) -> Unit)? = null
    var expanded: Boolean = false
        private set
    private var state = LanDeckState()
    val currentState: LanDeckState get() = state

    init {
        setWillNotDraw(true)
        clipChildren = false
        clipToPadding = false
        mapSlot.clipChildren = false
        mapSlot.clipToPadding = false
        addView(backdrop, match())
        addView(mapSlot, placeSpec(LanDeckSpec.MAP_X, LanDeckSpec.MAP_Y, LanDeckSpec.MAP_W, LanDeckSpec.MAP_H))
        addView(mapOverlay, placeSpec(LanDeckSpec.MAP_X, LanDeckSpec.MAP_Y, LanDeckSpec.MAP_W, LanDeckSpec.MAP_H))
        addView(driveView, placeSpec(LanDeckSpec.LEFT_X, LanDeckSpec.CONTENT_Y, LanDeckSpec.LEFT_W, LanDeckSpec.DRIVE_H))
        addView(mediaView, placeSpec(LanDeckSpec.LEFT_X, LanDeckSpec.MUSIC_Y, LanDeckSpec.LEFT_W, LanDeckSpec.MUSIC_H))
        addView(topBar, placeSpec(LanDeckSpec.TOP_X, LanDeckSpec.TOP_Y, LanDeckSpec.TOP_W, LanDeckSpec.TOP_H))
        addView(dockLeft, placeSpec(LanDeckSpec.LEFT_X, LanDeckSpec.DOCK_Y, LanDeckSpec.LEFT_DOCK_W, LanDeckSpec.DOCK_H))
        addView(dockRight, placeSpec(LanDeckSpec.RIGHT_DOCK_X, LanDeckSpec.DOCK_Y, LanDeckSpec.RIGHT_DOCK_W, LanDeckSpec.DOCK_H))
        val forward: (String) -> Unit = { key ->
            if (key == "expand" || key == "expand_btn") toggleDriveExpanded() else onAction?.invoke(key)
        }
        topBar.onAction = forward
        driveView.onAction = forward
        mediaView.onAction = forward
        mapOverlay.onAction = forward
        dockLeft.onAction = forward
        dockRight.onAction = forward
    }

    fun updateState(next: LanDeckState) {
        if (next.expandedDrive != expanded) applyExpansion(next.expandedDrive)
        state = next
        backdrop.night = next.night
        topBar.state = next
        driveView.state = next
        mediaView.state = next
        mapOverlay.state = next
        dockLeft.state = next
        dockRight.state = next
    }

    fun toggleDriveExpanded() {
        applyExpansion(!expanded)
        val next = state.copy(expandedDrive = expanded)
        state = next
        driveView.state = next
        mediaView.state = next
        mapOverlay.state = next
        onAction?.invoke("expand_done")
    }

    private fun applyExpansion(value: Boolean) {
        expanded = value
        val leftW = if (value) LanDeckSpec.EXPANDED_LEFT_W else LanDeckSpec.LEFT_W
        val mapX = if (value) LanDeckSpec.EXPANDED_MAP_X else LanDeckSpec.MAP_X
        val mapW = if (value) LanDeckSpec.EXPANDED_MAP_W else LanDeckSpec.MAP_W
        driveView.baseW = leftW
        mediaView.baseW = leftW
        mapOverlay.baseW = mapW
        driveView.layoutParams = placeSpec(LanDeckSpec.LEFT_X, LanDeckSpec.CONTENT_Y, leftW, LanDeckSpec.DRIVE_H)
        mediaView.layoutParams = placeSpec(LanDeckSpec.LEFT_X, LanDeckSpec.MUSIC_Y, leftW, LanDeckSpec.MUSIC_H)
        mapSlot.layoutParams = placeSpec(mapX, LanDeckSpec.MAP_Y, mapW, LanDeckSpec.MAP_H)
        mapOverlay.layoutParams = placeSpec(mapX, LanDeckSpec.MAP_Y, mapW, LanDeckSpec.MAP_H)
        requestLayout()
    }

    private fun match(): LayoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

    private fun placeSpec(x: Float, y: Float, w: Float, h: Float): LayoutParams =
        LayoutParams(LanDeckSpec.actual(w), LanDeckSpec.actual(h)).apply {
            leftMargin = LanDeckSpec.actual(x)
            topMargin = LanDeckSpec.actual(y)
        }
}
