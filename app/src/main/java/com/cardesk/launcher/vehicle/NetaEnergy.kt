package com.cardesk.launcher.vehicle

/** 哪吒增程版。单位 km、%，未知分项不能参与求和。 */
data class NetaEnergy(
    val electricKm: Int? = null,
    val fuelKm: Int? = null,
    val fuelPct: Int? = null,
    val batteryPct: Int? = null,
    val odometer: Int? = null,
) {
    val totalKm: Int? get() = if (electricKm != null && fuelKm != null) electricKm + fuelKm else null

    companion object {
        // HZ_STATE_CHARGE 0x21600620 是动力电池 SOC，不取慢充 CP 或小电瓶 SOC。
        private val event = Regex("""lastEvent:Property:0x([0-9a-fA-F]+),status:\s*0,.*?zone:0x0,floatValues: \[([^]]*)],int32Values: \[([^]]*)]""")
        fun parse(lines: Sequence<String>): NetaEnergy {
            val values = mutableMapOf<Int,Double>()
            for (line in lines) {
                if (!line.contains("lastEvent:Property:")) continue
                val m = event.find(line) ?: continue
                val id = m.groupValues[1].toIntOrNull(16) ?: continue
                if (id != 557844019 && id != 559941121 && id != 557846418 && id != 559941152 && id != 559941208) continue
                val n = m.groupValues[2].ifEmpty { m.groupValues[3] }.toDoubleOrNull() ?: continue
                if (n.isFinite()) values[id] = n
            }
            fun valid(id: Int, max: Int) = values[id]?.takeIf { it >= 0 && it <= max }?.toInt()
            return NetaEnergy(valid(557844019,2000),valid(559941121,3000),valid(557846418,100),
                valid(559941152,100),valid(559941208,2000000))
        }
    }
}
