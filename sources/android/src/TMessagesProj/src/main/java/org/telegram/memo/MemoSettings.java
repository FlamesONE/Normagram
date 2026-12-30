package org.telegram.memo;

import android.content.Context;
import android.util.Log;
import org.json.JSONException;
import org.json.JSONObject;

public record MemoSettings(boolean saveDeleted, boolean saveEdits, boolean saveBots, boolean saveMedia,
                           int mediaLimitMb, boolean saveExpired, boolean showLabel, boolean translucent) {
    public static final MemoSettings DEFAULT = new MemoSettings(true, true, true, true, 2048, false, true, true);

    private record Cached(String json, MemoSettings settings) {}
    private static volatile Cached cached;

    public static MemoSettings read(Context context) {
        String json = context.getSharedPreferences("memo", Context.MODE_PRIVATE).getString("history", null);
        if (json == null) return DEFAULT;
        Cached current = cached;
        if (current != null && json.equals(current.json)) return current.settings;
        try {
            MemoSettings settings = parse(json);
            cached = new Cached(json, settings);
            return settings;
        } catch (JSONException e) {
            Log.e("Normagram", "Invalid history settings", e);
            return DEFAULT;
        }
    }

    private static boolean flag(JSONObject object, String key, boolean fallback) {
        return object.opt(key) instanceof Boolean value ? value : fallback;
    }

    private static MemoSettings parse(String json) throws JSONException {
        JSONObject obj = new JSONObject(json);
        int limit = obj.opt("media_limit_mb") instanceof Integer n && n >= 0 ? n : DEFAULT.mediaLimitMb;
        return new MemoSettings(flag(obj, "save_deleted", DEFAULT.saveDeleted), flag(obj, "save_edits", DEFAULT.saveEdits),
                flag(obj, "save_bots", DEFAULT.saveBots), flag(obj, "save_media", DEFAULT.saveMedia), limit,
                flag(obj, "save_expired", DEFAULT.saveExpired), flag(obj, "show_label", DEFAULT.showLabel),
                MemoBackup.translucent(obj));
    }

    public static void importJson(Context context, String json) throws JSONException {
        context.getSharedPreferences("memo", Context.MODE_PRIVATE).edit().putString("history", parse(json).exportJson()).apply();
    }

    public String exportJson() throws JSONException {
        return new JSONObject().put("save_deleted",saveDeleted).put("save_edits",saveEdits).put("save_bots",saveBots)
                .put("save_media",saveMedia).put("media_limit_mb",mediaLimitMb).put("save_expired",saveExpired)
                .put("show_label",showLabel).put("translucent",translucent).put("translucent_explicit", true).toString();
    }
}
