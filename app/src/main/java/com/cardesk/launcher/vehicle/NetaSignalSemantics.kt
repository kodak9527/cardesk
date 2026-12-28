package com.cardesk.launcher.vehicle

/**
 * 哪吒 L 车端原始属性语义的唯一映射入口（纯 Kotlin，可单测）。
 *
 * 实车验证：
 * - HZ_OIL_CAP (0x21400648)：0=锁止，1=解锁/可开启；
 * - HZ_SEAT_MASSAGE_LEVEL_SET (0x25400570)：1..3=强度档，4=关闭；
 * - HZ_SEAT_MASSAGE_SET (0x2540056f)：仅作模式兼容，不代表 0..3 档位强度。
 */
object NetaSignalSemantics {
    fun oilCapLocked(raw: Int?): Boolean? =
        raw?.takeIf { it in 0..1 }?.let { it == 0 }

    fun oilCapRaw(locked: Boolean): Int = if (locked) 0 else 1

    fun massageMode(raw: Int?): Int? = when (raw) {
        in 1..5 -> 1
        0, 6 -> 0
        else -> null
    }

    fun massageLevel(raw: Int?): Int? = when (raw) {
        in 1..3 -> raw
        0, 4 -> 0
        else -> null
    }

    fun massageRaw(level: Int): Int? = when (level) {
        0 -> 4
        in 1..3 -> level
        else -> null
    }
}
