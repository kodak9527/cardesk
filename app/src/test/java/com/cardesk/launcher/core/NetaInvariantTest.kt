package com.cardesk.launcher.core

import com.cardesk.launcher.core.media.MediaTitlePolicy
import com.cardesk.launcher.ui.pip.PipGestureGeometry
import com.cardesk.launcher.vehicle.HvacIds
import com.cardesk.launcher.vehicle.HvacLogic
import com.cardesk.launcher.vehicle.HvacState
import com.cardesk.launcher.vehicle.NetaSignalSemantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 哪吒 L 关键不变量单测（纯 JVM，不依赖 Robolectric）：
 * 用生成/边界输入检查状态映射、触摸几何、Wi-Fi 判据、蓝牙标题策略与快捷车控边界。
 */
class NetaInvariantTest {

    private fun assertBounded(v: FloatArray, w: Int, h: Int) {
        assertTrue("x finite/non-negative: ${v[0]}", v[0].isFinite() && v[0] >= 0f)
        assertTrue("y finite/non-negative: ${v[1]}", v[1].isFinite() && v[1] >= 0f)
        assertTrue("x <= ${w - 1}: ${v[0]}", v[0] <= (w - 1).coerceAtLeast(0).toFloat())
        assertTrue("y <= ${h - 1}: ${v[1]}", v[1] <= (h - 1).coerceAtLeast(0).toFloat())
        assertTrue(PipGestureGeometry.isInNonNegativeBounds(v[0], v[1], w, h))
    }

    // ------------------------------------------------------------ 油箱锁语义

    @Test
    fun `oil cap raw 0 means locked and raw 1 means unlocked`() {
        assertEquals(true, NetaSignalSemantics.oilCapLocked(0))
        assertEquals(false, NetaSignalSemantics.oilCapLocked(1))
        assertNull(NetaSignalSemantics.oilCapLocked(null))
        assertNull(NetaSignalSemantics.oilCapLocked(2))
        assertEquals(0, NetaSignalSemantics.oilCapRaw(locked = true))
        assertEquals(1, NetaSignalSemantics.oilCapRaw(locked = false))
        // 往返不变量
        assertEquals(true, NetaSignalSemantics.oilCapLocked(NetaSignalSemantics.oilCapRaw(true)))
        assertEquals(false, NetaSignalSemantics.oilCapLocked(NetaSignalSemantics.oilCapRaw(false)))
    }

    // ------------------------------------------------------------ 按摩档位 0..3

    @Test
    fun `massage raw mapping clamps off sentinel 4 to level 0`() {
        assertEquals(0, NetaSignalSemantics.massageLevel(4))
        assertEquals(0, NetaSignalSemantics.massageLevel(0))
        for (lv in 1..3) assertEquals(lv, NetaSignalSemantics.massageLevel(lv))
        assertNull(NetaSignalSemantics.massageLevel(5))
        assertNull(NetaSignalSemantics.massageLevel(-1))
        assertEquals(4, NetaSignalSemantics.massageRaw(0))
        for (lv in 1..3) assertEquals(lv, NetaSignalSemantics.massageRaw(lv))
        assertNull(NetaSignalSemantics.massageRaw(4))
        assertNull(NetaSignalSemantics.massageRaw(-1))
        // 旧模式属性默认 3 只能表示“模式兼容”，不能变成档位 3
        assertEquals(1, NetaSignalSemantics.massageMode(3))
        assertEquals(0, NetaSignalSemantics.massageMode(6))
        assertNull(NetaSignalSemantics.massageMode(99))
    }

    @Test
    fun `hvac default massage is off and cycles 0 1 2 3 0`() {
        val writes = mutableListOf<Int>()
        var now = 1000L
        val h = HvacLogic(
            clock = { now; now += 1000L; now },
            write = { func, _, value ->
                if (func == HvacIds.SEAT_MASSAGE_LEVEL) writes.add(value)
                true
            },
        )
        assertEquals(HvacState().seatMassageLevelDriver, 0)
        assertEquals(0, h.state.seatMassageLevelDriver)
        assertEquals(0, h.state.seatMassageDriver)
        repeat(4) { h.cycleSeatMassage(HvacIds.ZONE_DRIVER) }
        assertEquals(listOf(1, 2, 3, 0), writes)
        assertEquals(0, h.state.seatMassageLevelDriver)
        assertEquals(0, h.state.seatMassageDriver)
        // 只使用 0..3 档，不再出现旧模式 1..5
        assertTrue(writes.all { it in 0..3 })
    }

    // ------------------------------------------------------------ Wi-Fi 连接判据

    @Test
    fun `wifi enabled but not connected is not connected`() {
        assertFalse(SystemStatusPolicy.wifiConnectedState(wifiEnabled = true, activeNetworkWifi = false, anyNetworkWifi = false))
        assertFalse(SystemStatusPolicy.wifiConnectedState(wifiEnabled = false, activeNetworkWifi = true, anyNetworkWifi = true))
        assertTrue(SystemStatusPolicy.wifiConnectedState(wifiEnabled = true, activeNetworkWifi = true, anyNetworkWifi = true))
        assertTrue(SystemStatusPolicy.wifiConnectedState(wifiEnabled = true, activeNetworkWifi = false, anyNetworkWifi = true))
        // 组合穷举：仅 enabled=true 且存在 Wi-Fi transport 时才为已连接
        for (enabled in listOf(false, true)) {
            for (active in listOf(false, true)) {
                for (any in listOf(false, true)) {
                    assertEquals(enabled && (active || any), SystemStatusPolicy.wifiConnectedState(enabled, active, any))
                }
            }
        }
    }

    // ------------------------------------------------------------ 手势坐标安全边界

    @Test
    fun `pip touch mapping clamps negative out of range and non finite coordinates`() {
        val w = 1246
        val h = 895
        val samples = listOf(
            -10000f to -10000f,
            -1f to -1f,
            0f to 0f,
            1245f to 894f,
            1246f to 895f,
            99999f to 99999f,
            Float.NaN to Float.NaN,
            Float.NEGATIVE_INFINITY to Float.POSITIVE_INFINITY,
        )
        for ((x, y) in samples) {
            val mapped = PipGestureGeometry.mapToDisplay(x, y, w, h, w, h)
            assertBounded(mapped, w, h)
        }
        // 视图与虚拟屏尺寸不一致时按比例缩放后仍必须夹紧
        for (x in listOf(-500f, 0f, 623f, 1245f, 3000f)) {
            for (y in listOf(-500f, 0f, 447f, 894f, 3000f)) {
                val mapped = PipGestureGeometry.mapToDisplay(x, y, 667, 895, 1246, 895)
                assertBounded(mapped, 1246, 895)
            }
        }
    }

    // ------------------------------------------------------------ 蓝牙媒体标题策略

    @Test
    fun `bluetooth title change is accepted even with same artist and no media id`() {
        assertTrue(MediaTitlePolicy.isBluetoothPackage("com.android.bluetooth"))
        assertTrue(MediaTitlePolicy.isBluetoothPackage("com.ecarx.btmusic"))
        assertTrue(MediaTitlePolicy.isBluetoothPackage("com.vendor.a2dp"))
        assertFalse(MediaTitlePolicy.isBluetoothPackage("com.tencent.qqmusiccar"))
        assertFalse(MediaTitlePolicy.isBluetoothPackage(null))

        assertTrue(
            MediaTitlePolicy.trackChanged(
                btSource = true,
                lyricSource = true,
                durationChanged = false,
                artistChanged = false,
                mediaIdChanged = false,
                directTitleChanged = true,
            ),
        )
        // 非蓝牙歌词型来源仍保持原来的稳定优先策略
        assertFalse(
            MediaTitlePolicy.trackChanged(
                btSource = false,
                lyricSource = true,
                durationChanged = false,
                artistChanged = false,
                mediaIdChanged = false,
                directTitleChanged = true,
            ),
        )
        assertTrue(
            MediaTitlePolicy.trackChanged(
                btSource = false,
                lyricSource = true,
                durationChanged = true,
                artistChanged = false,
                mediaIdChanged = false,
                directTitleChanged = false,
            ),
        )
        assertTrue(
            MediaTitlePolicy.trackChanged(
                btSource = false,
                lyricSource = false,
                durationChanged = false,
                artistChanged = false,
                mediaIdChanged = true,
                directTitleChanged = false,
            ),
        )
        assertFalse(MediaTitlePolicy.allowStableTitleOverride(btSource = true))
        assertTrue(MediaTitlePolicy.allowStableTitleOverride(btSource = false))
    }

    // ------------------------------------------------------------ 快捷车控边界

    @Test
    fun `quick controls enforce 1 to 4 unique valid ids`() {
        assertEquals(1, SceneQuickControls.MIN_SLOTS)
        assertEquals(4, SceneQuickControls.MAX_SLOTS)
        assertEquals(SceneQuickControls.DEFAULT_SLOTS, SceneQuickControls.parse(""))
        assertEquals(SceneQuickControls.ALL.size, SceneQuickControls.ALL.map { it.id }.toSet().size)
        assertTrue(SceneQuickControls.DEFAULT_SLOTS.all { SceneQuickControls.defOf(it) != null })

        val ids = SceneQuickControls.ALL.map { it.id }
        val csv = ids.joinToString(",") + "," + ids.joinToString(",") + ",bogus"
        val normalized = SceneQuickControls.normalize(csv.split(","))
        assertTrue(normalized.size in SceneQuickControls.MIN_SLOTS..SceneQuickControls.MAX_SLOTS)
        assertEquals(normalized.size, normalized.toSet().size)
        assertTrue(normalized.all { SceneQuickControls.defOf(it) != null })

        var current = SceneQuickControls.DEFAULT_SLOTS
        for (id in ids) current = SceneQuickControls.add(current, id)
        assertEquals(SceneQuickControls.MAX_SLOTS, current.size)
        assertNotNull(SceneQuickControls.defOf(current.last()))
        assertEquals(current, SceneQuickControls.parse(SceneQuickControls.toCsv(current)))
    }
}
