package com.cardesk.navcheck;

/**
 * 定位自愈的判定逻辑。纯 Java，不依赖 Android，可直接在 JVM 上单测。
 *
 * 停摆的指纹（来自实车 dumpsys 与 GnssStatus 观测，两个进程互证）：
 *   - GNSS 引擎活着，仍在持续上报卫星状态（可见卫星 &gt; 0）
 *   - 但 usedInFix 恒为 0，引擎无法解算定位
 *   - 系统 GPS provider 随之不再产出任何定位
 * 地库 / 遮挡时引擎同样没有定位，但可见卫星数很少（&lt; MIN_VISIBLE_SATS），
 * 因此用"可见卫星数"把两者区分开，避免在地库里误触发自愈。
 */
public final class HealPolicy {

    /** 系统 GPS 超过这么久没有新定位，才算停摆 */
    public static final long STALL_MS = 180_000L;
    /** 一次自愈最多等待引擎多久恢复 */
    public static final long HEAL_WAIT_MS = 150_000L;
    /** 两次自愈之间的冷却，避免反复折腾 */
    public static final long COOLDOWN_MS = 900_000L;
    /** 可见卫星少于这个数，视为地库 / 遮挡，不自愈 */
    public static final int MIN_VISIBLE_SATS = 4;

    public static final int MONITOR = 0;   // 继续观察
    public static final int TRIGGER = 1;   // 应当执行自愈
    public static final int WAIT = 2;      // 自愈进行中
    public static final int COOLDOWN = 3;  // 自愈冷却期内，或本次停摆已自愈过

    private HealPolicy() {}

    /**
     * @param now         当前时刻（elapsedRealtime 毫秒）
     * @param obsStartAt  开始观测的时刻
     * @param lastFixAt   最近一次系统 GPS 定位回调时刻，0 表示从未有过
     * @param lastSatAt   最近一次卫星状态回调时刻，0 表示从未有过
     * @param visible     当前可见卫星数
     * @param used        当前用于定位的卫星数
     * @param masterOn    系统主定位开关是否打开
     * @param vendorOn    原厂定位权限开关是否打开
     * @param healing     是否正在自愈
     * @param healStartAt 本次自愈的开始时刻
     * @param lastHealAt  上次自愈的开始时刻，0 表示从未自愈过
     * @param recoveryUsed 本次停摆是否已经自愈过（引擎恢复后由调用方清零）
     */
    public static int decide(long now, long obsStartAt, long lastFixAt, long lastSatAt,
                             int visible, int used,
                             boolean masterOn, boolean vendorOn,
                             boolean healing, long healStartAt, long lastHealAt,
                             boolean recoveryUsed) {
        // 用户自己关掉了定位：不要自作主张打开
        if (!masterOn || !vendorOn) return MONITOR;
        if (healing) return (now - healStartAt < HEAL_WAIT_MS) ? WAIT : MONITOR;
        if (lastHealAt != 0 && now - lastHealAt < COOLDOWN_MS) return COOLDOWN;
        // 本次停摆已经自愈过，等引擎自己恢复，不要反复折腾
        if (recoveryUsed) return COOLDOWN;
        // 还没有卫星状态流，无从判断
        if (lastSatAt == 0) return MONITOR;
        // 卫星状态流本身也停了：不是"引擎卡住"，而是整个 GNSS 没在跑
        if (now - lastSatAt > STALL_MS) return MONITOR;
        // 系统 GPS 还有新定位：一切正常
        if (lastFixAt != 0 && now - lastFixAt < STALL_MS) return MONITOR;
        // 观察时间不够，先让它自己想办法
        if (now - obsStartAt < STALL_MS) return MONITOR;
        // 地库 / 遮挡：可见卫星太少，引擎本来就定位不了
        if (visible < MIN_VISIBLE_SATS) return MONITOR;
        // 引擎还在用卫星，说明有解算在进行
        if (used > 0) return MONITOR;
        return TRIGGER;
    }
}
