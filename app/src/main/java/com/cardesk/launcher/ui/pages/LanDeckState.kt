package com.cardesk.launcher.ui.pages

import android.graphics.Bitmap
import com.cardesk.launcher.core.nav.DesktopGuide

data class LanDeckState(
    val night: Boolean = false,
    val gear: String = "P",
    val speedKmh: Int = 0,
    val speedLimit: Int? = null,
    val setSpeed: Int? = null,
    val gap: Int? = null,
    val assistMode: Int = 0,
    val takeover: Boolean = false,
    val lcaOn: Boolean = false,
    val alcOn: Boolean = false,
    val rangeKm: Int? = null,
    val electricKm: Int? = null,
    val fuelKm: Int? = null,
    val batteryPct: Int? = null,
    val fuelPct: Int? = null,
    val city: String = "",
    val sky: String = "",
    val outsideTemp: Int? = null,
    val clock: String = "",
    val dateText: String = "",
    val trackTitle: String = "暂无播放",
    val trackArtist: String = "",
    val playing: Boolean = false,
    val progress: Float = 0f,
    val sourceLabel: String = "",
    val artwork: Bitmap? = null,
    val acOn: Boolean = false,
    val auto: Boolean = false,
    val fanLevel: Int = 0,
    val tempLeft: Float = 23.5f,
    val tempRight: Float = 23.5f,
    val seatHeatDriver: Int = 0,
    val seatVentDriver: Int = 0,
    val seatHeatPassenger: Int = 0,
    val seatVentPassenger: Int = 0,
    val seatMassageDriver: Int = 0,
    val defrostFront: Boolean = false,
    val defrostRear: Boolean = false,
    val quickControls: List<String> = emptyList(),
    val trunkOpen: Boolean? = null,
    val oilCapLocked: Boolean? = null,
    val mirrorFolded: Boolean? = null,
    val driveModeLabel: String = "",
    val ambientOn: Boolean = false,
    val guide: DesktopGuide? = null,
    val destination: String = "",
    val expandedDrive: Boolean = false,
    val pipReady: Boolean = false,
    val wifiKnown: Boolean = false,
    val wifiEnabled: Boolean = false,
    val wifiConnected: Boolean = false,
    val wifiLevel: Int = -1,
    val btKnown: Boolean = false,
    val btEnabled: Boolean = false,
    val btConnected: Boolean = false,
    val wpcState: Int = 0,
) {
    val driving: Boolean get() = gear == "D" || gear == "R" || speedKmh > 0
    val assistLabel: String
        get() = when {
            takeover -> "请接管车辆"
            assistMode >= 3 -> "NNP 领航辅助中"
            assistMode == 2 -> "LCC 车道居中中"
            assistMode == 1 -> "ACC 自适应巡航中"
            else -> "手动驾驶"
        }
    val assistActive: Boolean get() = assistMode > 0 || takeover
}
