package com.cardesk.launcher.core.media

/**
 * 媒体来源标题策略（纯 Kotlin，可单测）。
 *
 * 蓝牙 AVRCP 的标题就是手机当前歌曲名，不能套用本地/歌词型来源的
 * “上一首稳定优先”覆盖，否则同歌手换歌或歌手为空时卡片歌名永远停在上一首。
 */
object MediaTitlePolicy {
    fun isBluetoothPackage(pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        val lower = pkg.lowercase()
        return lower.contains("bluetooth") || lower.contains("btmusic") ||
            lower.contains("a2dp") || lower.contains("avrcp") || lower.contains(".bt.")
    }

    fun trackChanged(
        btSource: Boolean,
        lyricSource: Boolean,
        durationChanged: Boolean,
        artistChanged: Boolean,
        mediaIdChanged: Boolean,
        directTitleChanged: Boolean,
    ): Boolean = when {
        durationChanged -> true
        btSource -> mediaIdChanged || artistChanged || directTitleChanged
        lyricSource -> artistChanged
        else -> mediaIdChanged
    }

    /** 是否允许“不稳定标题/上一首优先”规则覆盖新标题：蓝牙来源不允许。 */
    fun allowStableTitleOverride(btSource: Boolean): Boolean = !btSource
}
