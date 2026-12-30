package org.telegram.memo;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

public final class MemoPrefs {
    private static JSONObject values;
    private static final JSONObject empty = new JSONObject();

    static synchronized JSONObject data() {
        if (values == null) {
            try {
                values = new JSONObject(ApplicationLoader.applicationContext.getSharedPreferences("memo", 0)
                        .getString("preferences", "{}"));
            } catch (JSONException e) {
                FileLog.e(e);
                values = new JSONObject();
            }
            Look.load(values);
        }
        return values;
    }

    static JSONObject child(JSONObject root, String key) {
        JSONObject object = root.optJSONObject(key);
        return object == null ? new JSONObject() : object;
    }

    static JSONObject ghost(long uid) {
        JSONObject root = data();
        JSONObject profile = profile(root,uid);
        if (profile.optBoolean("enabled") && root.has("ghost_until")) {
            GhostSession.check(uid,root);
            long end=GhostSession.until(root,uid);
            if (end>0 && end<=GhostSession.now()) {
                try {return new JSONObject(profile.toString()).put("enabled",false);}
                catch(JSONException e) {return empty;}
            }
        }
        return profile;
    }

    static JSONObject profile(JSONObject root,long uid) {
        JSONObject accounts = root.optJSONObject("ghost_accounts");
        if (root.optBoolean("ghost_per_account") && accounts != null) {
            JSONObject profile = accounts.optJSONObject(Long.toString(uid));
            if (profile != null) return profile;
        }
        JSONObject common = root.optJSONObject("ghost");
        return common == null ? empty : common;
    }

    static synchronized void setGhost(long uid, String key, Object value) {
        try {
            JSONObject root = new JSONObject(data().toString());
            if (root.optBoolean("ghost_per_account")) {
                JSONObject accounts = child(root, "ghost_accounts");
                String id = Long.toString(uid);
                JSONObject profile = new JSONObject(ghost(uid).toString());
                root.put("ghost_accounts", accounts.put(id, profile.put(key, value)));
            } else root.put("ghost", child(root, "ghost").put(key, value));
            save(root);
        } catch (JSONException e) {
            FileLog.e(e);
        }
    }

    static synchronized void save(JSONObject root) {
        ApplicationLoader.applicationContext.getSharedPreferences("memo", 0).edit()
                .putString("preferences", root.toString()).apply();
        values = root;
        Look.load(root);
    }

    public static boolean lowLight() {return "auto".equals(data().optString("round_low_light"));}

    public static synchronized void lowLight(boolean enabled) {
        try {save(new JSONObject(data().toString()).put("round_low_light",enabled?"auto":"off"));}
        catch (JSONException e) {FileLog.e(e);}
    }

    private MemoPrefs() {}
}
