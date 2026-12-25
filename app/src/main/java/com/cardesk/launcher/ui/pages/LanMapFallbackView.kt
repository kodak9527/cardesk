package com.cardesk.launcher.ui.pages

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader

internal class LanMapFallbackView(context: Context) : LanBaseView(context, 1038f, 746f) {
    var state: LanDeckState = LanDeckState()
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val s = LanDeckStyle(state.night)
        hits.clear()
        scaleCanvas(canvas)
        hit("map_open", 0f, 0f, baseW, baseH)

        val land = if (s.night) 0xFF1A2B43.toInt() else 0xFFE9EEF4.toInt()
        val block = if (s.night) 0xFF223650.toInt() else 0xFFDDE6EF.toInt()
        val road = if (s.night) 0xFF3B546F.toInt() else 0xFFFFFFFF.toInt()
        val casing = if (s.night) 0xFF142337.toInt() else 0xFFD2DCE7.toInt()
        val park = if (s.night) 0xFF1F4645.toInt() else 0xFFCFE8D8.toInt()
        val water = if (s.night) 0xFF10304F.toInt() else 0xFFAAD8F4.toInt()
        val label = if (s.night) 0xFFC7D9EF.toInt() else 0xFF53627A.toInt()

        canvas.drawRect(0f, 0f, baseW, baseH, LanDraw.fill().apply {
            shader = LinearGradient(0f, 0f, baseW, baseH, intArrayOf(land, block), null, Shader.TileMode.CLAMP)
        })

        val waterPath = Path().apply {
            moveTo(baseW * 0.66f, -10f)
            cubicTo(baseW * 0.78f, baseH * 0.16f, baseW * 0.62f, baseH * 0.28f, baseW * 0.72f, baseH * 0.42f)
            cubicTo(baseW * 0.82f, baseH * 0.55f, baseW * 0.97f, baseH * 0.52f, baseW + 20f, baseH * 0.66f)
            lineTo(baseW + 20f, -10f)
            close()
        }
        canvas.drawPath(waterPath, LanDraw.fill().apply { color = water })
        val parkPath = Path().apply {
            addRoundRect(RectF(baseW * 0.10f, baseH * 0.52f, baseW * 0.32f, baseH * 0.72f), 26f, 26f, Path.Direction.CW)
        }
        canvas.drawPath(parkPath, LanDraw.fill().apply { color = park })

        val blockPaint = LanDraw.fill().apply { color = LanDeckStyle.alpha(block, 0.85f) }
        val blocks = arrayOf(
            floatArrayOf(0.08f, 0.12f, 0.18f, 0.12f), floatArrayOf(0.30f, 0.10f, 0.24f, 0.16f),
            floatArrayOf(0.58f, 0.08f, 0.16f, 0.12f), floatArrayOf(0.36f, 0.32f, 0.14f, 0.16f),
            floatArrayOf(0.56f, 0.36f, 0.12f, 0.14f), floatArrayOf(0.78f, 0.62f, 0.14f, 0.18f),
            floatArrayOf(0.42f, 0.60f, 0.18f, 0.12f), floatArrayOf(0.10f, 0.78f, 0.22f, 0.12f),
            floatArrayOf(0.40f, 0.80f, 0.18f, 0.10f),
        )
        for (b in blocks) {
            canvas.drawRoundRect(
                RectF(b[0] * baseW, b[1] * baseH, (b[0] + b[2]) * baseW, (b[1] + b[3]) * baseH),
                12f, 12f, blockPaint,
            )
        }

        val roadCasing = LanDraw.stroke(18f).apply { color = casing }
        val roadFill = LanDraw.stroke(12f).apply { color = road }
        fun road(blockDraw: Path.() -> Unit) {
            val p = Path().apply(blockDraw)
            canvas.drawPath(p, roadCasing)
            canvas.drawPath(p, roadFill)
        }
        road {
            moveTo(-20f, baseH * 0.26f)
            cubicTo(baseW * 0.28f, baseH * 0.18f, baseW * 0.46f, baseH * 0.34f, baseW * 0.62f, baseH * 0.34f)
            cubicTo(baseW * 0.76f, baseH * 0.34f, baseW * 0.88f, baseH * 0.24f, baseW + 20f, baseH * 0.20f)
        }
        road {
            moveTo(baseW * 0.22f, -20f)
            cubicTo(baseW * 0.28f, baseH * 0.26f, baseW * 0.24f, baseH * 0.52f, baseW * 0.30f, baseH + 20f)
        }
        road {
            moveTo(baseW * 0.62f, -20f)
            cubicTo(baseW * 0.57f, baseH * 0.30f, baseW * 0.58f, baseH * 0.58f, baseW * 0.52f, baseH + 20f)
        }
        road {
            moveTo(-20f, baseH * 0.66f)
            cubicTo(baseW * 0.28f, baseH * 0.62f, baseW * 0.52f, baseH * 0.72f, baseW * 0.74f, baseH * 0.70f)
            cubicTo(baseW * 0.86f, baseH * 0.69f, baseW * 0.94f, baseH * 0.74f, baseW + 20f, baseH * 0.78f)
        }
        road {
            moveTo(baseW * 0.84f, baseH * 0.42f)
            cubicTo(baseW * 0.78f, baseH * 0.58f, baseW * 0.86f, baseH * 0.72f, baseW * 0.80f, baseH + 20f)
        }
        val minor = LanDraw.stroke(2.5f).apply { color = LanDeckStyle.alpha(road, 0.55f) }
        for (i in 0..5) {
            val y = baseH * (0.12f + i * 0.15f)
            canvas.drawLine(0f, y, baseW, y + 26f, minor)
        }

        val labelSmall = LanDraw.text(17f, label, medium = true)
        labelSmall.textAlign = Paint.Align.CENTER
        val city = state.city.ifBlank { "东莞" }.replace("市", "")
        canvas.drawText("$city · 松山湖", baseW * 0.45f, baseH * 0.44f, labelSmall)
        canvas.drawText("松山湖大道", baseW * 0.31f, baseH * 0.62f, labelSmall)
        canvas.drawText("新城路", baseW * 0.72f, baseH * 0.58f, labelSmall)
        canvas.drawText("鸿福路", baseW * 0.22f, baseH * 0.16f, labelSmall)
        canvas.drawText("东江", baseW * 0.90f, baseH * 0.36f, labelSmall)

        val badge = RectF(baseW * 0.5f - 32f, baseH * 0.46f - 30f, baseW * 0.5f + 32f, baseH * 0.46f + 34f)
        canvas.drawCircle(badge.centerX(), badge.centerY(), 36f, LanDraw.fill().apply { color = LanDeckStyle.alpha(s.accent, 0.18f) })
        canvas.drawCircle(badge.centerX(), badge.centerY(), 20f, LanDraw.fill().apply { color = s.accent })
        LanIcons.draw(canvas, "pointer", badge.centerX(), badge.centerY(), 22f, s.onAccent, 2.2f)

        val ctaW = 232f
        val cta = RectF(baseW / 2f - ctaW / 2f, baseH - 128f, baseW / 2f + ctaW / 2f, baseH - 76f)
        canvas.drawRoundRect(cta, 26f, 26f, LanDraw.fill().apply { color = s.glassColor(s.alphaSheet) })
        canvas.drawRoundRect(cta, 26f, 26f, LanDraw.stroke(1.2f).apply { color = LanBorder(s) })
        LanIcons.draw(canvas, "search", cta.left + 28f, cta.centerY(), 22f, s.accent, 2f)
        val ctaText = LanDraw.text(20f, s.text, medium = true)
        canvas.drawText("点击打开新高德地图", cta.left + 48f, cta.centerY() + 7f, ctaText)
        val hint = LanDraw.text(14f, s.muted)
        hint.textAlign = Paint.Align.CENTER
        canvas.drawText("导航与搜索在应用中完成，返回后自动回到桌面", baseW / 2f, baseH - 48f, hint)
        canvas.restore()
    }

    private fun LanBorder(s: LanDeckStyle): Int = s.border
}
