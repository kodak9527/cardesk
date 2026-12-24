package com.cardesk.launcher.ui.dialogs

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cardesk.launcher.core.ConnectivityController
import com.cardesk.launcher.core.HotspotController
import com.cardesk.launcher.core.Palette
import com.cardesk.launcher.core.Permissions
import com.cardesk.launcher.core.Skin
import com.cardesk.launcher.core.log.LogTags
import com.cardesk.launcher.core.log.Logx
import com.cardesk.launcher.ui.Ui
import com.cardesk.launcher.ui.pressFeedback

/**
 * 自绘「网络与连接」弹窗（蓝牙 / WiFi）。
 *
 * 不跳转原厂设置页：开关、扫描、配对与连接全部走系统服务由本弹窗完成。
 */
class NetworkControlDialog(
    context: Context,
    pal: Palette,
    initialTab: Tab = Tab.BLUETOOTH,
) : DialogSheet(context, pal, PANEL_W, PANEL_H, "网络与连接", PANEL_LEFT, PANEL_TOP) {

    enum class Tab { BLUETOOTH, WIFI }

    private var tab: Tab = initialTab
    private var attached = false
    private var receiverRegistered = false

    private val main = Handler(Looper.getMainLooper())
    private var btSwitch: FlatSwitch? = null
    private var wifiSwitch: FlatSwitch? = null
    private var hotspotSwitch: FlatSwitch? = null
    private var btStatus: TextView? = null
    private var wifiStatus: TextView? = null
    private var hotspotStatus: TextView? = null
    private var wifiHint: TextView? = null
    private var btList: LinearLayout? = null
    private var wifiList: LinearLayout? = null
    private var wifiScroll: ScrollView? = null
    private var wifiPasswordBox: FrameLayout? = null
    private var wifiPasswordTitle: TextView? = null
    private var wifiPasswordInput: EditText? = null
    private var passwordSsid: String? = null
    private var passwordSecurity: String = ""

    private var btSignature: String = ""
    private var wifiSignature: String = ""
    private val discoveredBt = LinkedHashMap<String, String>() // address -> name

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!attached) return
            refreshNow()
            main.postDelayed(this, REFRESH_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED,
                BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED,
                WifiManager.WIFI_STATE_CHANGED_ACTION,
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> refreshNow()
                BluetoothDevice.ACTION_FOUND -> {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) as? BluetoothDevice
                    if (device != null) {
                        val name = runCatching { device.name }.getOrNull()
                            ?.takeIf { it.isNotBlank() } ?: device.address
                        discoveredBt[device.address] = name
                        refreshNow()
                    }
                }
            }
        }
    }

    init {
        render()
    }

    fun selectTab(next: Tab) {
        if (tab == next) return
        tab = next
        render()
        refreshNow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            }
            receiverRegistered = runCatching { context.registerReceiver(receiver, filter); true }
                .getOrDefault(false)
        }
        main.post(refreshRunnable)
    }

    override fun onDetachedFromWindow() {
        attached = false
        main.removeCallbacks(refreshRunnable)
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(receiver) }
            receiverRegistered = false
        }
        ConnectivityController.cancelBluetoothDiscovery(context)
        super.onDetachedFromWindow()
    }

    private fun tint(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun render() {
        body.removeAllViews()
        btSwitch = null
        wifiSwitch = null
        hotspotSwitch = null
        btStatus = null
        wifiStatus = null
        hotspotStatus = null
        wifiHint = null
        btList = null
        wifiList = null
        wifiScroll = null
        wifiPasswordBox = null
        wifiPasswordTitle = null
        wifiPasswordInput = null
        btSignature = ""
        wifiSignature = ""

        addTitle()
        addClose()
        val seg = segmented(
            listOf("蓝牙" to (tab == Tab.BLUETOOTH), "WiFi" to (tab == Tab.WIFI)),
            sizePx = 22f,
        ) { index -> post { selectTab(if (index == 0) Tab.BLUETOOTH else Tab.WIFI) } }
        place(seg, 40, 102)

        if (tab == Tab.BLUETOOTH) buildBluetoothTab() else buildWifiTab()
        refreshNow()
    }

    // ------------------------------------------------------------ 顶部开关行

    private fun buildSwitchRow(
        title: String,
        top: Int,
        onToggle: (Boolean) -> Unit,
    ): Pair<FlatSwitch, TextView> {
        val row = FrameLayout(context).apply {
            background = Ui.round(pal.surfaceSoft, 20f, 1f, Skin.NAV_STROKE)
        }
        place(row, 40, top, PANEL_W - 80, 92)
        row.addView(
            Ui.text(context, title, 25f, pal.text, bold = true),
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                leftMargin = 24; topMargin = 14
            },
        )
        val status = Ui.text(context, "", 17f, pal.textDim)
        row.addView(
            status,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                leftMargin = 24; topMargin = 50
            },
        )
        val sw = FlatSwitch(context).apply {
            accent = pal.accent
            setOnClickListener { v -> onToggle(!(v as FlatSwitch).on) }
        }
        row.addView(
            sw,
            FrameLayout.LayoutParams(FlatSwitch.SWITCH_W, FlatSwitch.SWITCH_H, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = 24
            },
        )
        return sw to status
    }

    // ------------------------------------------------------------ 蓝牙标签页

    private fun buildBluetoothTab() {
        val pair = buildSwitchRow("蓝牙", 170) { want ->
            toggleBluetooth(want)
        }
        btSwitch = pair.first
        btStatus = pair.second

        val scan = chip("扫描附近设备", sizePx = 20f, padH = 22, padV = 12) {
            requestLocation()
            Thread {
                val r = ConnectivityController.startBluetoothDiscovery(context)
                main.post {
                    toast(r.message)
                    refreshNow()
                }
            }.start()
        }
        place(scan, 40, 284)

        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        place(scroll, 40, 356, PANEL_W - 80, PANEL_H - 356 - 24)
        btList = list
    }

    private fun toggleBluetooth(enable: Boolean) {
        requestLocation()
        btSwitch?.on = enable
        Thread {
            val r = ConnectivityController.setBluetoothEnabled(context, enable)
            main.post {
                if (!r.ok) toast(r.message)
                refreshNow()
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun refreshBluetooth() {
        val enabled = ConnectivityController.isBluetoothEnabled(context)
        btSwitch?.on = enabled
        val bonded = ConnectivityController.bondedBluetoothDevices(context)
        val connectedCount = bonded.count { it.connected }
        btStatus?.text = when {
            !enabled -> "已关闭"
            connectedCount > 0 -> "已开启 · 已连接 $connectedCount 台"
            else -> "已开启 · 可连接已配对设备"
        }

        if (!enabled) {
            discoveredBt.clear()
            val sig = "off"
            if (sig != btSignature) {
                btSignature = sig
                btList?.removeAllViews()
                btList?.addView(emptyHint("蓝牙已关闭，打开开关后可查看和连接设备"))
            }
            return
        }

        val adapter = ConnectivityController.bluetoothAdapter(context)
        val discovering = runCatching { adapter?.isDiscovering == true }.getOrDefault(false)
        val bondedByAddr = bonded.associateBy { it.address }
        val rows = ArrayList<Triple<String, String, Boolean>>() // name, address, connected
        val state = ArrayList<String>()
        val actions = ArrayList<String>()
        val kind = ArrayList<String>() // "bonded" / "discovered"

        for (d in bonded) {
            rows += Triple(d.name, d.address, d.connected)
            state += if (d.connected) "已连接" else "已配对"
            actions += if (d.connected) "点击断开" else "点击连接"
            kind += "bonded"
        }
        for ((addr, name) in discoveredBt) {
            if (bondedByAddr.containsKey(addr)) continue
            val bondState = runCatching { adapter?.getRemoteDevice(addr)?.bondState }
                .getOrNull() ?: BluetoothDevice.BOND_NONE
            rows += Triple(name, addr, false)
            state += when (bondState) {
                BluetoothDevice.BOND_BONDED -> "已配对"
                BluetoothDevice.BOND_BONDING -> "配对中…"
                else -> "未配对"
            }
            actions += if (bondState == BluetoothDevice.BOND_BONDING) "请稍候" else "点击配对"
            kind += "discovered"
        }

        val sig = buildString {
            append(enabled); append('|'); append(discovering)
            for (i in rows.indices) {
                append('|'); append(kind[i]); append(':')
                append(rows[i].second); append(':'); append(state[i])
            }
        }
        if (sig != btSignature) {
            btSignature = sig
            val list = btList ?: return
            list.removeAllViews()
            if (rows.isEmpty()) {
                list.addView(emptyHint(if (discovering) "正在扫描附近蓝牙设备…" else "暂无已配对设备，点击「扫描附近设备」"))
                return
            }
            rows.forEachIndexed { index, (name, address, connected) ->
                val row = FrameLayout(context).apply {
                    background = Ui.round(pal.surfaceSoft, 18f, 1f, Skin.NAV_STROKE)
                    pressFeedback()
                    setOnClickListener {
                        when (kind[index]) {
                            "bonded" -> toggleBluetoothDevice(address, connected)
                            else -> {
                                val bondState = runCatching {
                                    ConnectivityController.bluetoothAdapter(context)?.getRemoteDevice(address)?.bondState
                                }.getOrNull()
                                if (bondState == BluetoothDevice.BOND_BONDED) {
                                    toggleBluetoothDevice(address, false)
                                } else {
                                    ConnectivityController.pairBluetoothDevice(context, address) { r ->
                                        main.post {
                                            toast(r.message)
                                            refreshNow()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                row.addView(
                    Ui.text(context, name, 23f, pal.text, bold = true),
                    FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.START).apply {
                        leftMargin = 22; rightMargin = 200; topMargin = 13
                    },
                )
                row.addView(
                    Ui.text(context, address, 16f, pal.textDim),
                    FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                        leftMargin = 22; topMargin = 51
                    },
                )
                val stateColor = if (connected || state[index] == "已连接") pal.accent else pal.textDim
                row.addView(
                    Ui.text(context, "${state[index]} · ${actions[index]}", 17f, stateColor),
                    FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                        rightMargin = 22
                    },
                )
                list.addView(row, LinearLayout.LayoutParams(-1, 88).apply { bottomMargin = 10 })
            }
        }
    }

    private fun toggleBluetoothDevice(address: String, connected: Boolean) {
        Thread {
            ConnectivityController.connectBluetoothDevice(context, address, !connected) { r ->
                main.post {
                    toast(r.message)
                    refreshNow()
                }
            }
        }.start()
    }

    // ------------------------------------------------------------ WiFi 标签页

    private fun buildWifiTab() {
        val pair = buildSwitchRow("WiFi", 170) { want ->
            toggleWifi(want)
        }
        wifiSwitch = pair.first
        wifiStatus = pair.second

        val scan = chip("扫描附近 WiFi", sizePx = 20f, padH = 22, padV = 12) {
            requestLocation()
            Thread {
                val r = ConnectivityController.startWifiScan(context)
                main.post {
                    wifiHint?.text = r.message
                    refreshNow()
                }
            }.start()
            main.postDelayed({ refreshNow() }, 1800)
        }
        place(scan, 40, 284)
        val hint = Ui.text(context, "点击下方网络即可连接", 17f, pal.textDim)
        place(hint, 250, 298)
        wifiHint = hint

        // 密码输入条（点选需要密码的网络时展开）
        val box = FrameLayout(context).apply {
            background = Ui.round(pal.surfaceSoft, 20f, 1f, Skin.NAV_STROKE)
            visibility = View.GONE
        }
        place(box, 40, 344, PANEL_W - 80, 96)
        val title = Ui.text(context, "", 18f, pal.textDim)
        box.addView(
            title,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                leftMargin = 20; topMargin = 8
            },
        )
        val input = EditText(context).apply {
            setTextColor(pal.text)
            setHintTextColor(pal.textFaint)
            setHint("输入 WiFi 密码")
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 20f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = Ui.round(pal.surface, 14f, 1f, Skin.NAV_STROKE)
            setPadding(16, 0, 16, 0)
            isSingleLine = true
            gravity = Gravity.CENTER_VERTICAL
        }
        box.addView(
            input,
            FrameLayout.LayoutParams(650, 44, Gravity.TOP or Gravity.START).apply {
                leftMargin = 20; topMargin = 40
            },
        )
        val connect = Ui.text(context, "连接", 20f, pal.accentInk, bold = true).apply {
            background = Ui.round(pal.accent, 16f)
            gravity = Gravity.CENTER
            pressFeedback()
            setOnClickListener { submitWifiPassword() }
        }
        box.addView(
            connect,
            FrameLayout.LayoutParams(150, 44, Gravity.TOP or Gravity.START).apply {
                leftMargin = 700; topMargin = 40
            },
        )
        val cancel = Ui.text(context, "取消", 19f, pal.textDim).apply {
            background = Ui.round(pal.surface, 16f, 1f, Skin.NAV_STROKE)
            gravity = Gravity.CENTER
            pressFeedback()
            setOnClickListener { hideWifiPassword() }
        }
        box.addView(
            cancel,
            FrameLayout.LayoutParams(140, 44, Gravity.TOP or Gravity.START).apply {
                leftMargin = 870; topMargin = 40
            },
        )
        wifiPasswordBox = box
        wifiPasswordTitle = title
        wifiPasswordInput = input

        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        place(scroll, 40, 350, PANEL_W - 80, WIFI_LIST_BOTTOM - 350)
        wifiScroll = scroll
        wifiList = list

        // 个人热点开关（放 WiFi 页底部）
        val hotspotRow = FrameLayout(context).apply {
            background = Ui.round(pal.surfaceSoft, 20f, 1f, Skin.NAV_STROKE)
        }
        place(hotspotRow, 40, WIFI_LIST_BOTTOM + 12, PANEL_W - 80, 84)
        hotspotRow.addView(
            Ui.text(context, "个人热点", 22f, pal.text, bold = true),
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                leftMargin = 24; topMargin = 12
            },
        )
        val hs = Ui.text(context, "", 16f, pal.textDim)
        hotspotRow.addView(
            hs,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                leftMargin = 24; topMargin = 46
            },
        )
        hotspotStatus = hs
        val hsSwitch = FlatSwitch(context).apply {
            accent = pal.accent
            setOnClickListener { v -> toggleHotspot(!(v as FlatSwitch).on) }
        }
        hotspotRow.addView(
            hsSwitch,
            FrameLayout.LayoutParams(FlatSwitch.SWITCH_W, FlatSwitch.SWITCH_H, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = 24
            },
        )
        hotspotSwitch = hsSwitch
        post { requestLocation() }
    }

    private fun toggleWifi(enable: Boolean) {
        requestLocation()
        wifiSwitch?.on = enable
        Thread {
            val r = ConnectivityController.setWifiEnabled(context, enable)
            main.post {
                if (!r.ok) toast(r.message)
                wifiHint?.text = r.message
                refreshNow()
            }
        }.start()
    }

    private fun toggleHotspot(enable: Boolean) {
        hotspotSwitch?.on = enable
        HotspotController.setEnabledAsync(context, enable, "NetworkControlDialog") { result ->
            main.post {
                if (!result.ok) toast(result.message)
                refreshNow()
            }
        }
    }

    private fun refreshWifi() {
        val enabled = ConnectivityController.isWifiEnabled(context)
        wifiSwitch?.on = enabled
        val ssid = if (enabled) ConnectivityController.wifiConnectedSsid(context) else null
        wifiStatus?.text = when {
            !enabled -> "已关闭"
            ssid != null -> "已连接：$ssid"
            else -> "已开启 · 未连接"
        }

        val apState = HotspotController.getApState(context)
        val hotspotOn = HotspotController.isActiveState(apState)
        hotspotSwitch?.on = hotspotOn
        hotspotStatus?.text = when {
            apState == HotspotController.STATE_ENABLING -> "正在开启…"
            apState == HotspotController.STATE_DISABLING -> "正在关闭…"
            hotspotOn -> "已开启"
            else -> "已关闭"
        }

        val networks = if (enabled) ConnectivityController.wifiNetworks(context) else emptyList()
        val sig = buildString {
            append(enabled); append('|'); append(ssid)
            for (n in networks) {
                append('|'); append(n.ssid); append(':'); append(n.connected); append(':')
                append(n.saved); append(':'); append(n.level); append(':'); append(n.secured)
            }
        }
        if (sig == wifiSignature) return
        wifiSignature = sig
        val list = wifiList ?: return
        list.removeAllViews()
        if (!enabled) {
            list.addView(emptyHint("WiFi 已关闭，打开开关后可查看附近网络"))
            return
        }
        if (networks.isEmpty()) {
            list.addView(emptyHint("正在搜索 WiFi 网络…可点击「扫描附近 WiFi」"))
            return
        }
        networks.forEach { net ->
            val row = FrameLayout(context).apply {
                background = Ui.round(pal.surfaceSoft, 18f, 1f, Skin.NAV_STROKE)
                pressFeedback()
                setOnClickListener { onWifiRowTap(net) }
            }
            row.addView(
                Ui.text(context, net.ssid, 22f, pal.text, bold = true),
                FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.START).apply {
                    leftMargin = 22; rightMargin = 210; topMargin = 10
                },
            )
            val sub = buildString {
                append(net.security.ifBlank { if (net.secured) "加密" else "开放" })
                if (net.saved) append(" · 已保存")
                if (net.connected) append(" · 已连接")
            }
            row.addView(
                Ui.text(context, sub, 16f, pal.textDim),
                FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                    leftMargin = 22; topMargin = 46
                },
            )
            val action = when {
                net.connected -> "点击断开"
                net.saved -> "点击连接"
                net.secured -> "输入密码"
                else -> "点击连接"
            }
            row.addView(
                Ui.text(context, action, 17f, if (net.connected) pal.accent else pal.textDim),
                FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    rightMargin = 22
                },
            )
            list.addView(row, LinearLayout.LayoutParams(-1, 82).apply { bottomMargin = 10 })
        }
    }

    private fun onWifiRowTap(net: ConnectivityController.WifiNetwork) {
        if (net.connected) {
            Thread {
                val r = ConnectivityController.disconnectWifi(context)
                main.post {
                    toast(r.message)
                    refreshNow()
                }
            }.start()
            return
        }
        if (net.saved) {
            connectWifiAsync(net.ssid, null, net.security)
            return
        }
        if (net.secured) {
            showWifiPassword(net.ssid, net.security)
        } else {
            connectWifiAsync(net.ssid, null, net.security)
        }
    }

    private fun connectWifiAsync(ssid: String, password: String?, security: String) {
        main.post {
            wifiHint?.text = "正在连接 $ssid…"
        }
        Thread {
            val r = ConnectivityController.connectWifi(context, ssid, password, security)
            main.post {
                toast(r.message)
                wifiHint?.text = r.message
                if (r.ok) hideWifiPassword()
                refreshNow()
            }
        }.start()
    }

    private fun showWifiPassword(ssid: String, security: String) {
        requestLocation()
        passwordSsid = ssid
        passwordSecurity = security
        wifiPasswordTitle?.text = "连接到 $ssid"
        wifiPasswordInput?.setText("")
        wifiPasswordBox?.visibility = View.VISIBLE
        wifiPasswordInput?.requestFocus()
        updateWifiListHeight(true)
    }

    private fun hideWifiPassword() {
        passwordSsid = null
        passwordSecurity = ""
        wifiPasswordInput?.setText("")
        wifiPasswordBox?.visibility = View.GONE
        updateWifiListHeight(false)
    }

    private fun submitWifiPassword() {
        val ssid = passwordSsid ?: return
        val pwd = wifiPasswordInput?.text?.toString().orEmpty()
        if (pwd.isEmpty()) {
            toast("请输入 WiFi 密码")
            return
        }
        connectWifiAsync(ssid, pwd, passwordSecurity)
    }

    private fun updateWifiListHeight(withPassword: Boolean) {
        val scroll = wifiScroll ?: return
        val lp = scroll.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.topMargin = if (withPassword) 452 else 350
        lp.height = WIFI_LIST_BOTTOM - lp.topMargin
        scroll.layoutParams = lp
        scroll.requestLayout()
    }

    // ------------------------------------------------------------ 通用

    private fun refreshNow() {
        if (tab == Tab.BLUETOOTH) refreshBluetooth() else refreshWifi()
    }

    private fun requestLocation() {
        if (Permissions.hasLocationPermission(context)) return
        val act = context as? Activity ?: return
        runCatching { Permissions.ensureLocation(act) }
            .onFailure { Logx.w(LogTags.SYS, "请求定位权限失败", it) }
    }

    private fun emptyHint(text: String): TextView =
        Ui.text(context, text, 19f, pal.textDim).apply {
            gravity = Gravity.CENTER
            setPadding(0, 40, 0, 40)
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }

    private fun toast(message: String) {
        if (message.isBlank()) return
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val PANEL_W = 1120
        private const val PANEL_H = 820
        private const val PANEL_LEFT = 400
        private const val PANEL_TOP = 130
        private const val WIFI_LIST_BOTTOM = 684
        private const val REFRESH_MS = 1000L
    }
}
