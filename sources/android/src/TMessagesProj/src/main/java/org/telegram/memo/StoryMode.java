package org.telegram.memo;

import org.json.JSONObject;

final class StoryMode {
    static final String KEY = "story_view_mode";
    static final String[] VALUES = {"ask", "incognito", "open"};

    static String read(JSONObject profile) {
        if (profile == null) return "ask";
        return switch (profile.optString(KEY)) {
            case "incognito" -> "incognito";
            case "open" -> "open";
            default -> "ask";
        };
    }

    static String decide(JSONObject profile, boolean own) {
        if (own) return "open";
        if (profile.optBoolean("enabled") && profile.optBoolean("hide_story_views", true)) return "incognito";
        return read(profile);
    }
}
