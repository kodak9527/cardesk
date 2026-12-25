package com.cardesk.launcher.ui.pages

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.roundToInt

internal class LanDeckStyle(val night: Boolean) {
    val text = if (night) 0xFFEDF4FF.toInt() else 0xFF161A24.toInt()
    val muted = if (night) 0xFFB1C1D9.toInt() else 0xFF535B6C.toInt()
    val faint = if (night) 0xFFA1B4CE.toInt() else 0xFF526880.toInt()
    val accent = if (night) 0xFF76B3FF.toInt() else 0xFF0860EA.toInt()
    val onAccent = if (night) 0xFF0B2040.toInt() else 0xFFFFFFFF.toInt()
    val onInk = if (night) 0xFF132642.toInt() else 0xFFFFFFFF.toInt()
    val ok = if (night) 0xFF61E0B9.toInt() else 0xFF087959.toInt()
    val battery = if (night) 0xFF4ADCAC.toInt() else 0xFF11AC7D.toInt()
    val warn = if (night) 0xFFFFC67D.toInt() else 0xFFA75409.toInt()
    val danger = if (night) 0xFFFF8895.toInt() else 0xFFC43344.toInt()
    val turn = if (night) 0xFF7CE9CD.toInt() else 0xFF74F3C5.toInt()
    val guide = if (night) 0xFF134637.toInt() else 0xFF12634E.toInt()
    val route = if (night) 0xFF449BFF.toInt() else 0xFF2888FD.toInt()

    val glassR: Int
    val glassG: Int
    val glassB: Int
    val alphaCard: Float
    val alphaDock: Float
    val alphaBar: Float
    val alphaModal: Float
    val alphaSheet: Float

    val border: Int
    val rim: Int
    val shine: Int
    val halo: Int
    val glow: Int
    val tint: Int
    val surface: Int
    val solid: Int
    val subtle: Int
    val divider: Int
    val scrim: Int
    val land: Int
    val river: Int
    val horizon: Int
    val cityColor: Int
    val roadFar: Int
    val road: Int
    val ground: Int
    val rail: Int
    val laneLine: Int
    val roadEdge: Int
    val carLight: Int
    val carDark: Int
    val sign: Int
    val signText: Int

    init {
        if (night) {
            glassR = 27; glassG = 38; glassB = 56
            alphaCard = 0.80f; alphaDock = 0.78f; alphaBar = 0.55f; alphaModal = 0.97f; alphaSheet = 0.91f
            border = rgba(182, 213, 255, 0.19f)
            rim = rgba(222, 239, 255, 0.27f)
            shine = rgba(149, 189, 240, 0.10f)
            halo = rgba(59, 105, 166, 0.34f)
            glow = rgba(83, 156, 255, 0.38f)
            tint = rgba(115, 180, 255, 0.19f)
            surface = rgba(152, 188, 243, 0.12f)
            solid = 0xFF182842.toInt()
            subtle = rgba(170, 202, 252, 0.09f)
            divider = rgba(192, 212, 242, 0.17f)
            scrim = rgba(2, 7, 18, 0.47f)
            land = 0xFF233349.toInt()
            river = 0xFF123050.toInt()
            horizon = 0xFF162548.toInt()
            cityColor = 0xFF293C53.toInt()
            roadFar = 0xFF3C526E.toInt()
            road = 0xFF1C2E49.toInt()
            ground = 0xFF152440.toInt()
            rail = 0xFF63819E.toInt()
            laneLine = 0xFF8BA7C5.toInt()
            roadEdge = 0xFFC29257.toInt()
            carLight = 0xFF97AECB.toInt()
            carDark = 0xFF485C76.toInt()
            sign = 0xFFDCE6F6.toInt()
            signText = 0xFF131E2B.toInt()
        } else {
            glassR = 249; glassG = 250; glassB = 254
            alphaCard = 0.78f; alphaDock = 0.76f; alphaBar = 0.34f; alphaModal = 0.96f; alphaSheet = 0.89f
            border = rgba(255, 255, 255, 0.62f)
            rim = rgba(255, 255, 255, 0.85f)
            shine = rgba(255, 255, 255, 0.36f)
            halo = rgba(255, 255, 255, 0.78f)
            glow = rgba(47, 124, 242, 0.18f)
            tint = rgba(36, 106, 227, 0.12f)
            surface = rgba(255, 255, 255, 0.57f)
            solid = 0xFFF0F6FC.toInt()
            subtle = rgba(37, 70, 107, 0.075f)
            divider = rgba(41, 75, 113, 0.17f)
            scrim = rgba(14, 30, 57, 0.26f)
            land = 0xFFE7E9EE.toInt()
            river = 0xFFABD9F5.toInt()
            horizon = 0xFFBCD9FA.toInt()
            cityColor = 0xFFE5E8EE.toInt()
            roadFar = 0xFFE9ECF4.toInt()
            road = 0xFFC7CFDC.toInt()
            ground = 0xFFF1F4FA.toInt()
            rail = 0xFFACB6C7.toInt()
            laneLine = 0xFFFFFFFF.toInt()
            roadEdge = 0xFFF4C36C.toInt()
            carLight = 0xFFF8F9FC.toInt()
            carDark = 0xFF7F889A.toInt()
            sign = 0xFFFFFFFF.toInt()
            signText = 0xFF131E2B.toInt()
        }
    }

    fun glassColor(alpha: Float = alphaCard): Int = rgba(glassR, glassG, glassB, alpha)

    companion object {
        fun rgba(r: Int, g: Int, b: Int, a: Float): Int =
            Color.argb((a.coerceIn(0f, 1f) * 255f).roundToInt(), r, g, b)

        fun alpha(color: Int, a: Float): Int =
            (color and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255f).roundToInt() shl 24)
    }
}

internal object LanDraw {
    fun fill(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    fun stroke(width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    fun text(size: Float, color: Int, bold: Boolean = false, medium: Boolean = false, mono: Boolean = false): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = when {
                bold -> Typeface.create("sans-serif", Typeface.BOLD)
                medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
                mono -> Typeface.create("sans-serif", Typeface.NORMAL)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
            if (mono) fontFeatureSettings = "tnum"
        }

    fun roundRect(r: RectF, radius: Float): Path = Path().apply {
        addRoundRect(r, radius, radius, Path.Direction.CW)
    }

    fun stackedPath(w: Float, h: Float, top: Float, bottom: Float): Path = Path().apply {
        addRoundRect(
            RectF(0f, 0f, w, h),
            floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom),
            Path.Direction.CW,
        )
    }

    fun card(
        canvas: Canvas,
        w: Float,
        h: Float,
        s: LanDeckStyle,
        topRadius: Float = 17f,
        bottomRadius: Float = 17f,
        alpha: Float = s.alphaCard,
        warm: Boolean = false,
        stroke: Boolean = true,
    ) {
        val rect = RectF(0f, 0f, w, h)
        val path = stackedPath(w, h, topRadius, bottomRadius)
        if (stroke) {
            val shadow = fill().apply { color = if (s.night) 0x3D000000 else 0x142B3B55 }
            canvas.save()
            canvas.translate(0f, if (s.night) 10f else 6f)
            canvas.drawPath(path, shadow)
            canvas.restore()
        }
        val body = fill().apply {
            color = s.glassColor(alpha)
        }
        canvas.drawPath(path, body)
        canvas.save()
        canvas.clipPath(path)
        val sheen = fill().apply {
            shader = LinearGradient(
                0f, 0f, w * 0.55f, h,
                intArrayOf(LanDeckStyle.alpha(s.shine, if (s.night) 0.9f else 0.85f), 0x00FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.36f, 1f), Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, sheen)
        if (warm) {
            val warmPaint = fill().apply {
                shader = LinearGradient(
                    0f, h, w * 0.55f, 0f,
                    intArrayOf(if (s.night) 0x28F68B62 else 0x24F4AF97, 0x00FFFFFF),
                    floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(rect, warmPaint)
        }
        canvas.restore()
        if (stroke) {
            val borderPaint = stroke(1f).apply { color = s.border }
            canvas.drawPath(path, borderPaint)
            val rimPaint = stroke(1.2f).apply {
                shader = LinearGradient(
                    0f, 0f, w, 0f,
                    intArrayOf(s.rim, LanDeckStyle.alpha(s.rim, 0.18f), LanDeckStyle.alpha(s.rim, 0.05f)),
                    floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP,
                )
            }
            canvas.save()
            canvas.translate(0f, 0.6f)
            canvas.drawLine(topRadius, 0.6f, w - topRadius, 0.6f, rimPaint)
            canvas.restore()
        }
    }

    fun pill(canvas: Canvas, rect: RectF, color: Int) {
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, fill().apply { this.color = color })
    }

    fun textWidth(p: Paint, text: String): Float = p.measureText(text)

    fun fitText(text: String, p: Paint, maxWidth: Float): String {
        if (p.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && p.measureText(text.substring(0, end) + "…") > maxWidth) end--
        return text.substring(0, end) + "…"
    }

    fun glassButton(canvas: Canvas, rect: RectF, s: LanDeckStyle, active: Boolean = false, alpha: Float = s.alphaSheet) {
        val fillColor = if (active) s.tint else s.glassColor(alpha)
        canvas.drawRoundRect(rect, 11f, 11f, fill().apply { color = fillColor })
        canvas.drawRoundRect(rect, 11f, 11f, stroke(1f).apply { color = if (active) LanDeckStyle.alpha(s.accent, 0.45f) else s.border })
    }

    fun radial(canvas: Canvas, cx: Float, cy: Float, radius: Float, colorCenter: Int, colorEdge: Int, rect: RectF) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, radius, colorCenter, colorEdge, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(rect, paint)
    }
}

internal object LanIcons {
    fun draw(canvas: Canvas, key: String, cx: Float, cy: Float, size: Float, color: Int, width: Float = 1.8f) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }
        val k = size / 24f
        fun x(v: Float) = cx + (v - 12f) * k
        fun y(v: Float) = cy + (v - 12f) * k
        fun path(block: Path.() -> Unit) {
            val path = Path().apply(block)
            canvas.drawPath(path, p)
        }
        when (key) {
            "home" -> {
                path {
                    moveTo(x(3f), y(11f)); lineTo(x(12f), y(3f)); lineTo(x(21f), y(11f))
                    lineTo(x(21f), y(20f)); lineTo(x(14.5f), y(20f)); lineTo(x(14.5f), y(14f))
                    lineTo(x(9.5f), y(14f)); lineTo(x(9.5f), y(20f)); lineTo(x(3f), y(20f)); close()
                }
            }
            "camera" -> {
                canvas.drawRoundRect(RectF(x(3f), y(6f), x(15f), y(18f)), 2.5f * k, 2.5f * k, p)
                path {
                    moveTo(x(15f), y(10f)); lineTo(x(21f), y(6.5f)); lineTo(x(21f), y(17.5f))
                    lineTo(x(15f), y(14f))
                }
            }
            "pointer" -> {
                path {
                    moveTo(x(12f), y(3f)); lineTo(x(19f), y(20f)); lineTo(x(12f), y(16f))
                    lineTo(x(5f), y(20f)); close()
                }
            }
            "car" -> {
                path {
                    moveTo(x(4f), y(14f)); lineTo(x(5.5f), y(9f)); quadTo(x(6.3f), y(7f), x(8.5f), y(7f))
                    lineTo(x(15.5f), y(7f)); quadTo(x(17.7f), y(7f), x(18.5f), y(9f)); lineTo(x(20f), y(14f));
                    lineTo(x(20f), y(18f)); lineTo(x(17f), y(18f)); moveTo(x(4f), y(18f)); lineTo(x(4f), y(14f)); close()
                }
                canvas.drawCircle(x(7.5f), y(18f), 1.8f * k, p)
                canvas.drawCircle(x(16.5f), y(18f), 1.8f * k, p)
                path { moveTo(x(7f), y(12f)); lineTo(x(17f), y(12f)) }
            }
            "console" -> {
                canvas.drawRoundRect(RectF(x(3f), y(5f), x(21f), y(10.5f)), 2.7f * k, 2.7f * k, p)
                canvas.drawRoundRect(RectF(x(3f), y(13.5f), x(21f), y(19f)), 2.7f * k, 2.7f * k, p)
                canvas.drawCircle(x(8f), y(7.7f), 1.25f * k, p)
                canvas.drawCircle(x(16f), y(16.2f), 1.25f * k, p)
            }
            "apps" -> {
                for (r in 0..1) for (c in 0..1) {
                    val l = x(if (c == 0) 4f else 13.5f)
                    val t = y(if (r == 0) 4f else 13.5f)
                    canvas.drawRoundRect(RectF(l, t, l + 6.5f * k, t + 6.5f * k), 1.5f * k, 1.5f * k, p)
                }
            }
            "beam" -> {
                path {
                    moveTo(x(3f), y(9f)); lineTo(x(9f), y(9f)); quadTo(x(15f), y(9f), x(15f), y(13f))
                    quadTo(x(15f), y(16f), x(10f), y(16f)); lineTo(x(3f), y(16f)); close()
                    moveTo(x(17f), y(8f)); lineTo(x(21f), y(6f)); moveTo(x(17f), y(12f)); lineTo(x(21f), y(12f));
                    moveTo(x(17f), y(16f)); lineTo(x(21f), y(18f))
                }
            }
            "wheel" -> {
                canvas.drawCircle(x(12f), y(12f), 9f * k, p)
                canvas.drawCircle(x(12f), y(12f), 2.6f * k, p)
                path {
                    moveTo(x(12f), y(14.6f)); lineTo(x(12f), y(21f))
                    moveTo(x(9.6f), y(11f)); lineTo(x(3.4f), y(9f)); moveTo(x(14.4f), y(11f)); lineTo(x(20.6f), y(9f))
                }
            }
            "bell" -> {
                path {
                    moveTo(x(5f), y(17f)); cubicTo(x(7f), y(15f), x(7f), y(13f), x(7f), y(10f))
                    cubicTo(x(7f), y(6f), x(9f), y(4f), x(12f), y(4f))
                    cubicTo(x(15f), y(4f), x(17f), y(6f), x(17f), y(10f))
                    cubicTo(x(17f), y(13f), x(17f), y(15f), x(19f), y(17f)); close()
                    moveTo(x(10f), y(20f)); cubicTo(x(11f), y(21.5f), x(13f), y(21.5f), x(14f), y(20f))
                }
            }
            "mic" -> {
                canvas.drawRoundRect(RectF(x(9f), y(3f), x(15f), y(14f)), 3f * k, 3f * k, p)
                path {
                    moveTo(x(5.5f), y(11f)); cubicTo(x(5.5f), y(19f), x(18.5f), y(19f), x(18.5f), y(11f))
                    moveTo(x(12f), y(19f)); lineTo(x(12f), y(22f)); moveTo(x(8f), y(22f)); lineTo(x(16f), y(22f))
                }
            }
            "sound" -> {
                path {
                    moveTo(x(4f), y(9f)); lineTo(x(8f), y(9f)); lineTo(x(13f), y(5f)); lineTo(x(13f), y(19f))
                    lineTo(x(8f), y(15f)); lineTo(x(4f), y(15f)); close()
                    moveTo(x(16.5f), y(9f)); cubicTo(x(19f), y(10.5f), x(19f), y(13.5f), x(16.5f), y(15f))
                    moveTo(x(18.5f), y(6f)); cubicTo(x(23f), y(9f), x(23f), y(15f), x(18.5f), y(18f))
                }
            }
            "bt" -> {
                path {
                    moveTo(x(7f), y(7f)); lineTo(x(17f), y(17f)); lineTo(x(12f), y(21f)); lineTo(x(12f), y(3f))
                    lineTo(x(17f), y(7f)); lineTo(x(7f), y(17f))
                }
            }
            "sun" -> {
                canvas.drawCircle(x(12f), y(12f), 4f * k, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    path {
                        moveTo(x(12f + 7.3f * kotlin.math.cos(a).toFloat()), y(12f + 7.3f * kotlin.math.sin(a).toFloat()))
                        lineTo(x(12f + 9.8f * kotlin.math.cos(a).toFloat()), y(12f + 9.8f * kotlin.math.sin(a).toFloat()))
                    }
                }
            }
            "moon" -> {
                path {
                    moveTo(x(18f), y(15f)); cubicTo(x(13f), y(18f), x(7f), y(14f), x(8f), y(8f))
                    cubicTo(x(4f), y(13f), x(7f), y(21f), x(15f), y(20f))
                    cubicTo(x(17f), y(19f), x(18f), y(17f), x(18f), y(15f)); close()
                }
            }
            "signal" -> {
                val heights = floatArrayOf(4f, 8f, 12f, 16f)
                for (i in heights.indices) {
                    val l = x(4f + i * 4.8f)
                    canvas.drawLine(l, y(20f), l, y(20f - heights[i]), p)
                }
            }
            "wifi" -> {
                path {
                    moveTo(x(3.5f), y(9f)); cubicTo(x(9f), y(4f), x(15f), y(4f), x(20.5f), y(9f))
                    moveTo(x(6.5f), y(12.5f)); cubicTo(x(10f), y(9f), x(14f), y(9f), x(17.5f), y(12.5f))
                    moveTo(x(9.5f), y(16f)); cubicTo(x(11f), y(14.5f), x(13f), y(14.5f), x(14.5f), y(16f))
                }
                canvas.drawCircle(x(12f), y(19f), 1.1f * k, Paint(p).apply { style = Paint.Style.FILL })
            }
            "mirror" -> {
                path {
                    moveTo(x(4f), y(8f)); lineTo(x(14f), y(7f)); quadTo(x(19f), y(7f), x(19f), y(11f))
                    quadTo(x(19f), y(15f), x(14f), y(15f)); lineTo(x(5f), y(14f)); quadTo(x(3f), y(11f), x(4f), y(8f)); close()
                    moveTo(x(14f), y(15f)); lineTo(x(12f), y(20f)); lineTo(x(8f), y(21f))
                }
            }
            "fan" -> {
                canvas.drawCircle(x(12f), y(12f), 2f * k, p)
                for (i in 0 until 4) {
                    val a = Math.toRadians(i * 90.0 - 45.0)
                    val bx = 12f + 6.5f * kotlin.math.cos(a).toFloat()
                    val by = 12f + 6.5f * kotlin.math.sin(a).toFloat()
                    canvas.drawCircle(x(bx), y(by), 3.8f * k, p)
                }
            }
            "seat" -> {
                path {
                    moveTo(x(8f), y(4f)); quadTo(x(6f), y(4f), x(6.5f), y(7f)); lineTo(x(8f), y(14f))
                    quadTo(x(8.5f), y(16f), x(11f), y(16f)); lineTo(x(17f), y(16f))
                    lineTo(x(18f), y(20f)); lineTo(x(7.5f), y(20f)); quadTo(x(5f), y(19f), x(4.5f), y(16.5f)); close()
                }
            }
            "defrost" -> {
                path {
                    moveTo(x(4f), y(7f)); quadTo(x(12f), y(3f), x(20f), y(7f)); lineTo(x(18f), y(18f));
                    quadTo(x(12f), y(20f), x(6f), y(18f)); close()
                    moveTo(x(8f), y(7f)); cubicTo(x(10f), y(9f), x(6f), y(11f), x(8f), y(13f))
                    moveTo(x(12f), y(7f)); cubicTo(x(14f), y(9f), x(10f), y(11f), x(12f), y(13f))
                    moveTo(x(16f), y(7f)); cubicTo(x(18f), y(9f), x(14f), y(11f), x(16f), y(13f))
                }
            }
            "trunk" -> {
                path {
                    moveTo(x(3f), y(16f)); lineTo(x(5f), y(11f)); lineTo(x(8f), y(8f)); lineTo(x(17f), y(8f));
                    lineTo(x(21f), y(14f)); lineTo(x(21f), y(18f)); lineTo(x(3f), y(18f)); close()
                    moveTo(x(7f), y(8f)); lineTo(x(5f), y(4f)); moveTo(x(14f), y(8f)); lineTo(x(14f), y(12f))
                }
                canvas.drawCircle(x(7f), y(19f), 1.6f * k, p)
                canvas.drawCircle(x(17f), y(19f), 1.6f * k, p)
            }
            "fuel" -> {
                canvas.drawRoundRect(RectF(x(4f), y(6f), x(12f), y(20f)), 2f * k, 2f * k, p)
                path {
                    moveTo(x(6f), y(6f)); lineTo(x(6f), y(3f)); lineTo(x(10f), y(3f)); lineTo(x(10f), y(6f))
                    moveTo(x(12f), y(10f)); lineTo(x(16f), y(10f)); lineTo(x(16f), y(17f))
                    cubicTo(x(16f), y(20f), x(20f), y(20f), x(20f), y(16f)); lineTo(x(20f), y(8f)); lineTo(x(17f), y(5f))
                }
            }
            "ambient" -> {
                path {
                    moveTo(x(12f), y(3f)); cubicTo(x(8f), y(8f), x(7f), y(11f), x(8f), y(14f))
                    cubicTo(x(9f), y(17f), x(15f), y(17f), x(16f), y(14f))
                    cubicTo(x(17f), y(11f), x(16f), y(8f), x(12f), y(3f)); close()
                    moveTo(x(9f), y(20f)); lineTo(x(15f), y(20f)); moveTo(x(10.5f), y(22f)); lineTo(x(13.5f), y(22f))
                }
            }
            "energy" -> {
                path { moveTo(x(13f), y(2.5f)); lineTo(x(5f), y(13.5f)); lineTo(x(11f), y(13.5f)); lineTo(x(10f), y(21.5f)); lineTo(x(19f), y(10f)); lineTo(x(13f), y(10f)); close() }
            }
            "mode" -> {
                path {
                    moveTo(x(12f), y(4f)); lineTo(x(19f), y(20f)); lineTo(x(12f), y(16.5f)); lineTo(x(5f), y(20f)); close()
                }
                canvas.drawCircle(x(12f), y(12f), 9f * k, p)
            }
            "play" -> {
                val path = Path().apply {
                    moveTo(x(8f), y(5f)); lineTo(x(19f), y(12f)); lineTo(x(8f), y(19f)); close()
                }
                canvas.drawPath(path, Paint(p).apply { style = Paint.Style.FILL; strokeWidth = 0f })
            }
            "pause" -> {
                val fill = Paint(p).apply { style = Paint.Style.FILL; strokeWidth = 0f }
                canvas.drawRoundRect(RectF(x(6.5f), y(5f), x(10f), y(19f)), 1.2f * k, 1.2f * k, fill)
                canvas.drawRoundRect(RectF(x(14f), y(5f), x(17.5f), y(19f)), 1.2f * k, 1.2f * k, fill)
            }
            "next" -> {
                val fill = Paint(p).apply { style = Paint.Style.FILL; strokeWidth = 0f }
                canvas.drawPath(Path().apply { moveTo(x(6f), y(6f)); lineTo(x(15f), y(12f)); lineTo(x(6f), y(18f)); close() }, fill)
                canvas.drawRoundRect(RectF(x(16f), y(6f), x(18.5f), y(18f)), 1f * k, 1f * k, fill)
            }
            "prev" -> {
                val fill = Paint(p).apply { style = Paint.Style.FILL; strokeWidth = 0f }
                canvas.drawPath(Path().apply { moveTo(x(18f), y(6f)); lineTo(x(9f), y(12f)); lineTo(x(18f), y(18f)); close() }, fill)
                canvas.drawRoundRect(RectF(x(5.5f), y(6f), x(8f), y(18f)), 1f * k, 1f * k, fill)
            }
            "music" -> {
                path {
                    moveTo(x(9f), y(18f)); lineTo(x(9f), y(6f)); lineTo(x(18f), y(4f)); lineTo(x(18f), y(16f))
                }
                canvas.drawCircle(x(6.5f), y(18f), 2.7f * k, p)
                canvas.drawCircle(x(15.5f), y(16f), 2.7f * k, p)
            }
            "turn" -> {
                path {
                    moveTo(x(7f), y(20f)); lineTo(x(7f), y(11f)); cubicTo(x(7f), y(7f), x(9f), y(6f), x(12f), y(6f));
                    lineTo(x(18f), y(6f)); moveTo(x(14.5f), y(2.5f)); lineTo(x(18f), y(6f)); lineTo(x(14.5f), y(9.5f))
                }
            }
            "turnLeft" -> {
                path {
                    moveTo(x(17f), y(20f)); lineTo(x(17f), y(11f)); cubicTo(x(17f), y(7f), x(15f), y(6f), x(12f), y(6f));
                    lineTo(x(6f), y(6f)); moveTo(x(9.5f), y(2.5f)); lineTo(x(6f), y(6f)); lineTo(x(9.5f), y(9.5f))
                }
            }
            "straight" -> {
                path { moveTo(x(12f), y(21f)); lineTo(x(12f), y(4f)); moveTo(x(7f), y(9f)); lineTo(x(12f), y(4f)); lineTo(x(17f), y(9f)) }
            }
            "expand" -> {
                path {
                    moveTo(x(9f), y(4f)); lineTo(x(4f), y(4f)); lineTo(x(4f), y(9f))
                    moveTo(x(20f), y(15f)); lineTo(x(20f), y(20f)); lineTo(x(15f), y(20f))
                    moveTo(x(4f), y(4f)); lineTo(x(9.5f), y(9.5f)); moveTo(x(20f), y(20f)); lineTo(x(14.5f), y(14.5f))
                }
            }
            "search" -> {
                canvas.drawCircle(x(10.5f), y(10.5f), 6f * k, p)
                path { moveTo(x(15f), y(15f)); lineTo(x(21f), y(21f)) }
            }
            "layers" -> {
                path {
                    moveTo(x(12f), y(3f)); lineTo(x(21f), y(8f)); lineTo(x(12f), y(13f)); lineTo(x(3f), y(8f)); close()
                    moveTo(x(4f), y(12f)); lineTo(x(12f), y(17f)); lineTo(x(20f), y(12f))
                    moveTo(x(4f), y(16f)); lineTo(x(12f), y(21f)); lineTo(x(20f), y(16f))
                }
            }
            "plus" -> path { moveTo(x(12f), y(5f)); lineTo(x(12f), y(19f)); moveTo(x(5f), y(12f)); lineTo(x(19f), y(12f)) }
            "minus" -> path { moveTo(x(5f), y(12f)); lineTo(x(19f), y(12f)) }
            "locate" -> {
                canvas.drawCircle(x(12f), y(12f), 6f * k, p)
                canvas.drawCircle(x(12f), y(12f), 1.5f * k, Paint(p).apply { style = Paint.Style.FILL; strokeWidth = 0f })
                path {
                    moveTo(x(12f), y(2.5f)); lineTo(x(12f), y(6f)); moveTo(x(12f), y(18f)); lineTo(x(12f), y(21.5f))
                    moveTo(x(2.5f), y(12f)); lineTo(x(6f), y(12f)); moveTo(x(18f), y(12f)); lineTo(x(21.5f), y(12f))
                }
            }
            "check" -> path { moveTo(x(5f), y(12f)); lineTo(x(10f), y(17f)); lineTo(x(19f), y(7f)) }
            "chevronLeft" -> path { moveTo(x(15f), y(5f)); lineTo(x(8f), y(12f)); lineTo(x(15f), y(19f)) }
            "chevronRight" -> path { moveTo(x(9f), y(5f)); lineTo(x(16f), y(12f)); lineTo(x(9f), y(19f)) }
            "park" -> {
                canvas.drawCircle(x(12f), y(12f), 9f * k, p)
                val t = Paint(p).apply {
                    style = Paint.Style.FILL; strokeWidth = 0f; textAlign = Paint.Align.CENTER
                    textSize = 11f * k; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                }
                canvas.drawText("P", x(12f), y(16f), t)
            }
            "belt" -> {
                path {
                    moveTo(x(8f), y(4f)); cubicTo(x(12f), y(4f), x(12f), y(9f), x(8f), y(10f))
                    lineTo(x(7f), y(20f)); lineTo(x(17f), y(20f)); lineTo(x(14f), y(9f)); lineTo(x(11.5f), y(12f))
                }
            }
            "settings" -> {
                canvas.drawCircle(x(12f), y(12f), 3.2f * k, p)
                canvas.drawCircle(x(12f), y(12f), 7.2f * k, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val c = kotlin.math.cos(a).toFloat()
                    val s = kotlin.math.sin(a).toFloat()
                    canvas.drawLine(x(12f + c * 7.2f), y(12f + s * 7.2f), x(12f + c * 9.5f), y(12f + s * 9.5f), p)
                }
            }
            "window" -> {
                canvas.drawRoundRect(RectF(x(4f), y(5f), x(20f), y(19f)), 2.5f * k, 2.5f * k, p)
                path {
                    moveTo(x(12f), y(5f)); lineTo(x(12f), y(19f))
                    moveTo(x(4f), y(12f)); lineTo(x(20f), y(12f))
                }
            }
            "defrostRear" -> {
                canvas.drawRoundRect(RectF(x(4f), y(5f), x(20f), y(18f)), 2.5f * k, 2.5f * k, p)
                path {
                    moveTo(x(7f), y(8.5f)); lineTo(x(17f), y(8.5f))
                    moveTo(x(7f), y(12f)); lineTo(x(17f), y(12f))
                    moveTo(x(7f), y(15.5f)); lineTo(x(17f), y(15.5f))
                    moveTo(x(9f), y(20.5f)); lineTo(x(9.8f), y(18.2f))
                    moveTo(x(12f), y(20.5f)); lineTo(x(12.8f), y(18.2f))
                    moveTo(x(15f), y(20.5f)); lineTo(x(15.8f), y(18.2f))
                }
            }
            else -> {
                canvas.drawCircle(x(12f), y(12f), 8f * k, p)
            }
        }
    }
}
