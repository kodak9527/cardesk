package com.cardesk.navcheck;

/**
 * 定位自愈的判定逻辑。纯 Java，不依赖 Android，可直接在 JVM 上单测。
 *
 * 调用方把观测结果整理成 Snapshot 传进来，判定器不做任何 IO，
 * 也不自己维护时间线——时间线全部体现在 Snapshot 的字段上。
 *
 * 两种停摆指纹（都是实车观测到的）：
 *
 * A. 引擎活着但解算不出来：
 *    可见卫星够多，但参与解算的卫星恒为 0，系统 GPS 随之不再产出定位。
 *    地库 / 遮挡时引擎同样没有定位，但可见卫星数很少（&lt; MIN_VISIBLE_SATS），
 *    用可见卫星数区分；并且要求异常状态持续 ANOMALY_HOLD_MS 才算停摆，
 *    避免刚驶出地库、第一帧就误判。
 *
 * B. HAL 会话死了（车机休眠唤醒后的典型故障，2026-12-31 18:00 实车确认）：
 *    GNSS 模块与 TBOX 一直在送有效定位（pty 上 GGA/RMC 每秒更新、9 颗星 HDOP 0.4），
 *    但框架一个字节都收不到：卫星状态回调不触发，定位也不出。
 *    只有"监听注册成功、并且曾经收到过回调"的前提下，静默才算会话死；
 *    监听没起来、引擎主动 onStopped、刚启动或刚唤醒的宽限期都不算。
 */
public final class HealPolicy {

    /** 系统 GPS 超过这么久没有新定位，才算停摆 */
    public static final long STALL_MS = 180_000L;
    /** 卫星状态流静默超过这么久，认为 HAL 会话死了 */
    public static final long SAT_DEAD_MS = 45_000L;
    /** 会话死了时，系统 GPS 超过这么久没定位才算异常 */
    public static final long FIX_DEAD_MS = 60_000L;
    /** 指纹 A 要求异常状态持续这么久，避免刚出地库误判 */
    public static final long ANOMALY_HOLD_MS = 60_000L;
    /** 刚开始观测（或刚唤醒）后的宽限期，这期间不自愈 */
    public static final long OBSERVE_GRACE_MS = 120_000L;
    /** 一次自愈最多等待引擎多久恢复 */
    public static final long HEAL_WAIT_MS = 300_000L;
    /** 两次自愈之间的冷却，避免反复折腾 */
    public static final long COOLDOWN_MS = 900_000L;
    /** 可见卫星少于这个数，视为地库 / 遮挡，不自愈 */
    public static final int MIN_VISIBLE_SATS = 4;

    public static final int MONITOR = 0;   // 继续观察
    public static final int TRIGGER = 1;   // 应当执行自愈
    public static final int WAIT = 2;      // 自愈进行中
    public static final int COOLDOWN = 3;  // 自愈冷却期内，或本次停摆已自愈过

    private HealPolicy() {}

    /** 一次判定需要的全部观测状态。 */
    public static final class Snapshot {
        public final long now;
        /** 本轮观测的起点（服务启动、或检测到唤醒时重置） */
        public final long obsStartAt;
        /** 最近一次系统 GPS 定位回调时刻，0 表示从未有过 */
        public final long lastFixAt;
        /** 最近一次卫星状态回调时刻，0 表示从未有过 */
        public final long lastSatAt;
        /** 指纹 A 异常状态（可见够多但 used=0）开始的时刻，0 表示当前没有异常 */
        public final long anomalySince;
        /** 上次自愈开始的时刻，0 表示从未自愈过 */
        public final long lastHealAt;
        /** 本次自愈开始的时刻 */
        public final long healStartAt;
        public final int visible;
        public final int used;
        public final boolean masterOn;
        public final boolean vendorOn;
        public final boolean healing;
        /** 本次停摆已经消耗过一次恢复机会 */
        public final boolean recoveryUsed;
        /** 卫星状态回调注册成功 */
        public final boolean watching;
        /** 曾经收到过卫星状态回调 */
        public final boolean satFlowed;
        /** 引擎主动停掉了状态回调 */
        public final boolean satStopped;

        public Snapshot(long now, long obsStartAt, long lastFixAt, long lastSatAt,
                        long anomalySince, long lastHealAt, long healStartAt,
                        int visible, int used, boolean masterOn, boolean vendorOn,
                        boolean healing, boolean recoveryUsed, boolean watching,
                        boolean satFlowed, boolean satStopped) {
            this.now = now;
            this.obsStartAt = obsStartAt;
            this.lastFixAt = lastFixAt;
            this.lastSatAt = lastSatAt;
            this.anomalySince = anomalySince;
            this.lastHealAt = lastHealAt;
            this.healStartAt = healStartAt;
            this.visible = visible;
            this.used = used;
            this.masterOn = masterOn;
            this.vendorOn = vendorOn;
            this.healing = healing;
            this.recoveryUsed = recoveryUsed;
            this.watching = watching;
            this.satFlowed = satFlowed;
            this.satStopped = satStopped;
        }
    }

    /**
     * @return MONITOR / TRIGGER / WAIT / COOLDOWN
     */
    public static int decide(Snapshot s) {
        // 用户自己关掉了定位或原厂定位授权：不要自作主张打开
        if (!s.masterOn || !s.vendorOn) return MONITOR;
        // 正在自愈：等它跑完，超时后回到观察
        if (s.healing) return (s.now - s.healStartAt < HEAL_WAIT_MS) ? WAIT : MONITOR;
        // 冷却期，避免反复折腾
        if (s.lastHealAt != 0 && s.now - s.lastHealAt < COOLDOWN_MS) return COOLDOWN;
        // 本次停摆已经消耗过恢复机会，等引擎自己恢复
        if (s.recoveryUsed) return COOLDOWN;
        // 刚起来或刚唤醒，先观察一会儿
        if (s.now - s.obsStartAt < OBSERVE_GRACE_MS) return MONITOR;
        // 监听本身没起来，或者引擎主动停了回调：无从判断，不自愈
        if (!s.watching || s.satStopped) return MONITOR;

        // 指纹 B：曾经有回调，现在完全静默——HAL 会话死了
        if (s.satFlowed && s.now - s.lastSatAt > SAT_DEAD_MS) {
            long fixSince = s.lastFixAt == 0 ? s.obsStartAt : s.lastFixAt;
            return s.now - fixSince > FIX_DEAD_MS ? TRIGGER : MONITOR;
        }
        // 从未收到过状态流：没有基准，不判停摆
        if (!s.satFlowed) return MONITOR;
        // 系统 GPS 还有新定位：一切正常
        if (s.lastFixAt != 0 && s.now - s.lastFixAt < STALL_MS) return MONITOR;
        // 地库 / 遮挡：可见卫星太少，引擎本来就定位不了
        if (s.visible < MIN_VISIBLE_SATS) return MONITOR;
        // 引擎还在用卫星，说明有解算在进行
        if (s.used > 0) return MONITOR;
        // 指纹 A：异常状态必须持续足够久
        if (s.anomalySince == 0 || s.now - s.anomalySince < ANOMALY_HOLD_MS) return MONITOR;
        return TRIGGER;
    }

    /**
     * 休眠时长。elapsedRealtime 含休眠时间，uptimeMillis 不含，
     * 两者之差就是系统睡着的那段时间，用来识别"刚唤醒"。
     */
    public static long sleepGap(long elapsedRealtime, long uptimeMillis) {
        return elapsedRealtime - uptimeMillis;
    }
}
