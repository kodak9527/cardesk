package com.cardesk.launcher.ui.dialogs

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.cardesk.launcher.core.Palette
import com.cardesk.launcher.core.Prefs
import com.cardesk.launcher.core.Shape
import com.cardesk.launcher.core.Skin
import com.cardesk.launcher.ui.Ui
import com.cardesk.launcher.ui.pages.IdealHomePrefs
import com.cardesk.launcher.ui.pressFeedback

class IdealCardEditDialog(
    context: Context,
    pal: Palette,
) : DialogSheet(context, pal, 760, 900, "编辑首页卡片", 580, 90) {

    var onChanged: (() -> Unit)? = null
    var onEditQuickControls: (() -> Unit)? = null

    private val prefs = Prefs(context)

    init {
        render()
    }

    private fun render() {
        body.removeAllViews()
        addTitle()
        addClose()
        val items = listOf(
            "左卡 · 智能驾驶（ACC / LCC / NNP）" to IdealHomePrefs.LEFT_ASSIST,
            "左卡 · 车辆模型与挡位" to IdealHomePrefs.LEFT_CAR,
            "左卡 · 空调 / 车况 / 360 快捷按钮" to IdealHomePrefs.LEFT_CONTROLS,
            "左卡 · 音乐迷你播放器" to IdealHomePrefs.LEFT_MUSIC,
            "右卡 · 定位与天气时钟" to IdealHomePrefs.RIGHT_WEATHER,
            "右卡 · 续航与电量/油量" to IdealHomePrefs.RIGHT_RANGE,
            "右卡 · 自启动行程" to IdealHomePrefs.RIGHT_TRIP,
            "右卡 · 车辆状态与胎压" to IdealHomePrefs.RIGHT_STATUS,
            "左右卡片互换位置" to IdealHomePrefs.SWAP_SIDES,
        )
        var top = 136
        items.forEach { (label, key) ->
            val row = FrameLayout(context).apply {
                background = Ui.round(pal.surfaceSoft, 18f, 1f, Skin.NAV_STROKE)
            }
            place(row, 36, top, 688, 62)
            row.addView(
                Ui.text(context, label, 20f, pal.text),
                FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL or Gravity.START).apply {
                    leftMargin = 22
                    rightMargin = 120
                },
            )
            val sw = FlatSwitch(context).apply {
                accent = pal.accent
                on = prefs.flag(key, key != IdealHomePrefs.SWAP_SIDES)
                setOnClickListener { v ->
                    val next = !(v as FlatSwitch).on
                    prefs.setFlag(key, next)
                    onChanged?.invoke()
                }
            }
            row.addView(
                sw,
                FrameLayout.LayoutParams(FlatSwitch.SWITCH_W, FlatSwitch.SWITCH_H, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    rightMargin = 20
                },
            )
            top += 72
        }
        val quick = Ui.text(context, "编辑快捷车控内容…", 20f, pal.accent).apply {
            gravity = Gravity.CENTER
            background = Ui.round(pal.surfaceSoft, Shape.PILL, 1f, Skin.NAV_STROKE)
            pressFeedback()
            setOnClickListener { onEditQuickControls?.invoke() }
        }
        place(quick, 36, top + 6, 688, 62)
        val hint = Ui.text(context, "关闭后立即生效，设置自动保存", 16f, pal.textDim)
        place(hint, 40, top + 80)
    }
}
