package org.telegram.utils.recorder.normagram;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.params.MeteringRectangle;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.util.Range;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.TreeSet;

import static android.hardware.camera2.CameraCharacteristics.*;

final class RoundCameraReport {
    private static final CaptureRequest.Key<?>[] CONTROLS = {
            CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.EDGE_MODE, CaptureRequest.TONEMAP_MODE,
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.HOT_PIXEL_MODE,
            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
            CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AWB_MODE,
            CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, CaptureRequest.STATISTICS_FACE_DETECT_MODE,
            CaptureRequest.CONTROL_AE_REGIONS, CaptureRequest.CONTROL_AF_REGIONS, CaptureRequest.CONTROL_AWB_REGIONS
    };

    private static Object value(Object item) throws JSONException {
        if (item == null) return JSONObject.NULL;
        if (item instanceof android.graphics.Rect rect) return new JSONArray().put(rect.left).put(rect.top).put(rect.right).put(rect.bottom);
        if (item instanceof Range<?> range) return new JSONArray().put(range.getLower()).put(range.getUpper());
        // Face coordinates and sensor timestamps have no place in the exported report.
        if (item instanceof MeteringRectangle[] regions) {
            int active = 0;
            for (var region : regions) if (region.getMeteringWeight() > 0) active++;
            return active;
        }
        return item.getClass().isArray() ? new JSONArray(item) : item;
    }

    static JSONObject template(CaptureRequest.Builder builder) {
        JSONObject json = new JSONObject();
        for (var key : CONTROLS) {
            try { json.put(key.getName(), value(builder.get(key))); }
            catch (RuntimeException | JSONException ignored) {}
        }
        return json;
    }

    static void capture(CaptureResult result, JSONObject asked, JSONObject applied) throws JSONException {
        for (var key : CONTROLS) {
            String name = key.getName();
            asked.put(name, value(result.getRequest().get(key)));
            applied.put(name, JSONObject.NULL);
        }
        for (var key : result.getKeys()) {
            String name = key.getName();
            if (asked.has(name) || name.equals("android.control.zoomRatio") || name.equals("android.scaler.cropRegion")
                    || name.equals("android.logicalMultiCamera.activePhysicalSensorCropRegion")
                    || name.equals("android.lens.intrinsicCalibration") || name.equals("android.logicalMultiCamera.activePhysicalId"))
                applied.put(name, value(result.get(key)));
        }
        applied.put("iso", value(result.get(CaptureResult.SENSOR_SENSITIVITY)))
                .put("exposure_ns", value(result.get(CaptureResult.SENSOR_EXPOSURE_TIME)))
                .put("frame_duration_ns", value(result.get(CaptureResult.SENSOR_FRAME_DURATION)));
    }

    private static JSONArray vendorNames(Iterable<?> keys) {
        TreeSet<String> names = new TreeSet<>();
        if (keys != null) for (Object key : keys) {
            String name;
            if (key instanceof CaptureRequest.Key<?> request) name = request.getName();
            else if (key instanceof CaptureResult.Key<?> result) name = result.getName();
            else if (key instanceof CameraCharacteristics.Key<?> characteristic) name = characteristic.getName();
            else continue;
            if (!name.startsWith("android.")) names.add(name);
        }
        return new JSONArray(names);
    }

    private static JSONObject describe(CameraCharacteristics c) throws JSONException {
        Integer level = c.get(INFO_SUPPORTED_HARDWARE_LEVEL);
        String hardware = level == null ? "unknown" : switch (level) {
            case INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY";
            case INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED";
            case INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL";
            case INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3";
            case INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL";
            default -> "unknown";
        };
        JSONArray ranges = new JSONArray(), sources = new JSONArray();
        var fps = c.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (fps != null) for (var range : fps) ranges.put(value(range));
        var map = c.get(SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        if (sizes != null) for (Size size : sizes) {
            JSONObject source = new JSONObject().put("size", size.toString());
            try { source.put("min_frame_ns", map.getOutputMinFrameDuration(SurfaceTexture.class, size)); }
            catch (RuntimeException ignored) { source.put("min_frame_ns", JSONObject.NULL); }
            sources.put(source);
        }
        JSONObject row = new JSONObject().put("hardware_level", hardware).put("fps_ranges", ranges)
                .put("video_stabilization", value(c.get(CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)))
                .put("optical_stabilization", value(c.get(LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)))
                .put("noise_reduction", value(c.get(NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)))
                .put("edge", value(c.get(EDGE_AVAILABLE_EDGE_MODES))).put("tonemap", value(c.get(TONEMAP_AVAILABLE_TONE_MAP_MODES)))
                .put("aberration", value(c.get(COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)))
                .put("hot_pixel", value(c.get(HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES)))
                .put("ae", value(c.get(CONTROL_AE_AVAILABLE_MODES))).put("af", value(c.get(CONTROL_AF_AVAILABLE_MODES)))
                .put("awb", value(c.get(CONTROL_AWB_AVAILABLE_MODES)))
                .put("max_ae_regions", value(c.get(CONTROL_MAX_REGIONS_AE))).put("max_af_regions", value(c.get(CONTROL_MAX_REGIONS_AF)))
                .put("max_awb_regions", value(c.get(CONTROL_MAX_REGIONS_AWB)))
                .put("faces", value(c.get(STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES))).put("sources", sources);
        if (Build.VERSION.SDK_INT >= 33) {
            var profiles = c.get(REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
            row.put("dynamic_range_profiles", profiles == null ? JSONObject.NULL : new JSONArray(profiles.getSupportedProfiles()))
                    .put("stream_use_cases", value(c.get(SCALER_AVAILABLE_STREAM_USE_CASES)));
        }
        JSONObject probes = new JSONObject();
        for (var probe : RoundProfiles.Probe.values()) {
            if (probe.capability == null) continue;
            probes.put(probe.key, new JSONObject().put("capability", probe.capability)
                    .put("value", RoundCameraProfile.capability(c, probe))
                    .put("eligible", RoundCameraProfile.eligible(c,probe,true))
                    .put("capability_known",RoundCameraProfile.capability(c,probe)>=0)
                    .put("confirmed_support",RoundCameraProfile.eligible(c,probe,false)));
        }
        row.put("experimental_probes", probes);
        row.put("vendor_keys", vendorNames(c.getAvailableCaptureRequestKeys()))
                .put("vendor_session_keys", vendorNames(Build.VERSION.SDK_INT >= 28 ? c.getAvailableSessionKeys() : null))
                .put("vendor_result_keys", vendorNames(c.getAvailableCaptureResultKeys()))
                .put("vendor_characteristics", vendorNames(c.getKeys()));
        return row;
    }

    private static JSONArray encoders() throws JSONException {
        JSONArray result = new JSONArray();
        for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!codec.isEncoder() || Build.VERSION.SDK_INT >= 29 && codec.isAlias()) continue;
            try {
                var caps = codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC);
                var video = caps.getVideoCapabilities();
                JSONArray profiles = new JSONArray(), modes = new JSONArray(), sizes = new JSONArray();
                for (var profile : caps.profileLevels) profiles.put(new JSONObject().put("profile", profile.profile).put("level", profile.level));
                for (int mode : new int[]{0, 1, 2, 3}) if (caps.getEncoderCapabilities().isBitrateModeSupported(mode)) {
                    modes.put(new String[]{"CQ", "VBR", "CBR", "CBR_FD"}[mode]);
                }
                for (int side : new int[]{360, 480, 640}) sizes.put(new JSONObject().put("side", side)
                        .put("supported", video.isSizeSupported(side, side)).put("fps30", video.areSizeAndRateSupported(side, side, 30))
                        .put("fps60", video.areSizeAndRateSupported(side, side, 60)));
                result.put(new JSONObject().put("name", codec.getName()).put("bitrate", value(video.getBitrateRange()))
                        .put("width", value(video.getSupportedWidths())).put("height", value(video.getSupportedHeights()))
                        .put("profiles", profiles).put("modes", modes).put("sizes", sizes)
                        .put("qp_bounds", Build.VERSION.SDK_INT >= 31 && caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_QpBounds)));
            } catch (RuntimeException ignored) {}
        }
        return result;
    }

    static String export(Context context, Map<String, JSONObject> results) {
        CameraManager manager = context.getSystemService(CameraManager.class);
        JSONObject report = new JSONObject();
        JSONArray cameras = new JSONArray();
        try {
            report.put("sdk", Build.VERSION.SDK_INT).put("cameras", cameras);
            for (String id : manager.getCameraIdList()) {
                try {
                    var c = manager.getCameraCharacteristics(id);
                    int facing = c.get(LENS_FACING);
                    if (facing != LENS_FACING_FRONT && facing != LENS_FACING_BACK) continue;
                    JSONObject row = describe(c).put("camera", facing == LENS_FACING_FRONT ? "front" : "rear")
                            .put("profile", RoundCameraProfile.select(c).name());
                    row.put("google_low_light",RoundBoost.status(id));
                    if (facing==LENS_FACING_BACK) {
                        var full=RoundVideoCameraController.fullHeight60(c);
                        row.put("full_height_60_source",full==null?JSONObject.NULL:full.toString());
                    }
                    cameras.put(row);
                    synchronized (results) {
                        JSONObject last = results.get(id);
                        if (last != null) row.put("last_capture", new JSONObject(last.toString()));
                    }
                    if (Build.VERSION.SDK_INT >= 28) {
                        JSONArray physical = new JSONArray();
                        for (String child : new TreeSet<>(c.getPhysicalCameraIds())) {
                            try { physical.put(describe(manager.getCameraCharacteristics(child))); }
                            catch (Exception ignored) { physical.put(JSONObject.NULL); }
                        }
                        row.put("physical_cameras", physical);
                    }
                    if (Build.VERSION.SDK_INT >= 31) {
                        try { row.put("extensions", new JSONArray(manager.getCameraExtensionCharacteristics(id).getSupportedExtensions())); }
                        catch (Exception ignored) { row.put("extensions", JSONObject.NULL); }
                    }
                } catch (Exception ignored) { cameras.put(JSONObject.NULL); }
            }
        } catch (Exception ignored) {}
        try { report.put("avc", encoders()); return report.toString(2); }
        catch (Exception ignored) { return report.toString(); }
    }
}
