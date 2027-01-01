package org.telegram.memo;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.utils.recorder.normagram.RoundVideoSession.CameraResolution;

import static org.telegram.utils.settings.SharedSettings.*;

final class SettingsTransfer {
    static String file() throws JSONException {
        var root = export();
        return root.put("deleted_mark", MemoBackup.portableMark(root.optString("deleted_mark"))).toString(2);
    }

    static JSONObject export() throws JSONException {
        return Look.night(MemoBackup.merge(new JSONObject(Memo.settings().exportJson()), new JSONObject(MemoPrefs.data().toString()).put("message_menu",new org.json.JSONArray(MenuOrder.current())))
                .put("round_video_quality", roundVideoQuality.get()).put("round_video_size", roundVideoSize.get())
                .put("round_stabilization", roundStabilization.get())
                .put("round_fast",fastRounds.get()).put("round_remember_zoom",rememberZoom.get()).put("round_video_interpolate", wide()).put("round_video_fps", wideDefault()?60:roundVideoFps.get()).put("round_video_bitrate", roundVideoVideoBitrate.get())
                .put("round_audio_bitrate", roundAudioBitrate.get()).put("round_audio_mic", roundAudioMic.get())
                .put("round_audio_denoise", roundAudioDenoise.get()).put("round_video_composition", roundVideoComposition.get())
                .put("round_video_camera_resolution", roundVideoCameraResolution.get().name())
                .put("bubble_radius", Math.max(1, org.telegram.messenger.SharedConfig.bubbleRadius)));
    }

    static void apply(JSONObject patch) throws JSONException {
        JSONObject root = MemoBackup.merge(export(), patch);
        MemoSettings.importJson(ApplicationLoader.applicationContext, root.toString());
        for (String key : MemoBackup.HISTORY) root.remove(key);
        root.remove("translucent_explicit");
        root.remove("media_limit_mb");
        Look.applyNight(patch, root);
        if (patch.has("bubble_radius")) Look.radius(root.getInt("bubble_radius"));
        for (String key : new String[]{"night_schedule", "night_start", "night_end", "bubble_radius"}) root.remove(key);
        for (String kind : new String[]{"max", "balanced", "data_saver", "custom"})
            if (kind.equals(patch.opt("round_video_quality"))) roundVideoQuality.set(kind);
        for (CameraResolution resolution : CameraResolution.values())
            if (resolution.name().equals(patch.opt("round_video_camera_resolution"))) roundVideoCameraResolution.set(resolution);
        for (int size : new int[]{360, 480, 640}) if (patch.optInt("round_video_size") == size) roundVideoSize.set(size);
        if (patch.opt("round_video_fps") instanceof Integer fps && (fps == 0 || fps == 30 || fps == 60)) roundVideoFps.set(fps);
        if (patch.opt("round_fast") instanceof Boolean fast) fastRounds.set(fast);
        if (patch.opt("round_remember_zoom") instanceof Boolean remember) rememberZoom.set(remember);
        if (patch.opt("round_video_interpolate") instanceof Boolean interpolate) roundInterpolate.set(interpolate);
        if (patch.opt("round_stabilization") instanceof Boolean value) roundStabilization.set(value);
        for (int bps : new int[]{64000, 96000, 128000}) if (patch.optInt("round_audio_bitrate") == bps) roundAudioBitrate.set(bps);
        for (int bps : new int[]{750000, 1000000, 1200000, 1500000, 2000000, 2500000})
            if (patch.optInt("round_video_bitrate") == bps) roundVideoVideoBitrate.set(bps);
        if (patch.opt("round_audio_mic") instanceof Boolean value) roundAudioMic.set(value);
        if (patch.opt("round_audio_denoise") instanceof Boolean value) roundAudioDenoise.set(value);
        if (patch.opt("round_video_composition") instanceof Boolean value) roundVideoComposition.set(value);
        for (var it=root.keys();it.hasNext();) {
            String field=it.next();
            if (field.startsWith("round_") && !field.equals("round_low_light") && !field.equals("round_light")) it.remove();
        }
        root.put("menu_custom",!MenuOrder.read(root.optJSONArray("message_menu")).equals(MenuOrder.DEFAULT));
        MemoPrefs.save(root);
        if (patch.has("original_look")) Look.relabel();
        if(Boolean.FALSE.equals(patch.opt("voice_resume")))VoicePlayback.forget();
        if (patch.has("recent_stickers_limit") || patch.has("only_added_stickers")) {
            for (int slot = 0; slot < org.telegram.messenger.UserConfig.MAX_ACCOUNT_COUNT; slot++)
                if (Memo.account(slot) != 0) org.telegram.messenger.MediaDataController.getInstance(slot).trimRecentStickers();
        }
    }
}
