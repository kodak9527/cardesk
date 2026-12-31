package com.cardesk.navcheck;

/** HealPolicy 的单元测试。可直接 java -cp ... com.cardesk.navcheck.HealPolicyTest 运行。 */
public class HealPolicyTest {

    static final long NOW = 1_000_000_000L;
    static int checks = 0;

    static void eq(String what, int expected, int actual) {
        checks++;
        if (expected != actual) {
            throw new AssertionError(what + ": expected " + expected + " but was " + actual);
        }
    }

    /** 正常情况：刚有定位。 */
    static void healthy() {
        eq("healthy", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 2_000, NOW - 1_000, 18, 9, true, true, false, 0, 0));
    }

    /** 地库：引擎看不到卫星，本来就定位不了，不能自愈。 */
    static void underground() {
        eq("underground-0sat", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 0, 0, true, true, false, 0, 0));
        eq("underground-3sat", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 3, 0, true, true, false, 0, 0));
    }

    /** 停摆：看得到很多卫星却一颗都用不上，且系统 GPS 很久没定位。 */
    static void stalled() {
        eq("stalled", HealPolicy.TRIGGER, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 0, true, true, false, 0, 0));
    }

    /** 用户自己关了定位：不要插手。 */
    static void userTurnedOff() {
        eq("master-off", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 0, false, true, false, 0, 0));
        eq("vendor-off", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 0, true, false, false, 0, 0));
    }

    /** 引擎还在用卫星：不是卡住。 */
    static void engineWorking() {
        eq("engine-used", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 8, true, true, false, 0, 0));
    }

    /** 卫星状态流本身停了：不是"引擎卡住"，无从判断。 */
    static void gnssDead() {
        eq("gnss-dead", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 600_000, 22, 0, true, true, false, 0, 0));
        eq("gnss-never", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, 0, 0, 22, 0, true, true, false, 0, 0));
    }

    /** 观察时间不够，先别动。 */
    static void observingTooLong() {
        eq("too-early", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 60_000, NOW - 600_000, NOW - 1_000, 22, 0, true, true, false, 0, 0));
    }

    /** 自愈进行中 -> 等待；超过窗口 -> 回到观察。 */
    static void healingInProgress() {
        eq("healing-wait", HealPolicy.WAIT, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 0, true, true, true, NOW - 30_000, 0));
        eq("healing-timeout", HealPolicy.MONITOR, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 0, true, true, true,
                NOW - HealPolicy.HEAL_WAIT_MS - 1_000, 0));
    }

    /** 冷却期内不重复折腾。 */
    static void cooldown() {
        eq("cooldown", HealPolicy.COOLDOWN, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 0, true, true, false, 0,
                NOW - 60_000));
        eq("cooldown-expired", HealPolicy.TRIGGER, HealPolicy.decide(
                NOW, NOW - 600_000, NOW - 600_000, NOW - 1_000, 22, 0, true, true, false, 0,
                NOW - HealPolicy.COOLDOWN_MS - 1_000));
    }

    public static void main(String[] args) {
        healthy();
        underground();
        stalled();
        userTurnedOff();
        engineWorking();
        gnssDead();
        observingTooLong();
        healingInProgress();
        cooldown();
        System.out.println("HealPolicyTest: " + checks + " checks passed");
    }
}
