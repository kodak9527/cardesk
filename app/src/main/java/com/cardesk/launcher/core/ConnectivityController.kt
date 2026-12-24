package com.cardesk.launcher.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.net.wifi.SupplicantState
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import com.cardesk.launcher.core.log.LogTags
import com.cardesk.launcher.core.log.Logx

/**
 * 蓝牙 / WiFi 控制（自绘网络弹窗使用）。
 *
 * 不跳原厂设置页：直接调用系统 WiFi / 蓝牙服务完成开关、扫描、配对与连接。
 * 权限不足时返回明确结果，不静默假成功。
 */
object ConnectivityController {

    data class BtDevice(
        val name: String,
        val address: String,
        val connected: Boolean,
        val bonded: Boolean,
    )

    data class WifiNetwork(
        val ssid: String,
        val level: Int,
        val secured: Boolean,
        val connected: Boolean,
        val saved: Boolean,
        val security: String = "",
    )

    data class ControlResult(val ok: Boolean, val message: String)

    private val main = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------ 蓝牙

    private class ProxyWaiter(val cb: (BluetoothProfile?) -> Unit) {
        var done = false
    }

    private val proxies = HashMap<Int, BluetoothProfile>()
    private val requestedProfiles = HashSet<Int>()
    private val proxyWaiters = HashMap<Int, MutableList<ProxyWaiter>>()

    @Volatile private var btAddrCache: Set<String> = emptySet()
    @Volatile private var btAddrCacheAt = 0L

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (proxy != null) proxies[profile] = proxy
            val waiters = proxyWaiters.remove(profile).orEmpty()
            for (w in waiters) {
                if (!w.done) {
                    w.done = true
                    w.cb(proxy)
                }
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            proxies.remove(profile)
            requestedProfiles.remove(profile)
        }
    }

    private fun withProfileProxy(
        app: Context,
        profile: Int,
        timeoutMs: Long = 2500L,
        onReady: (BluetoothProfile?) -> Unit,
    ) {
        val existing = proxies[profile]
        if (existing != null) {
            onReady(existing)
            return
        }
        val adapter = bluetoothAdapter(app)
        if (adapter == null) {
            onReady(null)
            return
        }
        val waiter = ProxyWaiter(onReady)
        proxyWaiters.getOrPut(profile) { mutableListOf() }.add(waiter)
        main.postDelayed({
            if (!waiter.done) {
                waiter.done = true
                proxyWaiters[profile]?.remove(waiter)
                onReady(proxies[profile])
            }
        }, timeoutMs)
        if (requestedProfiles.add(profile)) {
            val requested = runCatching {
                adapter.getProfileProxy(app, proxyListener, profile)
            }.getOrDefault(false)
            if (!requested) {
                requestedProfiles.remove(profile)
                if (!waiter.done) {
                    waiter.done = true
                    proxyWaiters[profile]?.remove(waiter)
                    onReady(null)
                }
            }
        }
    }

    fun bluetoothAdapter(context: Context): BluetoothAdapter? = runCatching {
        val app = context.applicationContext ?: context
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: @Suppress("DEPRECATION") BluetoothAdapter.getDefaultAdapter()
    }.getOrNull()

    fun isBluetoothEnabled(context: Context): Boolean =
        runCatching { bluetoothAdapter(context)?.isEnabled == true }.getOrDefault(false)

    fun setBluetoothEnabled(context: Context, enable: Boolean): ControlResult {
        val adapter = bluetoothAdapter(context) ?: return ControlResult(false, "蓝牙服务不可用")
        val current = runCatching { adapter.isEnabled }.getOrDefault(false)
        if (current == enable) {
            return ControlResult(true, if (enable) "蓝牙已开启" else "蓝牙已关闭")
        }
        Logx.i(LogTags.SYS, "蓝牙开关操作", "enable" to enable)
        val api = runCatching {
            if (enable) adapter.enable() else adapter.disable()
        }.getOrDefault(false)
        if (api) return ControlResult(true, if (enable) "正在开启蓝牙" else "正在关闭蓝牙")
        val cmd = if (enable) "enable" else "disable"
        if (runShell(arrayOf("svc", "bluetooth", cmd)) ||
            runShell(arrayOf("cmd", "bluetooth_manager", cmd))
        ) {
            return ControlResult(true, if (enable) "正在开启蓝牙" else "正在关闭蓝牙")
        }
        Logx.w(LogTags.SYS, "蓝牙开关失败", "enable" to enable)
        return ControlResult(false, "蓝牙开关切换失败（缺少 BLUETOOTH_ADMIN/PRIVILEGED 权限）")
    }

    @SuppressLint("MissingPermission")
    fun bondedBluetoothDevices(context: Context): List<BtDevice> {
        val adapter = bluetoothAdapter(context) ?: return emptyList()
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) return emptyList()
        val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
        val connected = connectedBluetoothAddresses(context)
        return bonded.map { d ->
            val name = runCatching { d.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: d.address
            BtDevice(name, d.address, d.address in connected, true)
        }.sortedWith(compareByDescending<BtDevice> { it.connected }.thenBy { it.name })
    }

    private fun profileId(name: String): Int? = runCatching {
        BluetoothProfile::class.java.getField(name).getInt(null)
    }.getOrNull()

    @SuppressLint("MissingPermission")
    fun connectedBluetoothAddresses(context: Context): Set<String> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (btAddrCacheAt > 0L && now - btAddrCacheAt < 1200L) return btAddrCache
        val app = context.applicationContext ?: context
        val manager = runCatching {
            app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        }.getOrNull()
        val out = HashSet<String>()
        if (manager != null) {
            for (name in listOf(
                "A2DP_SINK",
                "HEADSET_CLIENT",
                "A2DP",
                "HEADSET",
                "AVRCP_CONTROLLER",
                "PBAP_CLIENT",
            )) {
                val profile = profileId(name) ?: continue
                runCatching {
                    manager.getConnectedDevices(profile).forEach { out.add(it.address.uppercase()) }
                }
            }
        }
        if (out.isEmpty()) out.addAll(connectedBluetoothAddressesFromDump())
        if (out.isEmpty()) {
            val bonded = runCatching { bluetoothAdapter(app)?.bondedDevices }.getOrNull().orEmpty()
            if (bonded.size == 1 && anyBluetoothProfileConnected(context)) {
                out.add(bonded.first().address.uppercase())
            }
        }
        btAddrCache = out
        btAddrCacheAt = now
        return out
    }

    private fun anyBluetoothProfileConnected(context: Context): Boolean {
        val adapter = bluetoothAdapter(context) ?: return false
        for (name in listOf("A2DP_SINK", "HEADSET_CLIENT", "A2DP", "HEADSET", "AVRCP_CONTROLLER")) {
            val id = profileId(name) ?: continue
            val state = runCatching { adapter.getProfileConnectionState(id) }.getOrDefault(-1)
            if (state == BluetoothProfile.STATE_CONNECTED) return true
        }
        return false
    }

    private fun connectedBluetoothAddressesFromDump(): Set<String> {
        val out = HashSet<String>()
        runCatching {
            val proc = ProcessBuilder("/system/bin/dumpsys", "bluetooth_manager")
                .redirectErrorStream(true)
                .start()
            try {
                val mac = Regex("(?i)([0-9a-f]{2}(?::[0-9a-f]{2}){5})")
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.contains("state=Connected", ignoreCase = true)) {
                            mac.find(line)?.let { m ->
                                out.add(m.groupValues[1].uppercase())
                            }
                        }
                    }
                }
            } finally {
                proc.destroy()
            }
        }
        return out
    }

    @SuppressLint("MissingPermission")
    fun startBluetoothDiscovery(context: Context): ControlResult {
        val adapter = bluetoothAdapter(context) ?: return ControlResult(false, "蓝牙服务不可用")
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
            return ControlResult(false, "请先开启蓝牙")
        }
        runCatching { adapter.cancelDiscovery() }
        val ok = runCatching { adapter.startDiscovery() }.getOrDefault(false)
        return if (ok) ControlResult(true, "正在扫描附近蓝牙设备") else ControlResult(false, "无法开始扫描（请检查定位权限）")
    }

    fun cancelBluetoothDiscovery(context: Context) {
        runCatching { bluetoothAdapter(context)?.cancelDiscovery() }
    }

    @SuppressLint("MissingPermission")
    fun pairBluetoothDevice(context: Context, address: String, onResult: (ControlResult) -> Unit) {
        val app = context.applicationContext ?: context
        val adapter = bluetoothAdapter(app)
        if (adapter == null) {
            onResult(ControlResult(false, "蓝牙服务不可用"))
            return
        }
        main.post {
            val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
            if (device == null) {
                onResult(ControlResult(false, "找不到该蓝牙设备"))
                return@post
            }
            val ok = runCatching { device.createBond() }.getOrDefault(false)
            onResult(if (ok) ControlResult(true, "正在配对，请稍候…") else ControlResult(false, "无法发起配对"))
        }
    }

    @SuppressLint("MissingPermission")
    fun connectBluetoothDevice(
        context: Context,
        address: String,
        connect: Boolean,
        onResult: (ControlResult) -> Unit,
    ) {
        val app = context.applicationContext ?: context
        val adapter = bluetoothAdapter(app)
        if (adapter == null) {
            onResult(ControlResult(false, "蓝牙服务不可用"))
            return
        }
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
            onResult(ControlResult(false, "请先开启蓝牙"))
            return
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            onResult(ControlResult(false, "找不到该蓝牙设备"))
            return
        }
        Logx.i(LogTags.SYS, "蓝牙设备操作", "address" to address, "connect" to connect)
        main.post {
            // 车机通常作为 A2DP Sink / Headset Client 接收手机音频；只请求 source 档位会绑定失败。
            val profiles = listOf("A2DP_SINK", "HEADSET_CLIENT", "A2DP", "HEADSET")
                .mapNotNull { profileId(it) }
                .distinct()
            var remaining = profiles.size
            var accepted = false
            var lastError: String? = null
            if (remaining == 0) {
                onResult(ControlResult(false, "操作失败：未找到可用的蓝牙连接服务"))
                return@post
            }
            profiles.forEach { profile ->
                withProfileProxy(app, profile) { proxy ->
                    if (proxy != null) {
                        val ok = runCatching {
                            val m = proxy.javaClass.getMethod(
                                if (connect) "connect" else "disconnect",
                                BluetoothDevice::class.java,
                            )
                            (m.invoke(proxy, device) as? Boolean) ?: false
                        }.onFailure {
                            lastError = it.javaClass.simpleName + ":" + it.message
                            Logx.w(LogTags.SYS, "蓝牙档位调用失败", "profile" to profile, "error" to lastError)
                        }.getOrDefault(false)
                        if (ok) accepted = true
                    } else {
                        Logx.d(LogTags.SYS, "蓝牙档位代理不可用", "profile" to profile)
                    }
                    remaining -= 1
                    if (remaining == 0) {
                        if (!accepted) {
                            val methodName = if (connect) "connect" else "disconnect"
                            val fallback = runCatching {
                                val m = device.javaClass.methods.firstOrNull {
                                    it.name == methodName && it.parameterCount == 0
                                } ?: return@runCatching false
                                (m.invoke(device) as? Boolean) ?: false
                            }.onFailure { lastError = lastError ?: (it.javaClass.simpleName + ":" + it.message) }
                                .getOrDefault(false)
                            if (fallback) accepted = true
                        }
                        if (accepted) btAddrCacheAt = 0L
                        onResult(
                            if (accepted) {
                                ControlResult(true, if (connect) "已发起蓝牙连接" else "已发起蓝牙断开")
                            } else {
                                ControlResult(false, "操作失败：${lastError ?: "设备不支持或权限不足"}")
                            },
                        )
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ WiFi

    private fun wifiManager(context: Context): WifiManager? = runCatching {
        val app = context.applicationContext ?: context
        app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }.getOrNull()

    fun isWifiEnabled(context: Context): Boolean =
        runCatching { wifiManager(context)?.isWifiEnabled == true }.getOrDefault(false)

    fun setWifiEnabled(context: Context, enable: Boolean): ControlResult {
        val app = context.applicationContext ?: context
        val wm = wifiManager(app) ?: return ControlResult(false, "WiFi 服务不可用")
        val current = runCatching { wm.isWifiEnabled }.getOrDefault(false)
        if (current == enable) {
            return ControlResult(true, if (enable) "WiFi 已开启" else "WiFi 已关闭")
        }
        Logx.i(LogTags.SYS, "WiFi 开关操作", "enable" to enable)
        val api = runCatching { wm.setWifiEnabled(enable) }.getOrDefault(false)
        if (api) return ControlResult(true, if (enable) "正在开启 WiFi" else "正在关闭 WiFi")
        // Android 10+ 对普通应用限制 setWifiEnabled；特权/系统应用拿 OVERRIDE_WIFI_CONFIG 后走隐藏重载可生效
        val hidden = runCatching {
            val m = wm.javaClass.getMethod("setWifiEnabled", String::class.java, Boolean::class.javaPrimitiveType)
            (m.invoke(wm, app.packageName, enable) as? Boolean) ?: false
        }.getOrDefault(false)
        if (hidden) return ControlResult(true, if (enable) "正在开启 WiFi" else "正在关闭 WiFi")
        val cmd = if (enable) "enable" else "disable"
        if (runShell(arrayOf("svc", "wifi", cmd)) ||
            runShell(arrayOf("cmd", "wifi", "set-wifi-enabled", if (enable) "enabled" else "disabled"))
        ) {
            return ControlResult(true, if (enable) "正在开启 WiFi" else "正在关闭 WiFi")
        }
        Logx.w(LogTags.SYS, "WiFi 开关失败", "enable" to enable)
        return ControlResult(false, "WiFi 开关切换失败（缺少 OVERRIDE_WIFI_CONFIG/NETWORK_SETTINGS 权限）")
    }

    fun wifiConnectedSsid(context: Context): String? = runCatching {
        val wm = wifiManager(context) ?: return@runCatching null
        if (!wm.isWifiEnabled) return@runCatching null
        val info = wm.connectionInfo ?: return@runCatching null
        if (info.supplicantState != SupplicantState.COMPLETED) return@runCatching null
        cleanSsid(info.ssid)
    }.getOrNull()

    private fun cleanSsid(raw: String?): String? {
        val s = raw?.trim()?.removeSurrounding("\"") ?: return null
        if (s.isEmpty() || s == "<unknown ssid>") return null
        return s
    }

    fun startWifiScan(context: Context): ControlResult {
        val wm = wifiManager(context) ?: return ControlResult(false, "WiFi 服务不可用")
        if (!runCatching { wm.isWifiEnabled }.getOrDefault(false)) {
            return ControlResult(false, "请先开启 WiFi")
        }
        val ok = runCatching { wm.startScan() }.getOrDefault(false)
        return if (ok) ControlResult(true, "正在扫描附近 WiFi") else ControlResult(false, "无法开始扫描（请检查定位权限）")
    }

    fun disconnectWifi(context: Context): ControlResult {
        val wm = wifiManager(context) ?: return ControlResult(false, "WiFi 服务不可用")
        val ok = runCatching { wm.disconnect() }.getOrDefault(false)
        return if (ok) ControlResult(true, "已断开当前 WiFi") else ControlResult(false, "断开失败")
    }

    @SuppressLint("MissingPermission")
    fun wifiNetworks(context: Context): List<WifiNetwork> {
        val wm = wifiManager(context) ?: return emptyList()
        if (!runCatching { wm.isWifiEnabled }.getOrDefault(false)) return emptyList()
        val connectedSsid = wifiConnectedSsid(context)
        val configured = runCatching { wm.configuredNetworks }.getOrNull().orEmpty()
        val savedBySsid = HashMap<String, WifiConfiguration>()
        for (cfg in configured) {
            val ssid = cleanSsid(cfg.SSID) ?: continue
            savedBySsid[ssid] = cfg
        }
        val bySsid = LinkedHashMap<String, WifiNetwork>()
        val results = runCatching { wm.scanResults }.getOrNull().orEmpty()
        for (r in results) {
            val ssid = cleanSsid(r.SSID) ?: continue
            val caps = r.capabilities ?: ""
            val secured = caps.contains("WPA", true) || caps.contains("WEP", true) ||
                caps.contains("SAE", true) || caps.contains("EAP", true)
            val security = when {
                caps.contains("SAE", true) -> "WPA3"
                caps.contains("WPA", true) -> "WPA/WPA2"
                caps.contains("WEP", true) -> "WEP"
                caps.contains("EAP", true) -> "WPA-Enterprise"
                else -> "开放"
            }
            val item = WifiNetwork(
                ssid = ssid,
                level = r.level,
                secured = secured,
                connected = ssid == connectedSsid,
                saved = savedBySsid.containsKey(ssid),
                security = security,
            )
            val old = bySsid[ssid]
            if (old == null || item.level > old.level) bySsid[ssid] = item
        }
        if (connectedSsid != null && connectedSsid !in bySsid) {
            bySsid[connectedSsid] = WifiNetwork(
                ssid = connectedSsid,
                level = -1,
                secured = savedBySsid[connectedSsid]?.let { isSecuredConfig(it) } ?: false,
                connected = true,
                saved = true,
                security = "已连接",
            )
        }
        for ((ssid, cfg) in savedBySsid) {
            if (ssid !in bySsid) {
                bySsid[ssid] = WifiNetwork(
                    ssid = ssid,
                    level = -1,
                    secured = isSecuredConfig(cfg),
                    connected = ssid == connectedSsid,
                    saved = true,
                    security = "已保存",
                )
            }
        }
        return bySsid.values.sortedWith(
            compareByDescending<WifiNetwork> { it.connected }
                .thenByDescending { it.saved }
                .thenByDescending { it.level }
                .thenBy { it.ssid },
        )
    }

    private fun isSecuredConfig(cfg: WifiConfiguration): Boolean = runCatching {
        !cfg.allowedKeyManagement.get(WifiConfiguration.KeyMgmt.NONE)
    }.getOrDefault(true)

    @SuppressLint("MissingPermission")
    fun connectWifi(context: Context, ssid: String, password: String?, security: String = ""): ControlResult {
        val wm = wifiManager(context) ?: return ControlResult(false, "WiFi 服务不可用")
        if (!runCatching { wm.isWifiEnabled }.getOrDefault(false)) {
            return ControlResult(false, "请先开启 WiFi")
        }
        Logx.i(LogTags.SYS, "WiFi 连接操作", "ssid" to ssid, "hasPassword" to !password.isNullOrEmpty())
        val configured = runCatching { wm.configuredNetworks }.getOrNull().orEmpty()
        val existing = configured.firstOrNull { cleanSsid(it.SSID) == ssid }
        val netId: Int
        if (existing != null) {
            netId = existing.networkId
        } else {
            val secured = security.isNotEmpty() && security != "开放" || !password.isNullOrEmpty()
            if (secured && password.isNullOrEmpty()) {
                return ControlResult(false, "该 WiFi 需要密码")
            }
            val cfg = WifiConfiguration().apply {
                SSID = "\"$ssid\""
                if (password.isNullOrEmpty()) {
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                } else if (security.contains("WEP", true)) {
                    wepKeys[0] = "\"$password\""
                    allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN)
                    allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.SHARED)
                } else if (security.contains("SAE", true)) {
                    preSharedKey = "\"$password\""
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.SAE)
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
                } else {
                    preSharedKey = "\"$password\""
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
                    allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN)
                    allowedProtocols.set(WifiConfiguration.Protocol.RSN)
                    allowedProtocols.set(WifiConfiguration.Protocol.WPA)
                }
            }
            netId = runCatching { wm.addNetwork(cfg) }.getOrDefault(-1)
        }
        if (netId == -1) {
            Logx.w(LogTags.SYS, "WiFi 连接失败：无法添加或找到网络", "ssid" to ssid)
            return ControlResult(false, "无法连接该网络（添加配置失败）")
        }
        val enabled = runCatching { wm.enableNetwork(netId, true) }.getOrDefault(false)
        runCatching { wm.saveConfiguration() }
        runCatching { wm.reconnect() }
        Logx.i(LogTags.SYS, "WiFi 连接请求", "ssid" to ssid, "netId" to netId, "enabled" to enabled)
        return if (enabled) ControlResult(true, "正在连接 $ssid") else ControlResult(false, "无法连接到 $ssid")
    }

    private fun runShell(cmd: Array<String>): Boolean = runCatching {
        val p = Runtime.getRuntime().exec(cmd)
        p.waitFor() == 0
    }.getOrDefault(false)
}
