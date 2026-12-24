package com.cardesk.launcher.vehicle

/** 哪吒 L 智驾 / ADAS / 交通标志识别状态（HZ VHAL 只读汇总）。 */
data class NetaAssist(
    val accOn: Boolean? = null,
    val accState: Int? = null,
    val accSpeedSet: Int? = null,
    val accDistanceSet: Int? = null,
    val tsrOn: Boolean? = null,
    val tsrSpeedSign: Int? = null,
    val lcaOn: Boolean? = null,
    val lcaState: Int? = null,
    val alcOn: Boolean? = null,
    val alcState: Int? = null,
    val ldwWarnState: Int? = null,
    val nnpOn: Boolean? = null,
    val nnpState: Int? = null,
    val pilotOn: Boolean? = null,
    val pilotState: Int? = null,
    val hpaOn: Boolean? = null,
    val hpaGuideOn: Boolean? = null,
) {
    val hasAny: Boolean
        get() = listOf(
            accOn, accState, accSpeedSet, accDistanceSet, tsrOn, tsrSpeedSign,
            lcaOn, lcaState, alcOn, alcState, ldwWarnState,
            nnpOn, nnpState, pilotOn, pilotState, hpaOn, hpaGuideOn,
        ).any { it != null }

    companion object {
        fun accStateLabel(v: Int?): String? = when (v) {
            0 -> "默认"
            1 -> "待机/满足"
            2 -> "开启"
            3 -> "加速"
            4 -> "停车等待"
            5, 6 -> "静止待起步"
            7 -> "静止保持"
            else -> null
        }

        fun pilotStateLabel(v: Int?): String? = when (v) {
            0 -> "关闭"
            1 -> "待机"
            2 -> "激活"
            3 -> "暂停(接管)"
            4 -> "错误"
            5 -> "被动"
            else -> null
        }

        fun nnpStateLabel(v: Int?): String? = when (v) {
            0 -> "关闭"
            1 -> "待开启"
            2 -> "已开启"
            3 -> "变道中"
            4 -> "暂停(接管)"
            5 -> "降级 LCC"
            6 -> "故障"
            else -> null
        }

        fun tsrSpeedLimit(v: Int?): Int? = when (v) {
            5 -> 30
            7 -> 40
            9 -> 60
            11 -> 80
            else -> null
        }

        fun accDistanceLabel(v: Int?): String? = when (v) {
            1, 2, 3, 4 -> "$v 档"
            else -> null
        }
    }
}
