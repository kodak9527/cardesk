package com.cardesk.launcher.ui.pages

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cardesk.launcher.core.GlassDrawable
import com.cardesk.launcher.core.Palette
import com.cardesk.launcher.core.Shape
import com.cardesk.launcher.core.Skin
import com.cardesk.launcher.ui.Ui
import com.cardesk.launcher.ui.widget.BackgroundView
import com.cardesk.launcher.vehicle.VehicleInfo
import java.util.Locale

class LanEnergyPage(context: Context, private val pal: Palette) : FrameLayout(context) {
    var onClose: (() -> Unit)? = null
    var onOpenVehicle: (() -> Unit)? = null

    private val electricKmView: TextView
    private val electricPctView: TextView
    private val fuelKmView: TextView
    private val fuelPctView: TextView
    private val totalKmView: TextView
    private val odometerView: TextView
    private val tripKmView: TextView
    private val tripTimeView: TextView
    private val avgFuelView: TextView
    private val fuelLitersView: TextView
    private val batteryVoltageView: TextView
    private val coolantView: TextView
    private val flowView: EnergyFlowView
    private val electricBar = BarView(context)
    private val fuelBar = BarView(context)

    init {
        val pageFill = if (pal.night) 0xFF171E26.toInt() else 0xFFFFFFFF.toInt()
        addView(
            BackgroundView(context).apply {
                palette = this@LanEnergyPage.pal
                isClickable = true
                setOnClickListener { onClose?.invoke() }
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        val panel = FrameLayout(context).apply {
            isClickable = true
            setOnClickListener { }
            background = GlassDrawable(28f, pageFill, Skin.GLASS_STROKE, true, true)
        }
        addView(panel, Ui.frame(1836, 880, Gravity.TOP or Gravity.START, 44, 67))

        panel.addView(Ui.text(context, "能量中心", 28f, Skin.TEXT, bold = true), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 32, 28))
        panel.addView(
            Ui.text(context, "增程能量流 · 实时", 14f, Skin.TEXT_DIM),
            Ui.frame(220, 24, Gravity.TOP or Gravity.START, 182, 32),
        )
        val close = Ui.text(context, "关闭", 20f, Skin.TEXT).apply {
            gravity = Gravity.CENTER
            background = Ui.round(pal.surface, Shape.PILL, 1f, Skin.GLASS_STROKE)
            isClickable = true
            setOnClickListener { onClose?.invoke() }
        }
        panel.addView(close, Ui.frame(108, 60, Gravity.TOP or Gravity.END, 36, 24).apply { rightMargin = 32 })

        val left = card()
        panel.addView(left, Ui.frame(490, 786, Gravity.TOP or Gravity.START, 32, 81))
        left.addView(Ui.text(context, "续航", 18f, Skin.TEXT_SOFT), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 26, 22))

        left.addView(Ui.text(context, "电池续航", 15f, Skin.TEXT_DIM), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 26, 68))
        electricKmView = Ui.text(context, "--", 64f, Skin.TEXT, bold = true)
        left.addView(electricKmView, Ui.frame(300, 82, Gravity.TOP or Gravity.START, 22, 92))
        left.addView(Ui.text(context, "km", 24f, Skin.TEXT_DIM), Ui.frame(60, 40, Gravity.TOP or Gravity.START, 320, 122))
        electricPctView = Ui.text(context, "--%", 18f, Skin.ACCENT, bold = true)
        left.addView(electricPctView, Ui.frame(160, 30, Gravity.TOP or Gravity.END, 30, 76).apply { rightMargin = 26 })
        electricBar.configure(pal.accent)
        left.addView(electricBar, Ui.frame(438, 16, Gravity.TOP or Gravity.START, 26, 182))

        left.addView(divider(), Ui.frame(438, 1, Gravity.TOP or Gravity.START, 26, 236))

        left.addView(Ui.text(context, "燃油续航", 15f, Skin.TEXT_DIM), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 26, 262))
        fuelKmView = Ui.text(context, "--", 64f, Skin.TEXT, bold = true)
        left.addView(fuelKmView, Ui.frame(300, 82, Gravity.TOP or Gravity.START, 22, 286))
        left.addView(Ui.text(context, "km", 24f, Skin.TEXT_DIM), Ui.frame(60, 40, Gravity.TOP or Gravity.START, 320, 316))
        fuelPctView = Ui.text(context, "--%", 18f, Skin.OK, bold = true)
        left.addView(fuelPctView, Ui.frame(160, 30, Gravity.TOP or Gravity.END, 30, 270).apply { rightMargin = 26 })
        fuelBar.configure(pal.ok)
        left.addView(fuelBar, Ui.frame(438, 16, Gravity.TOP or Gravity.START, 26, 376))

        left.addView(divider(), Ui.frame(438, 1, Gravity.TOP or Gravity.START, 26, 430))

        left.addView(Ui.text(context, "综合续航", 15f, Skin.TEXT_DIM), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 26, 456))
        totalKmView = Ui.text(context, "-- km", 54f, Skin.ACCENT, bold = true)
        left.addView(totalKmView, Ui.frame(438, 74, Gravity.TOP or Gravity.START, 24, 488))

        left.addView(
            Ui.text(context, "电量与油量来自车辆实时信号，续航随驾驶与空调状态变化。", 13f, Skin.TEXT_DIM),
            Ui.frame(438, 52, Gravity.BOTTOM or Gravity.START, 26, 24).apply { bottomMargin = 26 },
        )

        val center = card()
        panel.addView(center, Ui.frame(760, 470, Gravity.TOP or Gravity.START, 548, 81))
        flowView = EnergyFlowView(context, pal)
        center.addView(flowView, Ui.frame(712, 380, Gravity.TOP or Gravity.START, 24, 62))
        center.addView(Ui.text(context, "能量流", 18f, Skin.TEXT_SOFT), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 26, 20))

        val trip = card()
        panel.addView(trip, Ui.frame(760, 292, Gravity.TOP or Gravity.START, 548, 575))
        trip.addView(Ui.text(context, "行程与能耗", 18f, Skin.TEXT_SOFT), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 26, 20))
        tripKmView = statCell(trip, "本次行程", 26, 66)
        tripTimeView = statCell(trip, "行程时长", 268, 66)
        avgFuelView = statCell(trip, "平均油耗", 510, 66)
        odometerView = statCell(trip, "总里程", 26, 158)
        fuelLitersView = statCell(trip, "剩余油量", 268, 158)
        batteryVoltageView = statCell(trip, "12V 电瓶", 510, 158)

        val right = card()
        panel.addView(right, Ui.frame(466, 786, Gravity.TOP or Gravity.START, 1334, 81))
        right.addView(Ui.text(context, "补能与能耗", 18f, Skin.TEXT_SOFT), Ui.frame(-2, -2, Gravity.TOP or Gravity.START, 26, 22))
        coolantView = infoRow(right, "冷却液保养剩余", 26, 76)
        infoRow(right, "增程模式", 26, 146, "燃油发电 · 电池驱动")
        infoRow(right, "能量回收", 26, 216, "制动与滑行回收")
        infoRow(right, "空调能耗", 26, 286, "实时计入续航")
        val openVehicle = Ui.text(context, "查看车辆详情", 18f, Skin.ACCENT).apply {
            gravity = Gravity.CENTER
            background = Ui.round(pal.accentSoft, Shape.PILL, 1f, Skin.GLASS_STROKE)
            isClickable = true
            setOnClickListener { onOpenVehicle?.invoke() }
        }
        right.addView(openVehicle, Ui.frame(410, 64, Gravity.TOP or Gravity.START, 28, 680))
    }

    private fun card(): FrameLayout = FrameLayout(context).apply {
        background = Ui.round(pal.withAlpha(pal.surfaceStrong, 0xFF), Shape.CARD, 1f, Skin.GLASS_STROKE)
    }

    private fun divider(): View = View(context).apply {
        setBackgroundColor(pal.withAlpha(pal.textFaint, 0x22))
    }

    private fun statCell(parent: FrameLayout, label: String, left: Int, top: Int): TextView {
        parent.addView(Ui.text(context, label, 14f, Skin.TEXT_DIM), Ui.frame(220, 24, Gravity.TOP or Gravity.START, left, top))
        val value = Ui.text(context, "--", 26f, Skin.TEXT, bold = true)
        parent.addView(value, Ui.frame(226, 44, Gravity.TOP or Gravity.START, left, top + 26))
        return value
    }

    private fun infoRow(parent: FrameLayout, label: String, left: Int, top: Int, value: String = "--"): TextView {
        parent.addView(Ui.text(context, label, 15f, Skin.TEXT_DIM), Ui.frame(260, 28, Gravity.TOP or Gravity.START, left, top))
        val v = Ui.text(context, value, 18f, Skin.TEXT, bold = true)
        parent.addView(v, Ui.frame(260, 34, Gravity.TOP or Gravity.START, left, top + 26))
        parent.addView(View(context).apply { setBackgroundColor(pal.withAlpha(pal.textFaint, 0x1A)) }, Ui.frame(410, 1, Gravity.TOP or Gravity.START, left, top + 76))
        return v
    }

    fun bind(info: VehicleInfo) {
        val e = info.netaEnergy
        val eKm = e?.electricKm
        val fKm = e?.fuelKm
        val bPct = e?.batteryPct
        val fPct = e?.fuelPct
        electricKmView.text = eKm?.toString() ?: "--"
        electricPctView.text = bPct?.let { "$it%" } ?: "--%"
        electricBar.setFraction((bPct ?: 0) / 100f)
        fuelKmView.text = fKm?.toString() ?: "--"
        fuelPctView.text = fPct?.let { "$it%" } ?: "--%"
        fuelBar.setFraction((fPct ?: 0) / 100f)
        totalKmView.text = e?.totalKm?.let { "$it km" } ?: (info.rangeKm.takeIf { it > 0 }?.let { "$it km" } ?: "-- km")
        odometerView.text = (e?.odometer ?: info.odometerKm.takeIf { it > 0 })?.let { "$it km" } ?: "--"
        tripKmView.text = info.tripKm?.let { String.format(Locale.US, "%.1f km", it) } ?: "--"
        tripTimeView.text = info.tripDurationMs?.let { formatDuration(it) } ?: "--"
        avgFuelView.text = info.avgFuelConsumption?.let { String.format(Locale.US, "%.1f L/100km", it) } ?: "--"
        fuelLitersView.text = info.fuelLiters?.let { String.format(Locale.US, "%.1f L", it) } ?: "--"
        batteryVoltageView.text = info.batteryVoltage?.let { String.format(Locale.US, "%.1f V", it) } ?: "--"
        coolantView.text = info.netaCoolantRemainKm?.let { "$it km" } ?: "--"
        flowView.setState(eKm, fKm, info.gear, info.speedKmh, info.netaEnergy?.batteryPct)
    }

    private fun formatDuration(ms: Double): String {
        val totalMin = (ms / 60000.0).toInt().coerceAtLeast(0)
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h}小时${m}分" else "${m}分钟"
    }
}

private class BarView(context: Context) : View(context) {
    private var fraction = 0f
    private var color = 0xFF0860EA.toInt()
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG)

    fun configure(c: Int) {
        color = c
        invalidate()
    }

    fun setFraction(f: Float) {
        val next = f.coerceIn(0f, 1f)
        if (next != fraction) {
            fraction = next
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = h / 2f
        bg.color = 0x1F526880
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, bg)
        if (fraction > 0f) {
            fg.color = color
            canvas.drawRoundRect(0f, 0f, (width * fraction).coerceAtLeast(h), h, r, r, fg)
        }
    }
}

private class EnergyFlowView(context: Context, private val pal: Palette) : View(context) {
    private var electricKm: Int? = null
    private var fuelKm: Int? = null
    private var gear: String = "P"
    private var speed: Int = 0
    private var soc: Int? = null

    fun setState(electricKm: Int?, fuelKm: Int?, gear: String, speed: Int, soc: Int?) {
        this.electricKm = electricKm
        this.fuelKm = fuelKm
        this.gear = gear
        this.speed = speed
        this.soc = soc
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val text = if (pal.night) 0xFFEDF4FF.toInt() else 0xFF161A24.toInt()
        val dim = if (pal.night) 0xFFB1C1D9.toInt() else 0xFF535B6C.toInt()
        val accent = pal.accent
        val ok = pal.ok
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }

        val battery = RectF(w * 0.07f, h * 0.30f, w * 0.30f, h * 0.68f)
        val engine = RectF(w * 0.70f, h * 0.30f, w * 0.93f, h * 0.68f)
        val motor = RectF(w * 0.385f, h * 0.08f, w * 0.615f, h * 0.40f)
        val wheels = RectF(w * 0.385f, h * 0.62f, w * 0.615f, h * 0.92f)

        fun node(r: RectF, fill: Int, title: String, sub: String, active: Boolean) {
            canvas.drawRoundRect(r, 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (pal.night) 0x331B2638 else 0x99FFFFFF.toInt()
                style = Paint.Style.FILL
            })
            line.color = if (active) accent else (if (pal.night) 0x55B1C1D9 else 0x40526880)
            canvas.drawRoundRect(r, 22f, 22f, line)
            tp.color = text
            tp.textSize = 27f
            canvas.drawText(title, r.centerX(), r.centerY() - 2f, tp)
            tp.color = dim
            tp.textSize = 18f
            canvas.drawText(sub, r.centerX(), r.centerY() + 30f, tp)
        }

        node(battery, accent, "动力电池", soc?.let { "$it%" } ?: "云端 SOC", true)
        node(engine, ok, "增程器", fuelKm?.let { "油 $it km" } ?: "燃油", fuelKm != null)
        node(motor, accent, "驱动电机", "${gear.ifBlank { "P" }} · ${speed} km/h", true)
        node(wheels, dim, "车轮", if (speed > 0) "行驶中" else "静止", false)

        line.color = accent
        canvas.drawLine(battery.right, battery.centerY(), motor.left, motor.centerY(), line)
        line.color = ok
        canvas.drawLine(engine.left, engine.centerY(), motor.right, motor.centerY(), line)
        line.color = if (speed > 0) accent else dim
        canvas.drawLine(motor.centerX(), motor.bottom, wheels.centerX(), wheels.top, line)

        val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        fun triangle(cx: Float, cy: Float, dir: Float) {
            val p = Path().apply {
                moveTo(cx + dir * 10f, cy)
                lineTo(cx - dir * 6f, cy - 7f)
                lineTo(cx - dir * 6f, cy + 7f)
                close()
            }
            canvas.drawPath(p, arrow)
        }
        arrow.color = ok
        triangle((engine.left + motor.right) / 2f, (battery.centerY() + engine.centerY()) / 2f, -1f)
        arrow.color = accent
        triangle((battery.right + motor.left) / 2f, (battery.centerY() + motor.centerY()) / 2f, 1f)
    }
}
