package com.cardesk.launcher.core

/** 岚境 2.0 全局配色：让车况、空调、设置、抽屉与弹窗跟主屏同一套蓝白 Token。 */
object LanPalettes {
    fun forNeta(night: Boolean): Palette = if (night) nightPalette else dayPalette

    private val dayPalette = Palette(
        night = false,
        bgTop = 0xFFF4F8FC.toInt(),
        bgBottom = 0xFFE8F0F8.toInt(),
        bgGlow = 0xFFC7E2FB.toInt(),
        surface = 0xE0FFFFFF.toInt(),
        surfaceStrong = 0xF2FFFFFF.toInt(),
        surfaceSoft = 0xB8FFFFFF.toInt(),
        stroke = 0xA6FFFFFF.toInt(),
        text = 0xFF161A24.toInt(),
        textDim = 0xFF535B6C.toInt(),
        textFaint = 0xFF526880.toInt(),
        accent = 0xFF0860EA.toInt(),
        accentSoft = 0x1F0860EA,
        accentLight = 0xFF3C82F6.toInt(),
        ok = 0xFF087959.toInt(),
        warn = 0xFFA75409.toInt(),
        danger = 0xFFC43344.toInt(),
        windowOpen = 0xFFA66F00.toInt(),
        carStateWarn = 0xFFCC7000.toInt(),
        accentInk = 0xFFFFFFFF.toInt(),
        dock = 0xC2F9FAFE.toInt(),
        scrim = 0x420E1E39,
        carBody = 0xFF8C97B0.toInt(),
        road = 0xFFE6E9EF.toInt(),
    )

    private val nightPalette = Palette(
        night = true,
        bgTop = 0xFF0C1424.toInt(),
        bgBottom = 0xFF0A1120.toInt(),
        bgGlow = 0xFF162548.toInt(),
        surface = 0xCC1B2638.toInt(),
        surfaceStrong = 0xE01E2C42.toInt(),
        surfaceSoft = 0x661B2638.toInt(),
        stroke = 0x30B6D5FF,
        text = 0xFFEDF4FF.toInt(),
        textDim = 0xFFB1C1D9.toInt(),
        textFaint = 0xFFA1B4CE.toInt(),
        accent = 0xFF76B3FF.toInt(),
        accentSoft = 0x3076B3FF,
        accentLight = 0xFF9DC8FF.toInt(),
        ok = 0xFF61E0B9.toInt(),
        warn = 0xFFFFC67D.toInt(),
        danger = 0xFFFF8895.toInt(),
        windowOpen = 0xFFFFD27D.toInt(),
        carStateWarn = 0xFFFFC67D.toInt(),
        accentInk = 0xFF0B2040.toInt(),
        dock = 0xC71B2638.toInt(),
        scrim = 0x78020712,
        carBody = 0xFF97AECB.toInt(),
        road = 0xFF1C2E49.toInt(),
    )
}
