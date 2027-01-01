package org.telegram.memo;

import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.test.AndroidTestCase;
import org.telegram.utils.recorder.normagram.RoundLight;

public final class RoundLightTest extends AndroidTestCase {
    public void testReleaseAndRestart() throws Exception {
        var sensors = getContext().getSystemService(SensorManager.class);
        if (sensors.getDefaultSensor(Sensor.TYPE_LIGHT) == null) return;
        var manager = RoundLight.class.getDeclaredField("manager");
        manager.setAccessible(true);
        RoundLight light = new RoundLight();
        try {
            light.start(getContext());
            assertNotNull(manager.get(light));
            light.stop();
            light.stop();
            assertNull(manager.get(light));
            light.start(getContext());
            assertNotNull(manager.get(light));
        } finally {
            light.stop();
        }
    }
}
