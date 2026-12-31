package com.cardesk.hmi;

public final class FixPolicyTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void expect(FixPolicy p, float degrees) {
        float error = Math.abs(p.bearing() - degrees);
        check(Math.min(error, 360 - error) < 0.1f, p.bearing() + " expected " + degrees);
    }

    public static void main(String[] args) {
        long now = 40000000;
        check(!FixPolicy.fresh(now, 0) && !FixPolicy.fresh(now, 565000), "overnight cache");
        check(!FixPolicy.fresh(now, now + 1) && !FixPolicy.fresh(now, now - 3000), "invalid or stale");
        check(FixPolicy.fresh(now, now) && FixPolicy.fresh(now, now - 2999), "GPS recovery");
        check(!FixPolicy.retry(now, now - 10000, 0, true), "resume backoff");
        check(FixPolicy.retry(now, now - 30000, 0, true), "resume retry");
        check(!FixPolicy.retry(now, now - 119999, 0, false), "retry backoff");
        check(FixPolicy.retry(now, now - 120000, 0, false), "silent monitor");
        check(!FixPolicy.retry(now, 0, now - 500, false), "live monitor");

        // A compensated OEM point carries the same provider name as a system fix.
        // Treating it as one would make the patch believe the GPS had recovered and
        // stop compensating, which freezes the map again.
        check(FixPolicy.systemFix("gps", false, false), "genuine system fix");
        check(!FixPolicy.systemFix("gps", false, true), "compensated point is not a system fix");
        check(!FixPolicy.systemFix("gps", true, false), "mock provider is not a system fix");
        check(!FixPolicy.systemFix("passive", false, false), "other provider is not a system fix");
        check(!FixPolicy.systemFix(null, false, false), "missing provider is not a system fix");
        check(!FixPolicy.systemFix("gps", true, true), "mock and compensated");

        FixPolicy p = new FixPolicy();
        p.step(1000, 1000, 0, 0);
        check(Float.isNaN(p.bearing()), "no heading at cold start");
        for (int i = 1; i <= 2; i++) p.step(i * 1000, 1000, 1.1f, 90);
        check(!p.readyToMove(2), "do not send an unknown heading as north");
        p.step(3000, 1000, 1.1f, 90);
        check(p.readyToMove(3), "first reliable heading");
        expect(p, 90);
        p.reset();
        for (int i = 1; i <= 6; i++) p.step(i * 1000, 1000, 0.4f, i % 2 == 0 ? 30 : 210);
        check(!p.readyToMove(6), "alternating drift");
        p.reset();
        for (int i = 1; i <= 5; i++) p.step(i * 1000, 1000, 0.4f, 30);
        expect(p, 30);
        p.reset();
        for (int i = 2; i <= 7; i++) p.step(i * 1000, 1000, 0.55f, -90);
        expect(p, 270);
        check(Math.abs(p.speed() - 0.55f) < 0.01f, "crawl speed");
        for (int i = 8; i <= 40; i++) p.step(i * 1000, 1000, 0.1f, 30);
        expect(p, 270);
        check(p.speed() == 0, "parked jitter");
        for (int i = 41; i <= 44; i++) p.step(i * 1000, 1000, 1.5f, 90);
        expect(p, 270);
        p.step(45000, 1000, 8, 180);
        expect(p, 180);
        p.step(46000, 1000, 10, 90);
        expect(p, 90);
        p.step(47000, 1000, 100, 0);
        check(Float.isNaN(p.bearing()), "jump");
        p.step(48000, 1000, 2, 359);
        p.step(49000, 1000, 2, 1);
        expect(p, 0);
        p.gps(242, 10);
        p.gps(0, 0);
        p.step(50000, 1000, 0, 0);
        expect(p, 242);
        p.step(90000, 40000, 6, 45);
        check(Float.isNaN(p.bearing()), "sleep gap");
        for (int angle = -180; angle < 180; angle++) {
            p.reset();
            for (int i = 1; i <= 4; i++) p.step(i * 1000, 1000, 1.1f, angle);
            expect(p, (angle + 360) % 360);
        }
        System.out.println("GPS age, retry, course, turns, parking, reverse and 360 headings passed");
    }
}
