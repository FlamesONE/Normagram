package org.telegram.utils.recorder.normagram;

import static android.hardware.camera2.CameraMetadata.*;
import static org.telegram.utils.recorder.normagram.RoundCameraPolicy.*;

public class RoundCameraPolicyTest {
    private static Capabilities camera(int level, boolean front, int regions, int fps) {
        int[] modes = {0, 1, 2};
        return new Capabilities(level, false, front, 35, fps, modes, modes, modes, modes, modes,
                modes, new int[]{0,1}, modes, regions, regions, regions, true, true);
    }
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) {
        check(fps(0) == 30 && fps(30) == 30 && fps(60) == 60);
        int[] table = {3,3,3280,2464,30,3280,1856,60,1632,1224,30};
        check(SensorModes.visibleHeight(table, 1920, 1440, 30) == 1);
        double height = SensorModes.visibleHeight(table, 1920, 1440, 60);
        check(SensorModes.uniqueCoverage(table, 1920, 1440, 60, height));
        check(!SensorModes.uniqueCoverage(table, 1920, 1440, 30, 1));
        check(height > .75 && height < .76);
        check(Math.abs(SensorModes.squareAngle(4.88, 4, height) - 49.4) < .3);
        check(SensorModes.visibleHeight(new int[]{1,3,4096,3072,60}, 1920,1440,60) == 1);
        check(Double.isNaN(SensorModes.visibleHeight(null, 1920, 1440, 60)));
        check(Double.isNaN(SensorModes.visibleHeight(new int[]{2,3,1,1,1}, 1, 1, 30)));
        check(fourThree(1440, 1080) && fourThree(1600, 1200) && fourThree(1920, 1440) && !fourThree(1200, 1200));
        var legacy = plan(camera(INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY, false, 1, 30), true, false);
        check(!legacy.enhanced() && legacy.edge() == DEFAULT && !legacy.ae() && !legacy.videoRecord());
        check(!supported(INFO_SUPPORTED_HARDWARE_LEVEL_FULL, true));
        var limited = plan(camera(INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED, false, 1, 30), false, true);
        check(limited.noise() == NOISE_REDUCTION_MODE_FAST && limited.edge() == EDGE_MODE_FAST && limited.boost());
        check(limited.stabilization() == CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION && limited.optical() == LENS_OPTICAL_STABILIZATION_MODE_OFF);
        var level3 = plan(camera(INFO_SUPPORTED_HARDWARE_LEVEL_3, false, 1, 30), true, false);
        check(level3.noise() == NOISE_REDUCTION_MODE_HIGH_QUALITY && level3.af() && level3.ae() && level3.awb());
        check(level3.edge() == EDGE_MODE_HIGH_QUALITY && level3.tone() == TONEMAP_MODE_HIGH_QUALITY
                && level3.aberration() == COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY && level3.hotPixel() == HOT_PIXEL_MODE_HIGH_QUALITY);
        check(fits(16_666_667L, 60) && fits(16_670_000L, 60) && !fits(33_333_333L, 60));
        var front = plan(camera(INFO_SUPPORTED_HARDWARE_LEVEL_FULL, true, 0, 60), true, false);
        check(front.faces() == DEFAULT && !front.af() && !front.ae() && !front.awb() && !front.boost());
        check(front.edge() == EDGE_MODE_FAST && front.optical() == LENS_OPTICAL_STABILIZATION_MODE_OFF);
        check(front.stabilization() == CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        check(level3.stabilization() == CONTROL_VIDEO_STABILIZATION_MODE_OFF && level3.optical() == LENS_OPTICAL_STABILIZATION_MODE_OFF);
        var sparse = plan(new Capabilities(0, false, true, 29, 30, null, new int[]{0}, null, null, null,
                null, null, null, 0, 0, 0, false, false), true, false);
        check(sparse.noise() == DEFAULT && sparse.edge() == DEFAULT && sparse.stabilization() == DEFAULT);
        System.out.println("PASS LEGACY, LIMITED, LEVEL_3, front/no regions, missing modes, HQ30, FAST60, Auto 30, stabilization OFF, sensor mode angles");
    }
}
