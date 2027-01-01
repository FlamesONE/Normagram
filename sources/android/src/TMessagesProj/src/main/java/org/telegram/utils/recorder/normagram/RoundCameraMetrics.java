package org.telegram.utils.recorder.normagram;

import android.content.Context;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CaptureResult;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.os.PowerManager;
import android.util.Size;
import android.util.SizeF;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

final class RoundCameraMetrics {
    final JSONObject data = new JSONObject();
    private final PowerManager power;
    private final float lux = RoundLight.lux();
    private volatile float[] transform;
    private int dataSpace;
    private int[] modes;
    private boolean checkedModes;

    private void readModes(CameraCharacteristics camera) throws JSONException {
        if (checkedModes) return;
        checkedModes = true;
        data.put("actual_square_fov_deg", JSONObject.NULL).put("sensor_mode_fov_deg", JSONObject.NULL);
        for (var key : camera.getKeys()) {
            if (SensorModes.TABLE.equals(key.getName()) && camera.get(key) instanceof int[] table) {
                modes = table;
                data.put("sensor_mode_table", new org.json.JSONArray(table));
                break;
            }
        }
    }

    void texture(android.graphics.SurfaceTexture texture, float[] matrix) {
        if (transform != null) return;
        if (Build.VERSION.SDK_INT >= 33) dataSpace = texture.getDataSpace();
        transform = matrix.clone();
    }
    int accumulated,filtered;
    private int boosted;
    private double latency;
    void boosted(long delayNs) {boosted++;latency+=delayNs/1e6;}
    int generated, repeated;
    boolean motion;
    private final int[] replacements = new int[FramePairs.Reason.values().length];

    void recordPair(FramePairs.Reason reason) {
        if (reason == FramePairs.Reason.NONE) generated++;
        else {
            repeated++;
            replacements[reason.ordinal()]++;
        }
    }
    String fallback, glVersion;
    private final java.util.ArrayList<Long> gl = new java.util.ArrayList<>();
    private final java.nio.ByteBuffer patch = java.nio.ByteBuffer.allocateDirect(48 * 48 * 4);
    private double brightness, noise, boost;
    private int samples, boosts;

    void rendered(long start, int width, int height) {
        android.opengl.GLES20.glFinish();
        gl.add(System.nanoTime() - start);
        if (gl.size() % 6 != 1 || width < 48 || height < 48) return;
        patch.clear();
        android.opengl.GLES20.glReadPixels((width - 48) / 2, (height - 48) / 2, 48, 48,
                android.opengl.GLES20.GL_RGBA, android.opengl.GLES20.GL_UNSIGNED_BYTE, patch);
        for (int y = 1; y < 47; y++) for (int x = 1; x < 47; x++) {
            int i = y * 48 + x;
            double v = luma(i);
            brightness += v;
            noise += Math.abs(v - (luma(i - 1) + luma(i + 1) + luma(i - 48) + luma(i + 48)) * .25);
            samples++;
        }
    }

    private double luma(int i) {
        int offset = 4 * i;
        return .2126 * (patch.get(offset) & 255) + .7152 * (patch.get(offset + 1) & 255) + .0722 * (patch.get(offset + 2) & 255);
    }

    private long first, last, dropped, frames, maxGap, gapStart;
    private final org.json.JSONArray changes = new org.json.JSONArray();
    private JSONObject controls = new JSONObject();

    void request(android.hardware.camera2.CaptureRequest.Builder builder) {
        try {
            JSONObject current = RoundCameraReport.template(builder);
            JSONObject diff = new JSONObject();
            for (var it = current.keys(); it.hasNext();) {
                String key = it.next();
                if (!current.optString(key).equals(controls.optString(key))) diff.put(key, current.get(key));
            }
            changes.put(new JSONObject().put("at_ms", (last - first) / 1e6).put("controls", diff));
            controls = current;
            data.put("request_changes", changes);
        } catch (JSONException | RuntimeException ignored) {}
    }
    private int thermalMax = -1;
    private long nextSample;
    private double exposureSum, isoSum;
    private int exposureCount, isoCount;

    RoundCameraMetrics(Context context) {
        power = context.getSystemService(PowerManager.class);
        sampleTemperature("thermal_start");
    }

    private void sampleTemperature(String key) {
        if (Build.VERSION.SDK_INT < 29 || power == null) return;
        try {
            int status = power.getCurrentThermalStatus();
            thermalMax = Math.max(thermalMax, status);
            data.put(key, status).put("thermal_peak", thermalMax);
        } catch (RuntimeException | JSONException ignored) {}
    }

    void frame(CaptureResult result, CameraCharacteristics camera, Size input, int crop, int fps) {
        try {
            Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
            if (timestamp == null || timestamp <= last) return;
            Long duration = result.get(CaptureResult.SENSOR_FRAME_DURATION);
            if (first == 0) first = timestamp;
            if (last != 0) {
                long gap = timestamp - last;
                long period = Math.max(1_000_000_000L / fps, duration == null ? 0 : duration);
                dropped += Math.max(0L, Math.round((double) gap / period) - 1);
                if (gap > maxGap) {
                    maxGap = gap;
                    gapStart = last - first;
                }
            }
            last = timestamp;
            frames++;
            Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
            Long exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            if (Build.VERSION.SDK_INT >= 24) {
                Integer raw = result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST);
                if (raw != null) { boost += raw; boosts++; }
            }
            if (iso != null) { isoSum += iso; isoCount++; }
            if (exposure != null) { exposureSum += exposure; exposureCount++; }
            if (timestamp < nextSample) return;
            nextSample = timestamp + 500_000_000L;
            sampleTemperature("thermal_last");
            readModes(camera);
            SizeF mm = camera.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            Rect sensor = camera.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            Rect region = result.get(CaptureResult.SCALER_CROP_REGION);
            Float focal = result.get(CaptureResult.LENS_FOCAL_LENGTH);
            data.put("source_crop_px", crop).put("active_array", sensor == null ? JSONObject.NULL : sensor.flattenToString());
            if (mm != null && sensor != null && region != null && focal != null && focal > 0 && !sensor.isEmpty()) {
                double scale = Math.min(mm.getWidth() * region.width() / sensor.width() / input.getWidth(),
                        mm.getHeight() * region.height() / sensor.height() / input.getHeight());
                double fraction = SensorModes.visibleHeight(modes, input.getWidth(), input.getHeight(), fps);
                data.put("crop_region_square_fov_deg", SensorModes.squareAngle(crop * scale, focal, 1));
                if (!Double.isNaN(fraction)) {
                    double height = Math.min(mm.getHeight() * fraction / input.getHeight(), mm.getWidth() / input.getWidth());
                    double angle = SensorModes.squareAngle(crop * height, focal, 1);
                    boolean unique = SensorModes.uniqueCoverage(modes, input.getWidth(), input.getHeight(), fps, fraction);
                    data.put("sensor_mode_fov_deg", angle).put("sensor_mode_ambiguous", !unique);
                    if (unique) data.put("actual_square_fov_deg", angle).put("fov_source", "sensor_mode_table");
                    data.put("sensor_height_fraction", fraction);
                }
            } else data.put("crop_region_square_fov_deg", JSONObject.NULL);
        } catch (RuntimeException | JSONException ignored) {}
    }

    void finish(File file, long durationMs) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            sampleTemperature("thermal_end");
            java.util.Collections.sort(gl);
            long total = 0;
            for (long n : gl) total += n;
            data.put("gl_version", glVersion).put("qcom_motion_estimation", motion)
                    .put("gl_fallback", fallback == null ? JSONObject.NULL : fallback)
                    .put("real_frames", gl.size()).put("generated_frames", generated).put("repeated_frames", repeated)
                    .put("repeat_static", replacements[FramePairs.Reason.STATIC.ordinal()])
                    .put("repeat_gap", replacements[FramePairs.Reason.GAP.ordinal()])
                    .put("repeat_scene", replacements[FramePairs.Reason.SCENE.ordinal()])
                    .put("repeat_error", replacements[FramePairs.Reason.ERROR.ordinal()])
                    .put("repeat_budget", replacements[FramePairs.Reason.BUDGET.ordinal()])
                    .put("gl_mean_ms", gl.isEmpty() ? JSONObject.NULL : total / 1e6 / gl.size())
                    .put("gl_p95_ms", gl.isEmpty() ? JSONObject.NULL : gl.get((int) Math.ceil(gl.size() * .95) - 1) / 1e6)
                    .put("mean_post_raw_sensitivity_boost", boosts == 0 ? JSONObject.NULL : boost / boosts)
                    .put("mean_center_luma", samples == 0 ? JSONObject.NULL : brightness / samples)
                    .put("center_noise_estimate", samples == 0 ? JSONObject.NULL : noise / samples);
            data.put("lux", lux >= 0 ? lux : JSONObject.NULL);
            data.put("sensor_mode_is_estimate", true);
            float[] matrix = transform;
            if (matrix != null) {
                data.put("surface_transform", new org.json.JSONArray(matrix));
                if (Build.VERSION.SDK_INT >= 33) {
                    data.put("surface_dataspace", dataSpace)
                            .put("surface_standard", android.hardware.DataSpace.getStandard(dataSpace))
                            .put("surface_transfer", android.hardware.DataSpace.getTransfer(dataSpace))
                            .put("surface_range", android.hardware.DataSpace.getRange(dataSpace));
                }
            }
            data.put("local_light_active",filtered>0).put("frames_filtered",filtered)
                    .put("frames_accumulated",accumulated).put("history_limit",4);
            data.put("boosted_frames",boosted).put("boost_frame_delay_ms",boosted==0?JSONObject.NULL:latency/boosted);
            data.put("bytes", file.length()).put("duration_ms", durationMs).put("camera_frames", frames)
                    .put("estimated_camera_drops", dropped).put("max_gap_ms", maxGap / 1e6)
                    .put("max_gap_at_ms", gapStart / 1e6)
                    .put("camera_fps", last > first ? (frames - 1) * 1e9 / (last - first) : JSONObject.NULL)
                    .put("mean_iso", isoCount > 0 ? isoSum / isoCount : JSONObject.NULL)
                    .put("mean_exposure_ns", exposureCount > 0 ? exposureSum / exposureCount : JSONObject.NULL);
            extractor.setDataSource(file.getPath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                if (!MediaFormat.MIMETYPE_VIDEO_AVC.equals(extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME))) continue;
                MediaFormat format = extractor.getTrackFormat(i);
                for (String key : new String[]{MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.KEY_COLOR_RANGE}) {
                    if (format.containsKey(key)) data.put("mp4_" + key, format.getInteger(key));
                }
                extractor.selectTrack(i);
                int count = 0;
                long start = extractor.getSampleTime(), previous = start, longest = 0, at = 0;
                while (extractor.getSampleTime() >= 0) {
                    long time = extractor.getSampleTime();
                    if (time - previous > longest) {
                        longest = time - previous;
                        at = previous - start;
                    }
                    previous = time;
                    count++;
                    if (!extractor.advance()) break;
                }
                data.put("mp4_max_gap_ms", longest / 1000.0).put("mp4_max_gap_at_ms", at / 1000.0);
                data.put("mp4_frames", count).put("mp4_fps", count * 1000.0 / Math.max(1, durationMs));
                break;
            }
        } catch (Exception ignored) {
        } finally {
            extractor.release();
        }
    }
}
