package org.telegram.utils.recorder.normagram;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;

import org.telegram.utils.settings.SharedSettings;

public final class RoundLight implements SensorEventListener {
    private static final long MAX_AGE_NS = 15_000_000_000L;
    private static volatile Sample last;
    private static final LightGate gate=new LightGate();
    static boolean dark() {return gate.dark(SystemClock.elapsedRealtimeNanos());}
    private SensorManager manager;

    private record Sample(float lux, long timestamp) {}

    public void start(Context context) {
        if (manager != null || context == null) return;
        if (org.telegram.memo.MemoPrefs.lowLight()) RoundBoost.check(context,true,available->{});
        SensorManager sensors = context.getApplicationContext().getSystemService(SensorManager.class);
        Sensor light = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (light != null && sensors.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL)) manager = sensors;
    }

    public void stop() {
        if (manager == null) return;
        manager.unregisterListener(this);
        manager = null;
        gate.reset();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (manager != null && event.values.length > 0) {
            last = new Sample(event.values[0], event.timestamp);
            gate.sample(last.lux,last.timestamp);
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    public static float lux() {
        Sample sample = last;
        if (sample == null || SystemClock.elapsedRealtimeNanos() - sample.timestamp > MAX_AGE_NS) return -1;
        return sample.lux;
    }

    public static RoundVideoSession.FrameRate rate(RoundVideoSession.CameraFacing facing) {
        if (SharedSettings.wide() && (facing==RoundVideoSession.CameraFacing.FRONT || RoundCameraProfile.defaultWide())) return RoundVideoSession.FrameRate.FPS_30;
        int fps = RoundCameraPolicy.fps(SharedSettings.roundVideoFps.get());
        return fps == 60 ? RoundVideoSession.FrameRate.FPS_60 : RoundVideoSession.FrameRate.FPS_30;
    }
}
