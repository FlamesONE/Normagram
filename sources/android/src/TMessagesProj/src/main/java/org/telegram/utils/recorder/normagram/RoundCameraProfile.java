package org.telegram.utils.recorder.normagram;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.hardware.camera2.*;
import android.hardware.camera2.params.Face;
import android.hardware.camera2.params.MeteringRectangle;
import android.os.Build;
import android.util.Range;
import android.util.Size;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.SharedConfig;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static android.hardware.camera2.CameraCharacteristics.*;

public final class RoundCameraProfile {
    private static final Map<String, JSONObject> results = new HashMap<>();
    private final CameraCharacteristics c;
    private final List<CaptureRequest.Key<?>> keys;
    private final String id;
    private final JSONObject template;
    private boolean enabled;
    private RoundCameraPolicy.Capabilities caps;
    private RoundCameraPolicy.Plan plan;
    private boolean firstSnapshot = true;
    private final int fps;
    private final Range<Integer> original;
    private final Map<CaptureRequest.Key<Integer>, Integer> requested = new HashMap<>();
    private Rect face;
    private long nextUpdate;
    private long previous;
    private int frames;
    private boolean hot;
    private boolean probed;
    private boolean faces;

    RoundCameraProfile(String id, CameraCharacteristics c, int fps, Range<Integer> original, CaptureRequest.Builder builder) {
        template = RoundCameraReport.template(builder);
        this.c = c;
        this.fps = fps;
        this.original = original;
        this.id = id;
        keys = c.getAvailableCaptureRequestKeys();
    }

    static RoundProfiles.Profile select(CameraCharacteristics c) {
        Integer level = c.get(INFO_SUPPORTED_HARDWARE_LEVEL);
        return RoundProfiles.select(Build.MANUFACTURER, Build.BRAND, level == null ? -1 : level, weak());
    }

    static boolean enhanced(CameraCharacteristics c) {
        return select(c) != RoundProfiles.Profile.C;
    }

    private static boolean weak() {
        return SharedConfig.getDevicePerformanceClass() == SharedConfig.PERFORMANCE_CLASS_LOW;
    }

    private static int number(CameraCharacteristics c, Key<Integer> key) {
        Integer n = c.get(key);
        return n == null ? 0 : n;
    }

    static RoundCameraPolicy.Capabilities capabilities(CameraCharacteristics c, int fps) {
        boolean stream = false;
        if (Build.VERSION.SDK_INT >= 33) {
            long[] cases = c.get(SCALER_AVAILABLE_STREAM_USE_CASES);
            if (cases != null) for (long use : cases) if (use == SCALER_AVAILABLE_STREAM_USE_CASES_VIDEO_RECORD) stream = true;
        }
        return new RoundCameraPolicy.Capabilities(number(c, INFO_SUPPORTED_HARDWARE_LEVEL), weak(),
                number(c, LENS_FACING) == LENS_FACING_FRONT, Build.VERSION.SDK_INT, fps,
                c.get(NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES), c.get(EDGE_AVAILABLE_EDGE_MODES),
                c.get(TONEMAP_AVAILABLE_TONE_MAP_MODES), c.get(COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES),
                c.get(HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES), c.get(CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES),
                c.get(LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION), c.get(STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES),
                number(c, CONTROL_MAX_REGIONS_AE), number(c, CONTROL_MAX_REGIONS_AF), number(c, CONTROL_MAX_REGIONS_AWB),
                stream, has(c.get(CONTROL_AE_AVAILABLE_MODES), CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY));
    }

    public static boolean camera60(Context context,boolean front){
        if(Build.VERSION.SDK_INT<23)return false;
        try{
            if(defaultWide())return RoundEncoding.supports60();
            var manager=context.getSystemService(CameraManager.class);
            for(var id:manager.getCameraIdList()){
                var camera=manager.getCameraCharacteristics(id);
                if(Integer.valueOf(front?LENS_FACING_FRONT:LENS_FACING_BACK).equals(camera.get(LENS_FACING)))
                    return RoundVideoCameraController.supports60(camera) && RoundEncoding.supports60();
            }
        }catch(Exception ignored){}
        return false;
    }

    public static boolean defaultWide() {
        return onePlus() && !weak();
    }

    public static boolean onePlus() {
        return RoundProfiles.select(Build.MANUFACTURER, Build.BRAND, INFO_SUPPORTED_HARDWARE_LEVEL_FULL, false) == RoundProfiles.Profile.A;
    }

    private static SharedPreferences guard(Context context) {
        return context.getSharedPreferences("round_camera_trials", Context.MODE_PRIVATE);
    }

    public static List<RoundProfiles.Run> schedule(Context context, boolean front, boolean vendor, boolean steady, boolean advanced) throws CameraAccessException {
        CameraManager manager = context.getSystemService(CameraManager.class);
        java.util.Set<String> keys = new java.util.HashSet<>();
        RoundProfiles.Profile available = RoundProfiles.Profile.C;
        boolean eis = false, fps60 = false, fixed24 = false;
        boolean rearFull=false;
        for (String id : manager.getCameraIdList()) {
            var c = manager.getCameraCharacteristics(id);
            if (!Integer.valueOf(front ? LENS_FACING_FRONT : LENS_FACING_BACK).equals(c.get(LENS_FACING))) continue;
            if (!enhanced(c)) continue;
            available = select(c);
            for (var key : c.getAvailableCaptureRequestKeys()) keys.add(key.getName());
            if (Build.VERSION.SDK_INT >= 28 && c.getAvailableSessionKeys() != null)
                for (var key : c.getAvailableSessionKeys()) keys.add(key.getName());
            Range<Integer>[] ranges = c.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            fixed24 = Build.VERSION.SDK_INT >= 28 && ranges != null && java.util.Arrays.asList(ranges).contains(new Range<>(24, 24));
            rearFull=!front && RoundVideoCameraController.fullHeight60(c)!=null;
            fps60 = available == RoundProfiles.Profile.A && RoundVideoCameraController.supports60(c) && RoundEncoding.supports60();
            var caps = capabilities(c, 30);
            var stabilized = RoundCameraPolicy.plan(caps, true, true);
            eis = stabilized.stabilization() > 0 && c.getAvailableCaptureRequestKeys().contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE);
            break;
        }
        var blocked = guard(context).getAll().keySet();
        var runs = RoundProfiles.schedule(available, keys, blocked, Build.FINGERPRINT, front, vendor, steady, eis, fps60);
        if (advanced) {
            if (!front && !rearFull) runs.removeIf(run->run.variant()==RoundProfiles.Variant.FPS60);
            RoundProfiles.extend(runs,available,fixed24,(front || !rearFull) && RoundEncoding.supports60());
        }
        return runs;
    }

    public static List<RoundProfiles.Run> experiments(Context context,boolean front) throws CameraAccessException {
        var manager=context.getSystemService(CameraManager.class);
        var blocked=guard(context).getAll().keySet();
        var runs=new java.util.ArrayList<RoundProfiles.Run>();
        for (var id:manager.getCameraIdList()) {
            var c=manager.getCameraCharacteristics(id);
            if (!Integer.valueOf(front?LENS_FACING_FRONT:LENS_FACING_BACK).equals(c.get(LENS_FACING)) || !enhanced(c)) continue;
            var profile=select(c);
            if (RoundBoost.ready(id) || profile==RoundProfiles.Profile.A) runs.add(new RoundProfiles.Run(profile,null,RoundProfiles.Variant.LOW_LIGHT));
            if (front && profile==RoundProfiles.Profile.A) for (var probe:RoundProfiles.Probe.values()) {
                if (probe.capability!=null && eligible(c,probe,true) && !probe.blocked(blocked,Build.FINGERPRINT))
                    runs.add(new RoundProfiles.Run(profile,probe,RoundProfiles.Variant.QUALCOMM));
            }
            break;
        }
        return runs;
    }


    static int capability(CameraCharacteristics c, RoundProfiles.Probe probe) {
        try {
            for (var key : c.getKeys()) if (key.getName().equals(probe.capability))
                return RoundProfiles.Probe.scalar(c.get(key));
        } catch (RuntimeException ignored) {}
        return -1;
    }

    static boolean eligible(CameraCharacteristics c, RoundProfiles.Probe probe, boolean explicit) {
        if (Build.VERSION.SDK_INT < 29 || c.getAvailableSessionKeys() == null) return false;
        boolean request = false, session = false;
        for (var key : c.getAvailableCaptureRequestKeys()) request |= key.getName().equals(probe.key);
        for (var key : c.getAvailableSessionKeys()) session |= key.getName().equals(probe.key);
        return probe.eligible(request, session, capability(c, probe),explicit);
    }

    static void begin(Context context, CameraCharacteristics c, RoundEncoding encoding) {
        if (encoding.failedTrial || encoding.marker != null || encoding.profile != RoundProfiles.Profile.A) return;
        if (encoding.comparison == null && !encoding.boost && encoding.variant==RoundProfiles.Variant.STANDARD && number(c, LENS_FACING) == LENS_FACING_FRONT)
            encoding.probe = RoundProfiles.APPROVED_FRONT.get(Build.MODEL);
        var probe = encoding.probe;
        if (probe == null) return;
        boolean explicit=encoding.comparison!=null && encoding.variant==RoundProfiles.Variant.QUALCOMM;
        boolean approved=encoding.comparison==null && RoundProfiles.APPROVED_FRONT.get(Build.MODEL)==probe;
        if (probe.capability != null && (!(explicit || approved) || !eligible(c,probe,true) || number(c, LENS_FACING) != LENS_FACING_FRONT)) {
            encoding.fallback();
            return;
        }
        var prefs = guard(context);
        String marker = probe.marker(Build.FINGERPRINT);
        if (probe.blocked(prefs.getAll().keySet(), Build.FINGERPRINT) || !prefs.edit().putBoolean(marker, true).commit()) {
            encoding.fallback();
            return;
        }
        encoding.marker = marker;
    }

    static void serviceFailed(Context context,RoundEncoding encoding) {
        if (encoding.marker!=null && encoding.probe!=null && encoding.probe.capability!=null && encoding.probeValue!=null)
            guard(context).edit().putBoolean("service/"+encoding.marker,true).commit();
    }

    static void passed(Context context, RoundEncoding encoding) {
        if (encoding.marker == null) return;
        if (encoding.probe.capability==null && (encoding.timedOut || encoding.failedTrial)) return;
        var edit = guard(context).edit().remove(encoding.marker);
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) edit.apply();
        else if (!edit.commit()) android.util.Log.w("Normagram", "Could not clear camera trial marker");
    }

    private static boolean has(int[] values, int value) {
        if (values != null) for (int item : values) if (item == value) return true;
        return false;
    }

    private boolean set(CaptureRequest.Builder builder, CaptureRequest.Key<Integer> key, int value) {
        if (value == RoundCameraPolicy.DEFAULT || !keys.contains(key)) return false;
        builder.set(key, value);
        requested.put(key, value);
        return true;
    }

    private void processing(CaptureRequest.Builder b) {
        set(b, CaptureRequest.NOISE_REDUCTION_MODE, plan.noise());
        set(b, CaptureRequest.EDGE_MODE, plan.edge());
        set(b, CaptureRequest.TONEMAP_MODE, plan.tone());
        set(b, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, plan.aberration());
        set(b, CaptureRequest.HOT_PIXEL_MODE, plan.hotPixel());
    }

    void apply(CaptureRequest.Builder b, Context context, RoundEncoding encoding) {
        caps = capabilities(c, fps);
        plan = RoundCameraPolicy.plan(caps, encoding.profile == RoundProfiles.Profile.A, encoding.stabilize);
        enabled = plan.enhanced();
        if (!enabled) return;
        processing(b);
        faces = set(b, CaptureRequest.STATISTICS_FACE_DETECT_MODE, plan.faces());
        boolean stabilized = set(b, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, plan.stabilization()) && plan.stabilization() > 0;
        set(b, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, plan.optical());
        Integer value = applyProbe(b, keys, c, context, encoding, stabilized ? plan.stabilization() : RoundCameraPolicy.DEFAULT);
        if (encoding.probe != null && encoding.probe.capability != null && encoding.sessionProbe != null && value == null)
            throw new IllegalStateException("Camera probe type changed");
        probed = value != null || encoding.sessionProbe != null;
    }

    private static Class<?> declaredType(CaptureRequest.Key<?> key) {
        // Some framework builds expose the type of a vendor key without a template value.
        try {
            Object metadata=key.getClass().getMethod("getNativeKey").invoke(key);
            return (Class<?>)metadata.getClass().getMethod("getType").invoke(metadata);
        } catch (ReflectiveOperationException | RuntimeException ignored) {return null;}
    }

    static Integer applyProbe(CaptureRequest.Builder builder, List<CaptureRequest.Key<?>> available, CameraCharacteristics c,
                              Context context, RoundEncoding encoding, int stabilization) {
        RoundProfiles.Probe probe = encoding.probe;
        if (probe == null || available == null || encoding.profile != RoundProfiles.Profile.A || encoding.failedTrial
                || probe == RoundProfiles.Probe.STEADY && number(c, LENS_FACING) != LENS_FACING_BACK
                || probe == RoundProfiles.Probe.STABILIZATION && stabilization <= 0) return null;
        for (var key : available) {
            if (!probe.key.equals(key.getName())) continue;
            if (encoding.marker == null) return null;
            int value = probe == RoundProfiles.Probe.STABILIZATION ? stabilization : probe.value;
            if (probe==RoundProfiles.Probe.QLL || probe==RoundProfiles.Probe.DCG) {
                if (Build.VERSION.SDK_INT<29 || !onePlus()) return null;
                encoding.typeSource="camera_service";
                encoding.probeType="int32";
                builder.set(new CaptureRequest.Key<Integer>(probe.key,Integer.class),value);
                encoding.probeValue=value;
                return value;
            }
            Object sample;
            try {sample=builder.get(key);} catch (IllegalArgumentException ignored) {sample=null;}
            Object typed=sample==null?RoundProfiles.Probe.declared(declaredType(key),value):RoundProfiles.Probe.typed(sample,value);
            encoding.typeSource=sample==null?"declared":"template";
            if (typed == null) {
                if (probe.capability != null) {
                    encoding.probeType = "unknown";
                    encoding.typeSource="unavailable";
                    passed(context,encoding);
                    encoding.marker=null;
                    return null;
                }
                typed = value;
            }
            encoding.probeType=typed instanceof Byte?"byte":typed instanceof byte[]?"byte[]":typed instanceof int[]?"int32[]":"int32";
            @SuppressWarnings("unchecked") CaptureRequest.Key<Object> advertised = (CaptureRequest.Key<Object>) key;
            builder.set(advertised, typed);
            encoding.probeValue = value;
            return value;
        }
        return null;
    }

    private boolean regions(CaptureRequest.Builder b, boolean supported, CaptureRequest.Key<MeteringRectangle[]> key, MeteringRectangle[] areas) {
        if (!supported || !keys.contains(key)) return false;
        b.set(key, areas);
        return true;
    }

    private boolean focus(CaptureRequest.Builder b, TotalCaptureResult result) {
        if (!faces) return false;
        Face[] detected = result.get(CaptureResult.STATISTICS_FACES);
        Rect best = null;
        if (detected != null) for (Face f : detected) {
            if (f.getScore() >= 50 && (best == null || f.getBounds().width() > best.width())) best = f.getBounds();
        }
        Rect area = result.get(CaptureResult.SCALER_CROP_REGION);
        if (area == null) area = c.get(SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (area == null) return false;
        MeteringRectangle[] target;
        if (best == null) {
            if (face == null) return false;
            face = null;
            target = new MeteringRectangle[]{new MeteringRectangle(area, 0)};
        } else {
            Rect next = new Rect(best);
            if (face != null) {
                next.set((face.left * 3 + next.left) / 4, (face.top * 3 + next.top) / 4,
                        (face.right * 3 + next.right) / 4, (face.bottom * 3 + next.bottom) / 4);
                if (Math.abs(next.centerX() - face.centerX()) + Math.abs(next.centerY() - face.centerY()) < area.width() / 100
                        && Math.abs(next.width() - face.width()) < area.width() / 100) return false;
            }
            if (!next.intersect(area) || next.isEmpty()) return false;
            face = next;
            target = new MeteringRectangle[]{new MeteringRectangle(face, 800)};
        }
        return regions(b, plan.ae(), CaptureRequest.CONTROL_AE_REGIONS, target)
                | regions(b, plan.af(), CaptureRequest.CONTROL_AF_REGIONS, target)
                | regions(b, plan.awb(), CaptureRequest.CONTROL_AWB_REGIONS, target);
    }

    boolean update(CaptureRequest.Builder b, TotalCaptureResult result, RoundEncoding encoding, Size input, int crop) {
        if (encoding.metrics != null) encoding.metrics.frame(result, c, input, crop, fps);
        long now = android.os.SystemClock.elapsedRealtime();
        frames++;
        if (now < nextUpdate) return false;
        nextUpdate = now + 450;
        if (!enabled) {
            snapshot(result, encoding, input, now);
            previous = now;
            frames = 0;
            return false;
        }
        boolean changed = focus(b, result);
        // Reconfiguring the sensor mid-clip can stall the camera for several frames.
        boolean throttle = encoding.hot();
        if (encoding.comparison == null && throttle != hot) {
            hot = throttle;
            Range<Integer> range = original;
            if (hot) {
                Range<Integer>[] choices = c.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                Range<Integer> selected = null;
                if (choices != null) for (Range<Integer> option : choices) {
                    if (option.getUpper() > 30 || !option.contains(24)) continue;
                    if (selected == null || option.getUpper() < selected.getUpper()
                            || option.getUpper().equals(selected.getUpper()) && option.getLower() > selected.getLower()) selected = option;
                }
                if (selected != null) range = selected;
            }
            if (range != null && keys.contains(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)) {
                b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range);
                changed = true;
            }
        }
        if (probed) {
            for (CaptureResult.Key<?> key : result.getKeys()) {
                if (encoding.probe.key.equals(key.getName())) {
                    encoding.probeInResult = true;
                    if (encoding.probeValue != null && RoundProfiles.Probe.scalar(result.get(key)) == encoding.probeValue)
                        encoding.trialPassed = true;
                }
            }
        }
        snapshot(result, encoding, input, now);
        previous = now;
        frames = 0;
        return changed;
    }

    private void snapshot(TotalCaptureResult result, RoundEncoding encoding, Size input, long now) {
        try {
            JSONObject report = new JSONObject(), applied = new JSONObject(), asked = new JSONObject();
            for (var item : requested.entrySet()) {
                String name = item.getKey().getName();
                asked.put(name, item.getValue());
                applied.put(name, JSONObject.NULL);
            }
            if (encoding.probe != null && encoding.probeValue != null) {
                asked.put(encoding.probe.key, encoding.probeValue);
                applied.put(encoding.probe.key, JSONObject.NULL);
            }
            if (encoding.probe != null) report.put("probe_key", encoding.probe.key)
                    .put("capability",encoding.probe.capability==null?JSONObject.NULL:capability(c,encoding.probe))
                    .put("probe_type", encoding.probeType).put("probe_in_result", encoding.probeInResult)
                    .put("probe_type_source",encoding.typeSource).put("probe_value",encoding.probeValue==null?encoding.probe.value:encoding.probeValue)
                    .put("session_accepted",encoding.sessionAccepted).put("experimental_value", encoding.probe.capability != null);
            report.put("service_recovered",encoding.serviceError && encoding.failedTrial);
            report.put("low_light_requested",encoding.boost || encoding.localLight).put("low_light_active",encoding.boostActive || encoding.fused)
                    .put("local_low_light",encoding.fused)
                    .put("low_light_error",encoding.boostFailure==null?JSONObject.NULL:encoding.boostFailure);
            report.put("camera_service_error",encoding.serviceError)
                    .put("camera_service_restart",JSONObject.NULL)
                    .put("fallback_reason",encoding.metrics==null || encoding.metrics.fallback==null?JSONObject.NULL:encoding.metrics.fallback);
            RoundCameraReport.capture(result, asked, applied);
            report.put("template_record", template).put("stock", encoding.stock)
                    .put("session_parameter", encoding.sessionProbe != null)
                    .put("audio_bps", encoding.audio).put("peak_video_bps", encoding.peak);
            report.put("requested", asked).put("applied", applied).put("input", input.toString()).put("output", encoding.resolution.getSize())
                    .put("enhanced", enabled).put("variant", encoding.variant.name())
                    .put("thermal", hot).put("face_metering", face != null).put("oneplus_trial", probed).put("vendor_confirmed", encoding.trialPassed)
                    .put("camera_target_fps", fps).put("encoder_fps", encoding.frameRate())
                    .put("active_profile", encoding.profile.name()).put("fallback", encoding.failedTrial);
            if (previous != 0) report.put("fps", Math.round(frames * 1000.0 / (now - previous)));
            if (encoding.metrics != null) report.put("metrics", encoding.metrics.data)
                    .put("clip", "round_check_" + encoding.comparison + ".mp4");
            synchronized (results) {
                if (encoding.comparison == null) {
                    results.put(id, report);
                } else {
                    JSONObject pair = results.get(id);
                    if (pair == null || !pair.has("comparison") || firstSnapshot && ("C".equals(encoding.comparison) || "A_before".equals(encoding.comparison))) {
                        pair = new JSONObject().put("comparison", new JSONObject());
                        results.put(id, pair);
                    }
                    pair.getJSONObject("comparison").put(encoding.comparison, report);
                    firstSnapshot = false;
                }
            }
        } catch (JSONException | RuntimeException e) {
            android.util.Log.w("Normagram", "Camera result unavailable", e);
        }
    }

    public static String report(Context context) {
        return RoundCameraReport.export(context, results);
    }
}
