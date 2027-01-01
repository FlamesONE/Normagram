package org.telegram.utils.recorder.normagram;

final class SensorModes {
    static final String TABLE = "org.quic.camera2.sensormode.info.SensorModeTable";

    // The table lists supported modes, not the one the HAL actually selected.
    static double visibleHeight(int[] table, int width, int height, int fps) {
        if (table == null || table.length < 5 || table[1] != 3 || table[0] <= 0
                || (long) table[0] * 3 + 2 != table.length) return Double.NaN;
        double best = Double.NaN;
        for (int i = 2; i < table.length; i += 3) {
            int w = table[i], h = table[i + 1];
            if (w < width || h < height || table[i + 2] < fps || w <= 0 || h <= 0) continue;
            double fraction = Math.min(1, h * 4.0 / (3 * w));
            if (Double.isNaN(best) || fraction > best) best = fraction;
        }
        return best;
    }

    static boolean uniqueCoverage(int[] table, int width, int height, int fps, double best) {
        if (Double.isNaN(best)) return false;
        for (int i = 2; i < table.length; i += 3) {
            int w = table[i], h = table[i + 1];
            if (w < width || h < height || table[i + 2] < fps) continue;
            if (Math.abs(Math.min(1, h * 4.0 / (3 * w)) - best) > .01) return false;
        }
        return true;
    }

    static double squareAngle(double sensorHeight, double focal, double fraction) {
        return Math.toDegrees(2 * Math.atan(sensorHeight * fraction / (2 * focal)));
    }
}
