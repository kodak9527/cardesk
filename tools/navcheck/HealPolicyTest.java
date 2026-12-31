package com.cardesk.navcheck;

/** 判定逻辑的单元测试。纯 JVM 运行，不依赖 Android。 */
public class HealPolicyTest {

    static final long NOW = 1_000_000L;
    static int checks = 0;

    public static void main(String[] args) {
        userTurnedOff();
        healing();
        cooldown();
        grace();
        listenerNotUp();
        sessionDead();
        anomaly();
        normal();
        sleepGap();
        System.out.println("HealPolicyTest: " + checks + " checks passed");
    }

    static void eq(String name, int expected, int actual) {
        checks++;
        if (expected != actual) {
            throw new AssertionError(name + ": expected " + expected + " got " + actual);
        }
    }

    /** 快照构造器，默认是一切正常的场景。 */
    static class Snap {
        long now = NOW, obsStartAt = NOW - 600_000L;
        long lastFixAt = NOW - 600_000L, lastSatAt = NOW - 600_000L;
        long anomalySince = NOW - 600_000L, lastHealAt = 0, healStartAt = 0;
        int visible = 22, used = 20;
        boolean masterOn = true, vendorOn = true, healing = false, recoveryUsed = false;
        boolean watching = true, satFlowed = true, satStopped = false;

        HealPolicy.Snapshot build() {
            return new HealPolicy.Snapshot(now, obsStartAt, lastFixAt, lastSatAt, anomalySince,
                    lastHealAt, healStartAt, visible, used, masterOn, vendorOn, healing,
                    recoveryUsed, watching, satFlowed, satStopped);
        }
    }

    /** 用户自己关了定位或原厂授权：不许自作主张打开。 */
    static void userTurnedOff() {
        Snap s = new Snap();
        s.masterOn = false;
        eq("master-off", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
        s = new Snap();
        s.vendorOn = false;
        eq("vendor-off", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
    }

    /** 正在自愈时不再重复触发；超过时限回到观察。 */
    static void healing() {
        Snap s = new Snap();
        s.healing = true;
        s.healStartAt = NOW - 10_000L;
        eq("healing", HealPolicy.WAIT, HealPolicy.decide(s.build()));
        s = new Snap();
        s.healing = true;
        s.healStartAt = NOW - HealPolicy.HEAL_WAIT_MS - 1;
        eq("healing-timeout", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
    }

    /** 冷却期内以及本次停摆已消耗过机会，都不再触发。 */
    static void cooldown() {
        Snap s = new Snap();
        s.lastHealAt = NOW - 1_000L;
        eq("cooldown", HealPolicy.COOLDOWN, HealPolicy.decide(s.build()));
        s = new Snap();
        s.recoveryUsed = true;
        eq("recovery-used", HealPolicy.COOLDOWN, HealPolicy.decide(s.build()));
    }

    /** 刚启动或刚唤醒的宽限期内不自愈。 */
    static void grace() {
        Snap s = new Snap();
        s.obsStartAt = NOW - 1_000L;
        eq("grace", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
        s = new Snap();
        s.obsStartAt = NOW - HealPolicy.OBSERVE_GRACE_MS - 1;
        eq("grace-over", HealPolicy.TRIGGER, HealPolicy.decide(s.build()));
    }

    /** 监听没起来或引擎主动停了回调：无从判断，不自愈。 */
    static void listenerNotUp() {
        Snap s = new Snap();
        s.watching = false;
        eq("watching-false", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
        s = new Snap();
        s.satStopped = true;
        eq("sat-stopped", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
    }

    /** 指纹 B：曾经有回调，现在状态流静默且定位也不出。 */
    static void sessionDead() {
        Snap s = new Snap();
        s.lastSatAt = NOW - HealPolicy.SAT_DEAD_MS - 1;
        s.lastFixAt = NOW - HealPolicy.FIX_DEAD_MS - 1;
        s.used = 0;
        eq("session-dead", HealPolicy.TRIGGER, HealPolicy.decide(s.build()));
        // 状态流静默但定位还在出：不算会话死
        s = new Snap();
        s.lastSatAt = NOW - HealPolicy.SAT_DEAD_MS - 1;
        s.lastFixAt = NOW - 1_000L;
        eq("session-dead-fresh-fix", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
        // 从未收到过状态流：没有基准，不判
        s = new Snap();
        s.satFlowed = false;
        s.lastSatAt = 0;
        eq("never-flowed", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
    }

    /**
     * 指纹 A：可见卫星够多但 used=0，且异常持续足够久。
     * 前提是卫星状态流还在动（lastSatAt 是新的），否则会走指纹 B 的分支。
     */
    static void anomaly() {
        Snap s = new Snap();
        s.lastSatAt = NOW - 1_000L;
        s.visible = 8;
        s.used = 0;
        eq("anomaly", HealPolicy.TRIGGER, HealPolicy.decide(s.build()));
        // 异常刚刚出现：不触发
        s = new Snap();
        s.lastSatAt = NOW - 1_000L;
        s.visible = 8;
        s.used = 0;
        s.anomalySince = NOW - 1_000L;
        eq("anomaly-fresh", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
        // 异常状态消失了：anomalySince 清零
        s = new Snap();
        s.lastSatAt = NOW - 1_000L;
        s.visible = 8;
        s.used = 0;
        s.anomalySince = 0;
        eq("anomaly-cleared", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
        // 可见卫星太少：地库，不触发
        s = new Snap();
        s.lastSatAt = NOW - 1_000L;
        s.visible = 2;
        s.used = 0;
        eq("anomaly-garage", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
        // 引擎还在解算：不触发
        s = new Snap();
        s.lastSatAt = NOW - 1_000L;
        s.visible = 8;
        s.used = 3;
        eq("anomaly-solving", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
    }

    /** 一切正常：状态流在动、定位在出。 */
    static void normal() {
        Snap s = new Snap();
        s.lastSatAt = NOW - 1_000L;
        s.lastFixAt = NOW - 1_000L;
        eq("normal", HealPolicy.MONITOR, HealPolicy.decide(s.build()));
    }

    /** 休眠时长 = elapsedRealtime - uptimeMillis。 */
    static void sleepGap() {
        checks++;
        if (HealPolicy.sleepGap(100_000L, 40_000L) != 60_000L) {
            throw new AssertionError("sleep-gap");
        }
    }
}
