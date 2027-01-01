package org.telegram.utils.recorder.normagram;

public class FramePairsTest {
    public static void main(String[] args) {
        long[] real = {0, 33_333_333, 66_666_667, 100_000_000, 133_333_333};
        long previous = -1;
        int count = 0;
        for (long current : real) {
            if (previous >= 0) {
                long middle = FramePairs.middle(previous, current);
                if (middle <= previous || middle >= current || Math.abs(2 * middle - current - previous) > 1) throw new AssertionError();
                count++;
            }
            previous = current;
            count++;
        }
        if (count != 9 || previous != 133_333_333 || !FramePairs.interpolate(33_333_333, 8, false)
                || FramePairs.interpolate(33_333_333, 8, true) || FramePairs.interpolate(68_000_000, 8, false)
                || FramePairs.interpolate(33_333_333, 60, false) || FramePairs.valid(10, 46, 49)
                || !FramePairs.valid(10, 6, 6)) throw new AssertionError();
        if (FramePairs.check(1, 1, 1) != FramePairs.Reason.STATIC
                || FramePairs.check(42, 22, 23) != FramePairs.Reason.SCENE
                || FramePairs.check(5, 71, 70) != FramePairs.Reason.ERROR
                || FramePairs.check(8, 4, 6) != FramePairs.Reason.NONE) throw new AssertionError();
        var budget = new FramePairs();
        for (int i = 1; i <= 30; i++) if (budget.overBudget(33_000_000) != (i == 30)) throw new AssertionError();
        System.out.println("PASS 5 originals, 4 midpoint timestamps, final frame, switch/gap/cut, error, GL budget");
    }
}
