package com.cardesk.launcher.ui.pip

/**
 * 画中画手势坐标几何：把 TextureView 局部触摸坐标映射到虚拟屏像素并强制夹在非负范围内。
 * 单独抽成纯 Kotlin，便于单测覆盖负数、越界、NaN 等会触发
 * `GestureDescription` "Path bounds must not be negative" 的输入。
 */
object PipGestureGeometry {
    /** 返回 [x, y]，保证 0 <= x <= displayW-1、0 <= y <= displayH-1。 */
    fun mapToDisplay(
        viewX: Float,
        viewY: Float,
        viewW: Int,
        viewH: Int,
        displayW: Int,
        displayH: Int,
    ): FloatArray {
        val dw = displayW.coerceAtLeast(1)
        val dh = displayH.coerceAtLeast(1)
        val sx = if (viewW > 0) dw.toFloat() / viewW else 1f
        val sy = if (viewH > 0) dh.toFloat() / viewH else 1f
        val maxX = (dw - 1).coerceAtLeast(0).toFloat()
        val maxY = (dh - 1).coerceAtLeast(0).toFloat()
        val mx = viewX * sx
        val my = viewY * sy
        val x = (if (mx.isFinite()) mx else 0f).coerceIn(0f, maxX)
        val y = (if (my.isFinite()) my else 0f).coerceIn(0f, maxY)
        return floatArrayOf(x, y)
    }

    fun isInNonNegativeBounds(x: Float, y: Float, displayW: Int, displayH: Int): Boolean =
        x.isFinite() && y.isFinite() && x >= 0f && y >= 0f &&
            x <= (displayW - 1).coerceAtLeast(0).toFloat() &&
            y <= (displayH - 1).coerceAtLeast(0).toFloat()
}
