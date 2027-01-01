package org.telegram.utils.recorder.normagram;

final class FramePairs {
    static native boolean estimate(int previous, int current, int forward, int reverse);

    enum Reason { NONE, STATIC, GAP, SCENE, ERROR, BUDGET }

    static Reason check(double delta, double before, double after) {
        if (delta < 1.6) return Reason.STATIC;
        if (delta >= 36 && Math.min(before, after) > delta * .42) return Reason.SCENE;
        return valid(delta, before, after) ? Reason.NONE : Reason.ERROR;
    }

    static long middle(long older, long newer) {
        return older + (newer - older) / 2;
    }

    static boolean interpolate(long deltaNs, double difference, boolean switched) {
        return !switched && deltaNs >= 22_000_000 && deltaNs <= 47_000_000 && difference < 36;
    }

    static boolean valid(double difference, double before, double after) {
        return Math.max(before, after) <= 6 + difference * 1.2 && before + after <= 9 + difference * 1.8;
    }

    private final long[] durations = new long[30];
    private int count;
    private long sum;

    boolean overBudget(long elapsed) {
        int i = count++ % durations.length;
        sum += elapsed - durations[i];
        durations[i] = elapsed;
        return count >= durations.length && sum > durations.length * 30_000_000L;
    }
}
