package org.telegram.utils.recorder.normagram;

import static android.hardware.camera2.CameraMetadata.*;

final class RoundCameraPolicy {
    static final int DEFAULT = -1;
    static int fps(int setting) {
        return setting == 60 ? 60 : 30;
    }

    static boolean fourThree(int width, int height) {
        return 3 * Math.max(width, height) == 4 * Math.min(width, height);
    }

    record Capabilities(int level, boolean weak, boolean front, int sdk, int fps,
                        int[] noise, int[] edge, int[] tone, int[] aberration, int[] hotPixel,
                        int[] stabilization, int[] optical, int[] faces, int ae, int af, int awb,
                        boolean videoRecord, boolean boost) {}

    record Plan(boolean enhanced, int noise, int edge, int tone, int aberration, int hotPixel,
                int stabilization, int optical, int faces, boolean ae, boolean af, boolean awb,
                boolean videoRecord, boolean boost) {}

    static boolean fits(long durationNs, int fps) {
        // Some HALs report 16.67 ms rounded to the nearest 10 µs.
        return durationNs <= 1_000_000_000L / fps + 5_000;
    }

    static boolean supported(int level, boolean weak) {
        return !weak && (level == INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED
                || level == INFO_SUPPORTED_HARDWARE_LEVEL_FULL || level == INFO_SUPPORTED_HARDWARE_LEVEL_3);
    }

    private static int choose(int[] options, int... modes) {
        if (options != null) for (int mode : modes) for (int value : options) if (mode == value) return mode;
        return DEFAULT;
    }

    private static int quality(int[] modes, boolean high, int fast, int hq) {
        return high ? choose(modes, hq, fast) : choose(modes, fast);
    }

    static Plan plan(Capabilities c, boolean high, boolean stabilize) {
        if (!supported(c.level, c.weak)) return new Plan(false, DEFAULT, DEFAULT, DEFAULT, DEFAULT,
                DEFAULT, DEFAULT, DEFAULT, DEFAULT, false, false, false, false, false);
        boolean slow = c.fps <= 30;
        high &= slow;
        int eis = stabilize && slow && c.sdk >= 33
                ? choose(c.stabilization, CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION) : DEFAULT;
        if (stabilize && eis == DEFAULT) eis = choose(c.stabilization, CONTROL_VIDEO_STABILIZATION_MODE_ON);
        if (eis == DEFAULT) eis = choose(c.stabilization, CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        int ois = stabilize && eis <= 0 && !c.front ? choose(c.optical, LENS_OPTICAL_STABILIZATION_MODE_ON) : DEFAULT;
        if (ois == DEFAULT) ois = choose(c.optical, LENS_OPTICAL_STABILIZATION_MODE_OFF);
        int faces = c.ae + c.af + c.awb > 0 ? choose(c.faces, STATISTICS_FACE_DETECT_MODE_SIMPLE, STATISTICS_FACE_DETECT_MODE_FULL) : DEFAULT;
        boolean meter = faces != DEFAULT;
        return new Plan(true,
                quality(c.noise, high, NOISE_REDUCTION_MODE_FAST, NOISE_REDUCTION_MODE_HIGH_QUALITY),
                quality(c.edge, high, EDGE_MODE_FAST, EDGE_MODE_HIGH_QUALITY),
                quality(c.tone, high, TONEMAP_MODE_FAST, TONEMAP_MODE_HIGH_QUALITY),
                quality(c.aberration, high, COLOR_CORRECTION_ABERRATION_MODE_FAST, COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY),
                quality(c.hotPixel, high, HOT_PIXEL_MODE_FAST, HOT_PIXEL_MODE_HIGH_QUALITY),
                eis, ois, faces, meter && c.ae > 0, meter && c.af > 0, meter && c.awb > 0,
                c.sdk >= 33 && c.videoRecord, c.sdk >= 35 && slow && c.boost);
    }
}
