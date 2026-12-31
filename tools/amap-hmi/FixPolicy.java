package com.cardesk.hmi;

/** Uses elapsed realtime for both GPS fixes and HMI samples. No wall clock comparisons. */
final class FixPolicy {
    static final float MIN_STEP = 0.35f;

    static boolean fresh(long now, long fixAt) {
        return fixAt > 0 && now >= fixAt && now - fixAt < 3000;
    }

    /**
     * Only a genuine system GPS fix counts as one. Our own OEM compensated points
     * carry the same provider name ("gps"), so they must be excluded explicitly:
     * if one were mistaken for a system fix the patch would think the GPS had
     * recovered and stop compensating, which freezes the map again.
     */
    static boolean systemFix(String provider, boolean mock, boolean compensated) {
        return "gps".equals(provider) && !mock && !compensated;
    }

    static boolean retry(long now, long lastTry, long lastFix, boolean resumed) {
        return now - lastFix >= 30000 && now - lastTry >= (resumed ? 30000 : 120000);
    }

    // The OEM service only supplies points. Use a short displacement vector, not a
    // mean of compass angles (359 and 1 degrees should average to north).
    private static final int WINDOW = 8;
    private final double[] east = new double[WINDOW], north = new double[WINDOW];
    private final long[] since = new long[WINDOW];
    private int count, next;
    private float bearing = Float.NaN;
    private float speed;
    private long lastMotionAt;
    private double reverseDistance;

    float bearing() { return bearing; }
    float speed() { return speed; }
    boolean readyToMove(int consecutiveSteps) {
        return consecutiveSteps >= 2 && Float.isFinite(bearing);
    }

    void reset() {
        count = next = 0;
        speed = 0;
        bearing = Float.NaN;
        lastMotionAt = 0;
        reverseDistance = 0;
    }

    void gps(float course, float metresPerSecond) {
        if (!Float.isFinite(course) || !(metresPerSecond >= 2.5f)) return;
        reset();
        bearing = normalize(course);
    }

    void step(long now, long dt, float metres, float degrees) {
        if (dt < 700 || dt > 2500 || !Float.isFinite(degrees) || !(metres >= 0 && metres <= 55 * dt / 1000f)) {
            reset();
            return;
        }
        if (metres < MIN_STEP) {
            speed = 0;
            if (now - lastMotionAt > 2000) count = 0;
            return;  // Stationary points give no new evidence of a turn.
        }
        lastMotionAt = now;
        double radians = Math.toRadians(degrees);
        east[next] = metres * Math.sin(radians);
        north[next] = metres * Math.cos(radians);
        since[next] = now - dt;
        next = (next + 1) % WINDOW;
        count = Math.min(WINDOW, count + 1);
        speed = metres * 1000f / dt;

        double x = 0, y = 0, path = 0;
        for (int i = 1; i <= count; i++) {
            int j = (next + WINDOW - i) % WINDOW;
            long span = now - since[j];
            if (span > 6500) break;
            x += east[j];
            y += north[j];
            path += Math.hypot(east[j], north[j]);
            double distance = Math.hypot(x, y);
            // At walking pace allow a shorter baseline only for sustained,
            // consistent travel. Back-and-forth jitter must not create a heading.
            if (distance < 3 && !(span >= 4000 && distance >= 1.5 && distance >= path * 0.9)) continue;
            float candidate = normalize((float) Math.toDegrees(Math.atan2(x, y)));
            speed = (float) (distance * 1000 / span);
            // Short backing manoeuvres and a single displaced point must not flip
            // the vehicle 180 degrees. Sustained movement can establish a new course.
            if (!Float.isNaN(bearing) && Math.abs(normalize(candidate - bearing + 180) - 180) > 135) {
                reverseDistance += metres;
                if (reverseDistance < 12 && speed < 4) return;
            }
            reverseDistance = 0;
            bearing = candidate;
            return;
        }
    }

    private static float normalize(float angle) {
        return (angle % 360 + 360) % 360;
    }
}
