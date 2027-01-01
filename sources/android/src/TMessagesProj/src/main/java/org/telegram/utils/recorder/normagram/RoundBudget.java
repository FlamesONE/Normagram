package org.telegram.utils.recorder.normagram;

public final class RoundBudget {
    public static final int DEFAULT_LIMIT = 12 * 1024 * 1024;
    static final int CONTAINER_RESERVE = 256 * 1024;
    private static final int VBR_RESERVE = 256 * 1024;

    private RoundBudget() {}

    static int target(int peak, int audio, long limit, long written, long elapsedMs, long durationMs, boolean hot) {
        if (hot) peak = Math.min(peak, 950_000);
        long available = limit - written - CONTAINER_RESERVE - VBR_RESERVE;
        long remaining = Math.max(1, durationMs - elapsedMs);
        long burst = Math.max(0, Math.min(remaining, 10_000 - elapsedMs));
        long afterBurst = available * 8000 - burst * (peak + audio);
        if (burst > 0 && afterBurst >= (remaining - burst) * (650_000 + audio)) return peak;
        long sustainable = available * 8000 / remaining - audio;
        return (int) Math.max(96_000, Math.min(peak, sustainable));
    }
}
