package com.cardesk.launcher.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.cardesk.launcher.vehicle.NetaLGateway
import com.cardesk.launcher.vehicle.VehicleController
import com.cardesk.launcher.vehicle.VehicleInfo
import com.cardesk.launcher.vehicle.VehicleSignalSampler

/** 仅使用原车分屏留下的垂直空间，保持主画布与触摸坐标等比。 */
internal class NetaStrip(
    context: Context,
    openEnergy: () -> Unit,
    enterFullscreen: () -> Unit,
) : LinearLayout(context) {
    private val titles = listOf("综合续航 · km","纯电续航 · km","燃油续航 · km","行驶状态")
    private val details = mutableListOf<TextView>()
    private val values = titles.map { title ->
        val cell = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(if (title == titles.first()) 65 else 32,0,12,0)
            background = GradientDrawable().apply {
                cornerRadius = 24f
                setColor(0x99111926.toInt())
            }
        }
        addView(cell,LayoutParams(0,-1,1f).apply { setMargins(8,12,8,12) })
        cell.addView(TextView(context).apply {
            text = title
            setTextSize(0,20f)
            setTextColor(0xffc1cedd.toInt())
        })
        val value = TextView(context).also {
            it.text = "—"
            it.setTextSize(0,if (title == titles.last()) 28f else 42f)
            it.setTextColor(when (title) {
                titles[1] -> 0xff63e6c0.toInt()
                titles[2] -> 0xffffc67a.toInt()
                else -> -1
            })
            cell.addView(it)
        }
        val detail = TextView(context).apply {
            setTextSize(0,21f)
            setTextColor(when (title) {
                titles[1] -> 0xff63e6c0.toInt()
                titles[2] -> 0xffffc67a.toInt()
                else -> 0xffc1cedd.toInt()
            })
        }
        details.add(detail)
        cell.addView(detail)
        value
    }
    init {
        setPadding(20,8,20,8)
        // 哪吒 L 原厂分屏协议入口：进入全屏（隐藏原厂左栏，保留原厂底部状态栏）。
        addView(TextView(context).apply {
            text = "进入全屏"
            setTextSize(0, 24f)
            gravity = Gravity.CENTER
            setTextColor(0xffe6f0fa.toInt())
            background = GradientDrawable().apply {
                cornerRadius = 24f
                setColor(0x99111926.toInt())
            }
            setOnClickListener { enterFullscreen() }
        }, LayoutParams(136, -1).apply { setMargins(8, 12, 8, 12) })
        for (i in 0..2) getChildAt(i).setOnClickListener { openEnergy() }
        getChildAt(3).setOnClickListener {
            val activity = context as? android.app.Activity ?: return@setOnClickListener
            val missing = listOf("android.car.permission.CAR_SPEED","android.car.permission.CAR_ENERGY")
                .filter { context.checkSelfPermission(it) != 0 }
            if (missing.isNotEmpty()) activity.requestPermissions(missing.toTypedArray(), 7132)
        }
    }

    fun update(info: VehicleInfo, night: Boolean) {
        val gateway = runCatching { VehicleController.gateway as? NetaLGateway }.getOrNull()
        val sample = gateway?.readings?.takeIf { SystemClock.elapsedRealtime() - it.time < 5000 }
        val fresh = gateway != null && info.source == gateway.displayName && VehicleSignalSampler.snapshotAgeMs() < 5000
        val energy = if (fresh) info.netaEnergy else null
        values[0].text = energy?.totalKm?.toString() ?: "—"
        values[1].text = energy?.electricKm?.toString() ?: "—"
        values[2].text = energy?.fuelKm?.toString() ?: "—"
        values[3].text = if (fresh) "${info.gear}   ${sample?.speed ?: "—"} km/h" else "—"
        details[0].text = "原厂能量流  ›"
        details[1].text = energy?.batteryPct?.let { "电量  $it%" } ?: "查看原厂电量  ›"
        details[2].text = energy?.fuelPct?.let { "油量  $it%" } ?: "油量  —"
        details[3].text = when {
            context.checkSelfPermission("android.car.permission.CAR_SPEED") != 0 -> "点击授权"
            fresh && info.ambientTemp.isFinite() -> "车外  ${info.ambientTemp}℃"
            else -> "车外  —"
        }
        values[3].setTextColor(if (night) 0xff86e5ce.toInt() else 0xffb9fff1.toInt())
    }
}