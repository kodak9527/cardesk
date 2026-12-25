package com.cardesk.launcher.vehicle

import android.content.Context
import android.os.IBinder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import com.cardesk.launcher.vehicle.HvacIds as H

/** 哪吒 L 的 HZ 属性编码与 AOSP、ECARX 均不通用。 */
internal class NetaLGateway(private val context: Context) : VehicleGateway {
    override val id = "netal"
    override val displayName = "哪吒 L · HZ"
    override var on360State: ((Boolean) -> Unit)? = null
    private val listeners = CopyOnWriteArrayList<(Int, Int, Int) -> Unit>()
    private val worker = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var error: String? = null
    @Volatile private var service: Any? = null
    @Volatile private var active = false
    @Volatile private var visible: Set<Int>? = null
    data class Readings(val speed: Int?, val time: Long)
    @Volatile var readings: Readings? = null
        private set
    @Volatile private var lastEnergy: NetaEnergy? = null
    @Volatile private var sampledAt = -60000L
    @Volatile private var lastAssist: NetaAssist? = null
    @Volatile private var assistAt = -60000L
    fun energy(): NetaEnergy? = lastEnergy?.takeIf {
        android.os.SystemClock.elapsedRealtime() - sampledAt < 35000
    }
    fun assist(): NetaAssist? = lastAssist?.takeIf {
        android.os.SystemClock.elapsedRealtime() - assistAt < 6000
    }

    private fun optBool(id: Int): Boolean? =
        number(id)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 }

    private fun optInt(id: Int, range: IntRange): Int? =
        number(id)?.toInt()?.takeIf { it in range }

    private fun pollAssist() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - assistAt < 4000) return
        val state = NetaAssist(
            accOn = optBool(557844651),
            accState = optInt(557844528, 0..7),
            accSpeedSet = optInt(557844534, 1..200),
            accDistanceSet = optInt(557844537, 1..4),
            tsrOn = optBool(557844499),
            tsrSpeedSign = optInt(557844500, 0..20),
            lcaOn = optBool(557844517),
            lcaState = optInt(557844519, 0..20),
            alcOn = optBool(557844523),
            alcState = optInt(557844527, 0..20),
            ldwWarnState = optInt(557844483, 0..20),
            nnpOn = optBool(557844546),
            nnpState = optInt(557844548, 0..6),
            pilotOn = optBool(557844696),
            pilotState = optInt(557844724, 0..5),
            hpaOn = optBool(557845551),
            hpaGuideOn = optBool(557848578),
        )
        lastAssist = state
        assistAt = now
    }

    fun mirrorFolded(): Boolean? =
        number(557843779)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 }

    fun trunkOpen(): Boolean? {
        val status = number(557843868)?.toInt()
        if (status != null) {
            return when (status) {
                2, 3 -> true
                0, 1 -> false
                else -> null
            }
        }
        return number(557843800)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 }
    }

    /**
     * HZ 油箱口锁状态：0=锁止，1=解锁/可开启。
     * 之前按 1=locked 解读/写入，界面与实车恰好相反；这里统一按实车语义取反。
     */
    fun oilCapLocked(): Boolean? =
        number(557844040)?.toInt()?.takeIf { it in 0..1 }?.let { it == 0 }

    fun setMirrorFolded(folded: Boolean): Boolean =
        writeRaw(557843779, 0, if (folded) 1 else 0)

    fun setTrunkOpen(open: Boolean): Boolean =
        writeRaw(557843800, 0, if (open) 1 else 0)

    fun setOilCapLocked(locked: Boolean): Boolean =
        writeRaw(557844040, 0, if (locked) 0 else 1)

    private fun pollEnergy() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - sampledAt < 15000) return
        val sample = runCatching {
            if (context.checkSelfPermission("android.permission.DUMP") != 0) return@runCatching null
            val proc = ProcessBuilder("/system/bin/dumpsys","-t","4","car_service","--hal")
                .redirectErrorStream(true).start()
            try {
                proc.inputStream.bufferedReader().useLines { NetaEnergy.parse(it) }
            } finally { proc.destroy() }
        }.onFailure { android.util.Log.w("CarDesk/NetaL","诊断不可用：${it.javaClass.simpleName}") }.getOrNull()
        // 特权安装（CAR_VENDOR_EXTENSION 已授予）后直接读 HZ 属性，不依赖诊断快照里是否还有历史事件。
        val direct = NetaEnergy(
            electricKm = number(557844019)?.toInt()?.takeIf { it in 0..2000 },
            fuelKm = number(559941121)?.toInt()?.takeIf { it in 0..3000 },
            fuelPct = number(557846418)?.toInt()?.takeIf { it in 0..100 },
            batteryPct = number(559941152)?.toInt()?.takeIf { it in 0..100 },
            odometer = number(559941208)?.toInt()?.takeIf { it in 0..2000000 },
        )
        val merged = NetaEnergy(
            electricKm = direct.electricKm ?: sample?.electricKm,
            fuelKm = direct.fuelKm ?: sample?.fuelKm,
            fuelPct = direct.fuelPct ?: sample?.fuelPct,
            batteryPct = direct.batteryPct ?: sample?.batteryPct,
            odometer = direct.odometer ?: sample?.odometer,
        )
        if (merged != lastEnergy || sampledAt < 0) {
            android.util.Log.i("CarDesk/NetaL","增程能源：电量=${merged.batteryPct} 电程=${merged.electricKm} 油程=${merged.fuelKm} 油量=${merged.fuelPct} 里程=${merged.odometer}")
        }
        lastEnergy = merged
        sampledAt = now
    }

    private val properties = mapOf(
        H.AUTO to 557843733, H.TEMP_DUAL to 557843734, H.AC to 557843735,
        H.AC_MAX to 557843736, H.CIRCULATION to 557843738, H.POWER to 557843739,
        H.FAN_SPEED to 557843740, H.BLOWING to 557843746, H.DEFROST_FRONT to 557843967,
        H.DEFROST_REAR to 591398169, H.TEMP to 627049759,
        // 参考 HZEP32 适配资料（uni-launcher-neta）：座椅加热/通风 0..3，area 1=主驾 4=副驾
        H.SEAT_HEAT to 624952679, H.SEAT_VENT to 624952678,
        // 座椅按摩模式 0..7（6=关闭），强度 0..4（4=关闭），area 1=主驾 4=副驾
        H.SEAT_MASSAGE to 624952687, H.SEAT_MASSAGE_LEVEL to 624952688
    )
    private val TIRE_PRESSURE_ID = 560006527   // 0x2161057f HZ_BDCS4_TYRE_PRESSURE float[4] kPa
    private val MAINTENANCE_ID = 557844144     // 0x214006b0 HZ_VEHICLE_REMAIN_KM
    private val PM25_ID = 557843966            // 0x214005fe HZ_HVAC_PM25_STATUS
    private val SPEED_FALLBACK_ID = 559941197   // 0x2160064d HZ_SPEED_STATUS float km/h
    private val DRIVE_MODE_ID = 557844010      // 0x2140062a HZ_DRIVE_MODE_SET 1=节能 2=运动 3=舒适
    private val POWER_MODE_ID = 557844094      // 0x2140067e HZ_POWER_MODE 0=OFF 1=ACC 2=ON 3=CRANK
    private val LBATT_VOLTAGE_ID = 559943573   // 0x21600f95 HZ_LBATT_VOLTAGE 小电瓶电压 V
    private val OIL_LOW_PRESSURE_ID = 557843972 // 0x21400604 HZ_PWRSYS_ENGINE_OIL_LOW_PRESSURE
    private val COOLANT_REMAIN_KM_ID = 557844148 // 0x214006b4 HZ_COOLANT_REMAIN_KM
    private val WPC_STATUS_ID = 557846272      // 0x21400f00 HZ_WPC_STATUS 1=待机 2=充电中 10=充满
    private val WPC_ON_ID = 557846273          // 0x21400f01 HZ_WPC_ON 0=OFF 1=ON
    private val TRIP_START_ODOMETER_ID = 559941278 // 0x2160069e HZ_START_ODOMETER 自启动后里程
    private val TRIP_START_TIME_ID = 557909661     // 0x2141069d HZ_START_TRAVEL_TIME 启动行驶时间 (INT32_VEC)
    private val WINDOW_POS_ID = 0x13400bc0         // AOSP WINDOW_POS：本车按 16/64/256/1024 注册四窗
    private val WINDOW_AREAS = intArrayOf(16, 64, 256, 1024) // FL/FR/RL/RR
    private val modes = listOf(1,2,4,3,5,6,7)
    private val cycles = listOf(H.CIRC_INNER,H.CIRC_OUTSIDE,H.CIRC_AUTO)
    private val propertyClass = "android.car.hardware.property.ICarProperty"

    private fun bindService(): Any? = runCatching {
        fun proxy(name: String, binder: Any?) = Class.forName("$name\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null,binder)
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService",String::class.java).invoke(null,"car_service")
        val car = proxy("android.car.ICar",binder)
        proxy(propertyClass,Class.forName("android.car.ICar")
            .getMethod("getCarService",String::class.java).invoke(car,"property"))
    }.getOrNull()

    override fun connect(onResult: (Boolean) -> Unit) {
        active = true
        CarProperties.attach(context)
        worker.scheduleWithFixedDelay({
            runCatching {
                if (service == null) service = bindService()
                if (visible == null) {
                    CarProperties.propertyConfigs()?.takeIf { it.isNotEmpty() }?.let { configs ->
                        visible = configs.map { it.propertyId }.toSet()
                        android.util.Log.i("CarDesk/NetaL", "应用可见属性 ID = $visible")
                    }
                }
                pollEnergy()
                pollAssist()
                readings = Readings(speed(), android.os.SystemClock.elapsedRealtime())
                val snapshot = readAll()
                snapshot.forEach { (f,v) -> listeners.forEach { it(f,H.ZONE_DRIVER,v) } }
                for ((func, zone) in listOf(
                    H.TEMP to H.ZONE_PASSENGER,
                    H.SEAT_HEAT to H.ZONE_PASSENGER,
                    H.SEAT_VENT to H.ZONE_PASSENGER,
                    H.SEAT_HEAT to H.ZONE_DRIVER,
                    H.SEAT_VENT to H.ZONE_DRIVER,
                    H.SEAT_MASSAGE to H.ZONE_PASSENGER,
                    H.SEAT_MASSAGE_LEVEL to H.ZONE_PASSENGER,
                    H.SEAT_MASSAGE to H.ZONE_DRIVER,
                    H.SEAT_MASSAGE_LEVEL to H.ZONE_DRIVER,
                )) {
                    readValue(func, zone)?.let { v -> listeners.forEach { it(func, zone, v) } }
                }
            }.onFailure { error = it.message }
        },0,2,TimeUnit.SECONDS)
        onResult(true) // 保持真实通道，车辆服务稍后启动时由轮询重连。
    }

    fun refreshPermissions() {
        CarProperties.invalidatePropertyConfigs()
        visible = null
        readings = null
    }

    override fun disconnect() {
        active = false
        worker.shutdownNow()
        listeners.clear()
        service = null
    }
    override fun isConnected() = active && (service != null || CarProperties.isAvailable())
    override fun lastError() = error
    override fun registerListener(listener: (Int,Int,Int)->Unit) { listeners.add(listener) }
    override fun unregisterListener(listener: (Int,Int,Int)->Unit) { listeners.remove(listener) }

    private fun rawValue(id: Int, area: Int = 0): Any? {
        val s = service
        if (s != null) {
            return runCatching {
                val v = Class.forName(propertyClass).getMethod("getProperty",Integer.TYPE,Integer.TYPE)
                    .invoke(s,id,area) ?: return null
                if (v.javaClass.getMethod("getStatus").invoke(v) != 0) return null
                v.javaClass.getMethod("getValue").invoke(v)
            }.onFailure {
                if (it.cause is android.os.DeadObjectException) service = null
            }.getOrNull()
        }
        return CarProperties.readAnyViaClass(id, area)
    }

    private fun number(id: Int, area: Int = 0): Double? {
        val v = rawValue(id, area) as? Number ?: return null
        return v.toDouble().takeIf { it.isFinite() }
    }

    private fun intVec(id: Int, area: Int = 0): IntArray? {
        val raw = rawValue(id, area) ?: return null
        return when (raw) {
            is IntArray -> raw
            is Array<*> -> raw.mapNotNull { (it as? Number)?.toInt() }.toIntArray().takeIf { it.isNotEmpty() }
            is Number -> intArrayOf(raw.toInt())
            else -> null
        }
    }

    fun windowsOpen(): BooleanArray? {
        val values = FloatArray(4)
        val parts = ArrayList<String>(4)
        for (i in 0 until 4) {
            val area = WINDOW_AREAS[i]
            val raw = rawValue(WINDOW_POS_ID, area)
            parts += "$area=${raw?.let { "${it.javaClass.simpleName}:$it" } ?: "null"}"
            val v = (raw as? Number)?.toFloat()
            if (v == null || !v.isFinite() || v < 0f || v > 100.5f) {
                android.util.Log.d("CarDesk/NetaL", "车窗原始值不完整 ${parts.joinToString(" ")}")
                return null
            }
            values[i] = v
        }
        android.util.Log.d("CarDesk/NetaL", "车窗原始值 ${parts.joinToString(" ")}")
        return BooleanArray(4) { values[it] > 0.5f }
    }

    fun tripDistanceKm(): Double? = number(TRIP_START_ODOMETER_ID)?.takeIf { it in 0.0..99999.0 && it.isFinite() }

    fun tripDurationMs(): Double? {
        val v = intVec(TRIP_START_TIME_ID) ?: return null
        val ms = when {
            v.size >= 3 -> (v[0] * 3600L + v[1] * 60L + v[2]) * 1000L
            v.size == 2 -> (v[0] * 60L + v[1]) * 60_000L
            v.size == 1 -> {
                val n = v[0]
                when {
                    n <= 0 -> 0L
                    n > 100000 -> n.toLong() // 已是毫秒
                    n > 1000 -> n * 1000L    // 已是秒
                    else -> n * 60_000L      // 分钟
                }
            }
            else -> return null
        }
        return ms?.takeIf { it >= 0 }?.toDouble()
    }

    fun gear(): Char? {
        // HZ 的 4 是 D，Android VehicleGear 的 4 是 P。绝不能混用。
        return when (number(557844012)?.toInt()) {
            1 -> 'P'; 2 -> 'R'; 3 -> 'N'; 4 -> 'D'; 5 -> 'S'
            null -> when ((number(289408000) ?: number(289408001))?.toInt()) {
                1 -> 'N'; 2 -> 'R'; 4 -> 'P'; 8 -> 'D'; else -> null
            }
            else -> null
        }
    }
    override fun rangeKm() = energy()?.totalKm
    override fun fuelPercent() = energy()?.fuelPct
    override fun ambientTempC() = (number(559945996) ?: number(291505923))?.takeIf { it in -60.0..80.0 }?.toFloat()
    fun body(): BodyState.Result {
        val doors = listOf(1,4,16,64).map {
            when(number(641729875,it)?.toInt()) { 0 -> true; 1,2 -> false; else -> null }
        }
        val hood = when(number(557843793)?.toInt()) { 0 -> true; 1 -> false; else -> null }
        val trunk = when(number(557843868)?.toInt()) { 1 -> true; 0,2,3,4 -> false; else -> null }
        val all = doors + hood + trunk
        return BodyState.Result(false in all || null !in all, all.all { it == true },doors,hood,trunk,id)
    }
    fun odometer() = energy()?.odometer ?: number(559941208)?.takeIf { it in 0.0..2000000.0 }?.toInt()
    fun speed() = (number(559941267) ?: number(SPEED_FALLBACK_ID) ?: number(291504647)?.times(3.6))
        ?.takeIf { it in 0.0..300.0 }?.toInt()

    fun maintenanceKm(): Int? = number(MAINTENANCE_ID)?.toInt()?.takeIf { it in 1..100000 }
    fun pm25(): Int? = number(PM25_ID)?.toInt()?.takeIf { it in 1..2000 }

    fun powerMode(): Int? = number(POWER_MODE_ID)?.toInt()?.takeIf { it in 0..3 }

    fun lbattVoltage(): Float? {
        val raw = number(LBATT_VOLTAGE_ID)?.toFloat() ?: return null
        return when {
            raw in 5f..30f -> raw
            raw in 50f..300f -> raw / 10f
            else -> null
        }
    }

    fun oilLowPressure(): Int? = number(OIL_LOW_PRESSURE_ID)?.toInt()?.takeIf { it in 0..1 }

    fun coolantRemainKm(): Int? = number(COOLANT_REMAIN_KM_ID)?.toInt()?.takeIf { it in 0..40000 }

    fun wpcStatus(): Int? = number(WPC_STATUS_ID)?.toInt()?.takeIf { it in 0..10 }

    fun wpcEnabled(): Boolean? = number(WPC_ON_ID)?.toInt()?.takeIf { it in 0..1 }?.let { it == 1 }

    private fun readNetaDriveMode(): Int? = when (number(DRIVE_MODE_ID)?.toInt()) {
        1 -> DriveMode.SELECTION_ECO
        2 -> DriveMode.SELECTION_SPORT
        3 -> DriveMode.SELECTION_COMFORT
        else -> null
    }

    private fun writeNetaDriveMode(target: Int): Boolean {
        val raw = when (target) {
            DriveMode.SELECTION_ECO -> 1
            DriveMode.SELECTION_SPORT -> 2
            DriveMode.SELECTION_COMFORT -> 3
            else -> return false
        }
        return writeRaw(DRIVE_MODE_ID, 0, raw)
    }

    override fun readFunction(func: Int): Int? =
        if (func == DriveMode.FUNCTION_DRIVE_MODE_SELECT) readNetaDriveMode()
        else readValue(func, 0)

    override fun writeFunction(func: Int, value: Int): Boolean =
        if (func == DriveMode.FUNCTION_DRIVE_MODE_SELECT) writeNetaDriveMode(value)
        else setHvac(func, 0, value)

    override fun writeSelectFunction(func: Int, value: Int): Boolean =
        if (func == DriveMode.FUNCTION_DRIVE_MODE_SELECT) writeNetaDriveMode(value)
        else writeFunction(func, value)

    override fun supportedFunctionValues(func: Int): IntArray? =
        if (func == DriveMode.FUNCTION_DRIVE_MODE_SELECT) {
            intArrayOf(
                DriveMode.SELECTION_ECO,
                DriveMode.SELECTION_COMFORT,
                DriveMode.SELECTION_SPORT,
            )
        } else null

    override fun tirePressures(): FloatArray? {
        val raw = floatArray(TIRE_PRESSURE_ID) ?: return null
        if (raw.size < 4) return null
        val values = FloatArray(4) { i -> raw[i].takeIf { it.isFinite() && it > 0f } ?: return null }
        // HZ 属性单位为 kPa（约 240）；CarDesk 胎压展示按 /100 转 bar。若固件直接回 bar 则补齐量纲。
        return if (values.max() < 10f) FloatArray(4) { values[it] * 100f } else values
    }

    private fun floatArray(id: Int, area: Int = 0): FloatArray? {
        val s = service
        if (s != null) {
            val value = runCatching {
                val v = Class.forName(propertyClass).getMethod("getProperty", Integer.TYPE, Integer.TYPE)
                    .invoke(s, id, area) ?: return@runCatching null
                if (v.javaClass.getMethod("getStatus").invoke(v) != 0) return@runCatching null
                v.javaClass.getMethod("getValue").invoke(v)
            }.onFailure {
                if (it.cause is android.os.DeadObjectException) service = null
            }.getOrNull()
            return toFloats(value)
        }
        return null
    }

    private fun toFloats(value: Any?): FloatArray? = when (value) {
        is FloatArray -> value
        is Array<*> -> FloatArray(value.size) { (value[it] as? Number)?.toFloat() ?: Float.NaN }
        else -> null
    }

    private fun area(f: Int, zone: Int) = when(f) {
        H.TEMP, H.SEAT_HEAT, H.SEAT_VENT, H.SEAT_MASSAGE, H.SEAT_MASSAGE_LEVEL -> zone
        H.DEFROST_REAR -> 2
        else -> 0
    }
    private fun key(f: Int) = if (f == H.DEFROST_FRONT_MAX) H.DEFROST_FRONT else f
    override fun readAll() = properties.keys.mapNotNull { f ->
        readValue(f,H.ZONE_DRIVER)?.let { f to it }
    }.toMap()
    override fun readValue(func: Int, zone: Int): Int? {
        if (func == DriveMode.FUNCTION_DRIVE_MODE_SELECT) return readNetaDriveMode()
        val f = key(func)
        val n = number(properties[f] ?: return null,area(f,zone)) ?: return null
        val raw = n.toInt()
        return when(f) {
            H.TEMP -> n.takeIf { it in 16.0..32.0 }?.let { HvacCodec.tempRaw(it.toFloat()) }
            H.CIRCULATION -> cycles.getOrNull(raw)
            H.BLOWING -> modes.indexOf(raw).takeIf { it >= 0 }?.let { HvacCodec.blowingRaw(it) }
            H.FAN_SPEED -> raw.takeIf { it in 0..10 }?.let { HvacCodec.fanRaw(it) }
            H.SEAT_HEAT, H.SEAT_VENT -> raw.takeIf { it in 0..3 }?.let { HvacCodec.seatRaw(f, it) }
            H.SEAT_MASSAGE -> when (raw) { in 1..5 -> 1; 0, 6 -> 0; else -> null }
            // 实车按摩强度 4=关闭，0 也按关闭处理；1..3 为三档强度。
            H.SEAT_MASSAGE_LEVEL -> when (raw) { in 1..3 -> raw; 0, 4 -> 0; else -> null }
            else -> raw.takeIf { it in 0..1 }
        }
    }
    override fun setTemp(zone: Int, celsius: Float): Boolean {
        if (zone !in listOf(1,4) || celsius !in 16f..32f || celsius*2 % 1f != 0f) return false
        return write(H.TEMP,zone,celsius)
    }
    override fun setHvac(func: Int, zone: Int, value: Int): Boolean {
        if (func == DriveMode.FUNCTION_DRIVE_MODE_SELECT) return writeNetaDriveMode(value)
        val f = key(func)
        val raw = when(f) {
            H.TEMP -> return setTemp(zone,HvacCodec.tempFromRaw(value))
            H.CIRCULATION -> cycles.indexOf(value).takeIf { it >= 0 }
            H.BLOWING -> modes.getOrNull(value-H.BLOWING_FACE)
            H.FAN_SPEED -> if (value == 0) 0 else (value-H.FAN_SPEED).takeIf { it in 1..H.FAN_MAX }
            H.SEAT_HEAT, H.SEAT_VENT -> HvacCodec.seatLevel(f, value).takeIf { it in 0..3 }
            H.SEAT_MASSAGE -> when (value) { 0 -> 6; in 1..5 -> 1; else -> return false }
            H.SEAT_MASSAGE_LEVEL -> when (value) { 0 -> 4; in 1..3 -> value; else -> return false }
            else -> value.takeIf { it in 0..1 }
        } ?: return false
        return write(f,zone,raw)
    }

    private fun write(f: Int, zone: Int, value: Number): Boolean {
        val prop = properties[f] ?: return false
        return writeRaw(prop, area(f, zone), value)
    }

    private fun writeRaw(prop: Int, a: Int, value: Number): Boolean {
        if (!isConnected()) return false
        return runCatching {
            // 必须优先用 CarPropertyManager.setIntProperty/setFloatProperty（参考 uni-launcher-neta）；
            // Android 11 的 ICarProperty.setProperty 签名带回回调 listener，旧的一参数反射会抛
            // NoSuchMethodException。CarPropertyManager 不可用时再按两参数 AIDL 兜底。
            val m = runCatching { CarProperties.manager() }.getOrNull()
            if (m != null) {
                val method = if (value is Float) "setFloatProperty" else "setIntProperty"
                val type = if (value is Float) java.lang.Float.TYPE else Integer.TYPE
                m.javaClass.getMethod(method,Integer.TYPE,Integer.TYPE,type).invoke(m,prop,a,value)
            } else {
                val s = checkNotNull(service)
                val cpvClass = Class.forName("android.car.hardware.CarPropertyValue")
                val obj = cpvClass.getConstructor(Integer.TYPE,Integer.TYPE,Any::class.java)
                    .newInstance(prop,a,value)
                val listenerClass = Class.forName("android.car.hardware.property.ICarPropertyEventListener")
                Class.forName(propertyClass).getMethod("setProperty",cpvClass,listenerClass)
                    .invoke(s,obj,null)
            }
            error = null
            true
        }.getOrElse { error = "HZ $prop 写入失败：${it.cause ?: it}"; false }
    }
}
