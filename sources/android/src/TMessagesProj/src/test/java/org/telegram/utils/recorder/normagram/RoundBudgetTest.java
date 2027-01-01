package org.telegram.utils.recorder.normagram;

public final class RoundBudgetTest {
    public static void main(String[] args) {
        long bytes = 0;
        int limit = RoundBudget.DEFAULT_LIMIT;
        for (int ms = 0; ms < 60_000; ms += 500) {
            int rate = RoundBudget.target(2_500_000, 128_000, limit, bytes, ms, 60_000, false);
            if (ms < 10_000 && rate != 2_500_000) throw new AssertionError("Short clip lost peak");
            bytes += (rate + 128_000) / 16;
        }
        long total = bytes + RoundBudget.CONTAINER_RESERVE;
        if (total >= limit) throw new AssertionError("Exceeded size limit");
        long bytes60 = 0;
        for (int frame = 0; frame < 3600; frame += 30) {
            int rate = RoundBudget.target(2_500_000, 128_000, limit, bytes60, frame * 1000L / 60, 60_000, false);
            bytes60 += (long) Math.ceil((rate * 1.08 + 128_000) / 16);
        }
        bytes60 += RoundBudget.CONTAINER_RESERVE;
        if (bytes60 >= limit) throw new AssertionError("60 fps exceeded size limit");
        System.out.println("PASS simulated 3600 frames at 60 fps with 8% video overshoot: " + bytes60 + " < " + limit);
        int resumed = RoundBudget.target(2_500_000, 128_000, limit, 8_000_000, 30_000, 60_000, false);
        if (resumed >= 1_000_000 || resumed <= 900_000) throw new AssertionError("Resume ignored prefix");
        System.out.println("PASS 60s incl. reserve " + total + " < " + limit + " bytes; first 10s 2500000 bps; resume " + resumed + " bps");
    }
}
