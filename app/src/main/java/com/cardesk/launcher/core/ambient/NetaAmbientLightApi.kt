package com.cardesk.launcher.core.ambient

import com.cardesk.launcher.core.log.LogTags
import com.cardesk.launcher.core.log.Logx
import com.cardesk.launcher.vehicle.CarProperties

/**
 * 哪吒 L 氛围灯通道：HZ VHAL 属性（HZ_ALH_* / HZ_ALM_*）。
 *
 * 原厂桌面设置里的氛围灯开关对应 `HZ_ALH_ON`，颜色由 `HZ_ALH_RGB_SET`（INT32_VEC）
 * 下发；音乐律动使用 `HZ_ALH_SELECT_MODE_SET=3` + `HZ_ALM_MUSIC_ON=1` +
 * `HZ_ALM_MUSIC_RGB`。桌面频谱颜色同时写入两路，避免不同固件只认其中一路。
 */
class NetaAmbientLightApi : AmbientLightApi {

    override val backendName: String = "哪吒 L · HZ 氛围灯"

    private val minIntervalMs = 60L
    private var lastWriteAt = 0L
    private var lastColor: AmbientColor? = null
    private var lastEnabled: Boolean? = null
    private var lastBrightness: Int? = null

    private fun available(): Boolean = CarProperties.isAvailable()

    override fun isAvailable(): Boolean = available()

    override fun apply(color: AmbientColor): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastWriteAt < minIntervalMs) return true
        if (!available()) return false
        val prev = lastColor
        if (prev != null && AmbientPalette.colorDistance(prev, color) < 0.6f) return true
        lastWriteAt = now
        val r = color.r.coerceIn(0, 255)
        val g = color.g.coerceIn(0, 255)
        val b = color.b.coerceIn(0, 255)
        val rgb = intArrayOf(r, g, b)
        val a = CarProperties.writeIntArray(ALH_RGB_SET, 0, rgb)
        val m = CarProperties.writeIntArray(ALM_MUSIC_RGB, 0, rgb)
        if (a || m) {
            lastColor = color
            Logx.d(LogTags.AMBIENT, "哪吒氛围灯颜色已下发", "hex" to color.toHex(), "rgb" to "$r,$g,$b")
            return true
        }
        return false
    }

    override fun setEnabled(enabled: Boolean): Boolean {
        if (!available()) return false
        if (lastEnabled == enabled) return true
        val ok = if (enabled) {
            CarProperties.writeInt(ALH_ON, 0, 1) &&
                CarProperties.writeInt(ALH_SELECT_COLOUR, 0, 2) &&
                CarProperties.writeInt(ALH_SELECT_MODE_SET, 0, 4) &&
                CarProperties.writeInt(ALM_MUSIC_ON, 0, 0)
        } else {
            val a = CarProperties.writeInt(ALM_MUSIC_ON, 0, 0)
            val b = CarProperties.writeInt(ALH_ON, 0, 0)
            a || b
        }
        if (ok) {
            lastEnabled = enabled
            Logx.i(LogTags.AMBIENT, "哪吒氛围灯开关下发", "enabled" to enabled)
        } else {
            Logx.w(LogTags.AMBIENT, "哪吒氛围灯开关下发失败", "enabled" to enabled)
        }
        return ok
    }

    override fun setBrightness(brightness: Int): Boolean {
        if (!available()) return false
        val v = brightness.coerceIn(0, 100).let { if (it <= 0) 1 else it }
        if (lastBrightness == v) return true
        val ok = CarProperties.writeInt(ALH_BRIGHTNESS_SET, 0, v)
        if (ok) {
            lastBrightness = v
            CarProperties.writeInt(ALM_MUSIC_BRIGHTNESS, 0, v)
            Logx.d(LogTags.AMBIENT, "哪吒氛围灯亮度下发", "brightness" to v)
        }
        return ok
    }

    override fun setStationaryBrightness(brightness: Int): Boolean = false

    override fun setZoneEnabled(zone: Int, enabled: Boolean): Boolean = false

    override fun setDeltaELimitEnabled(enabled: Boolean) {
        if (!enabled) lastColor = null
    }

    private companion object {
        const val ALH_ON = 557843769              // 0x21400539
        const val ALH_SELECT_MODE_SET = 557843770 // 0x2140053a 1=速度 2=呼吸 3=音乐 4=通用
        const val ALH_SELECT_COLOUR = 557846375   // 0x21400f67 2=单色
        const val ALH_BRIGHTNESS_SET = 557843776  // 0x21400540 1..100
        const val ALM_MUSIC_ON = 557848845        // 0x2140190d
        const val ALM_MUSIC_BRIGHTNESS = 557846413 // 0x21400f8d
        const val ALH_RGB_SET = 557909309         // 0x2141053d INT32_VEC
        const val ALM_MUSIC_RGB = 557911948       // 0x21410f8c INT32_VEC
    }
}
