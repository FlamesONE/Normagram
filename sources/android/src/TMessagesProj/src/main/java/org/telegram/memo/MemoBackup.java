package org.telegram.memo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class MemoBackup {
    static final String[] DISPLAY={"show_deleted_time","collapse_deleted","deleted_in_preview","save_view_once"};
    static final String[] HISTORY = {"save_deleted", "save_edits", "save_bots", "save_media", "save_expired", "show_label", "translucent"};
    static final String[] GHOST = {"enabled", "hide_read", "hide_story_views", "hide_online", "hide_typing",
            "offline_after_online", "read_after_reply", "schedule_messages", "read_after_reaction", "read_after_poll", "show_ghost_status"};
    static final String[] FILTERS = {"filters_enabled", "filters_in_chats", "hide_blocked", "filter_show"};
    static final String[] ALERTS = {"keep_deleted_notification", "beacon_muted"};
    static final String[] CHAT_MEDIA = {"media_private", "media_private_groups", "media_public_groups", "media_private_channels", "media_public_channels"};
    static final String[] OBSERVE = {"save_read_dates", "save_last_seen", "edited_mark"};
    static final String[] INPUT = {
            "hide_attach",
            "hide_commands",
            "hide_emoji_button",
            "hide_mic",
            "hide_timer",
            "hide_gift",
            "hide_ai",
            "hide_bot_popup",
            "hide_reactions_channels",
            "hide_reactions_groups",
            "hide_reactions_private",
            "show_forwards",
            "hide_share",
            "skip_link_warning",
            "username_link",
            "link_preview",
            "filter_zalgo"};
    static final String[] MENU = {"menu_reactions","menu_views","menu_hide","menu_author","menu_details","menu_repeat","menu_filter","menu_snapshot","menu_translate"};
    static final String[] STICKERS = {"only_added_stickers", "hide_greeting_sticker"};
    static final String[] CHATS = {"show_seconds", "hide_ads", "hide_stories", "hide_similar_channels",
            "hide_premium_status", "hide_all_chats_folder", "confirm_sticker", "confirm_gif", "confirm_voice", "confirm_round"};

    static boolean defaultOn(String key) {
        if (java.util.Arrays.asList(CHAT_MEDIA).contains(key)) return true;
        return switch (key) {
            case "voice_resume","voice_autoplay","save_deleted", "save_edits", "save_bots", "save_media", "show_label", "translucent", "hide_read",
                 "hide_story_views", "hide_online", "hide_typing", "read_after_reply", "filters_enabled", "filters_in_chats" -> true;
            default -> false;
        };
    }

    static JSONObject flags(JSONObject current, JSONObject patch, String[] keys) throws JSONException {
        JSONObject result = current == null ? new JSONObject() : current;
        for (String key : keys) {
            if (patch != null && patch.opt(key) instanceof Boolean value) result.put(key, value);
            else if (!result.has(key)) result.put(key, defaultOn(key));
        }
        if (keys == GHOST) {
            JSONObject source = patch != null && (patch.has("silent_mode") || patch.has("send_silently")) ? patch : result;
            String silent = source.optString("silent_mode", source.optBoolean("send_silently") ? "ghost" : "never");
            if (!silent.equals("ghost") && !silent.equals("always")) silent = "never";
            result.put("silent_mode", silent);
            result.remove("send_silently");
            JSONObject exclusions = patch == null ? null : patch.optJSONObject("exclusions");
            if (exclusions != null) result.put("exclusions", new JSONObject(exclusions.toString()));
            else if (!result.has("exclusions")) result.put("exclusions", new JSONObject());
            boolean supplied = patch != null && (patch.has(StoryMode.KEY) || patch.has("ask_before_story"));
            result.put(StoryMode.KEY, StoryMode.read(supplied ? patch : result));
            result.remove("ask_before_story");
        }
        return result;
    }

    static boolean hidden(JSONObject mode, long peer, String key) {
        JSONObject all = mode.optJSONObject("exclusions");
        JSONObject rule = all == null ? null : all.optJSONObject(Long.toString(peer));
        return switch (rule == null ? "" : rule.optString(key)) {
            case "never" -> true;
            case "always" -> false;
            default -> mode.optBoolean("enabled") && mode.optBoolean("hide_" + key, true);
        };
    }

    static boolean translucent(JSONObject settings) {
        return !Boolean.TRUE.equals(settings.opt("translucent_explicit")) || !Boolean.FALSE.equals(settings.opt("translucent"));
    }

    static String mark(String value) {
        return switch (value) {
            case "" -> "trash";
            case "✕", "×" -> "cross";
            case "👁" -> "eye";
            case " " -> "none";
            default -> value;
        };
    }

    static String portableMark(String value) {
        return switch (value) {
            case "trash" -> "";
            case "cross" -> "✕";
            case "eye" -> "👁";
            case "none" -> " ";
            default -> value;
        };
    }

    private static void range(JSONObject out, JSONObject patch, String key, int low, int high, int standard) throws JSONException {
        if (patch.opt(key) instanceof Integer value && value >= low && value <= high) out.put(key, value);
        if (!out.has(key)) out.put(key, standard);
    }

    static JSONObject merge(JSONObject base, JSONObject patch) throws JSONException {
        JSONObject out = new JSONObject(base.toString());
        for (String[] keys : new String[][]{HISTORY, DISPLAY, CHAT_MEDIA, OBSERVE, FILTERS, INPUT, STICKERS, CHATS, ALERTS, {"ghost_per_account","show_ghost_status","frequent_stickers","original_look"}}) flags(out, patch, keys);
        flags(out,patch,new String[]{"voice_resume","voice_autoplay","round_light"});
        var order=patch.has("message_menu")?MenuOrder.read(patch.optJSONArray("message_menu")):MenuOrder.saved(base);
        out.put("message_menu",new JSONArray(order));
        if (!patch.has("show_ghost_status") && !base.has("show_ghost_status")) {
            JSONObject legacy=patch.optJSONObject("ghost");
            if (legacy==null) legacy=base.optJSONObject("ghost");
            if (legacy!=null) out.put("show_ghost_status",legacy.optBoolean("show_ghost_status"));
        }
        for (String field:new String[]{"exclusions","ghost_until"}) {
            JSONObject obj=patch.optJSONObject(field);
            if (obj!=null) out.put(field,new JSONObject(obj.toString()));
        }
        if (patch.optJSONObject("history_chats")!=null) out.put("history_chats",new JSONObject(patch.getJSONObject("history_chats").toString()));
        out.put("translucent", translucent(patch.opt("translucent") instanceof Boolean ? patch : base));
        out.put("translucent_explicit", true);
        out.put("ghost", flags(out.optJSONObject("ghost"), patch.optJSONObject("ghost"), GHOST));
        JSONObject accounts = out.optJSONObject("ghost_accounts");
        if (accounts == null) accounts = new JSONObject();
        for (var it = accounts.keys(); it.hasNext();) {
            JSONObject profile = accounts.optJSONObject(it.next());
            if (profile != null) flags(profile, null, GHOST);
        }
        JSONObject incoming = patch.optJSONObject("ghost_accounts");
        if (incoming != null) for (var it = incoming.keys(); it.hasNext();) {
            String id = it.next();
            if (id.matches("[1-9][0-9]{0,18}") && incoming.optJSONObject(id) != null)
                accounts.put(id, flags(accounts.optJSONObject(id), incoming.optJSONObject(id), GHOST));
        }
        out.put("ghost_accounts", accounts);
        if (patch.opt("recent_stickers_limit") instanceof Integer n && (n == 0 || n == 30 || n == 100 || n == 200))
            out.put("recent_stickers_limit", n);
        if (!out.has("recent_stickers_limit")) out.put("recent_stickers_limit", 200);
        for (String key : new String[]{"media_wifi_mb", "media_mobile_mb"}) {
            if (patch.opt(key) instanceof Integer value && value >= 0) out.put(key, value);
            if (!out.has(key)) out.put(key, 0);
        }
        if (patch.opt("deleted_mark") instanceof String mark && mark.length() <= 16) out.put("deleted_mark", mark(mark));
        if (!out.has("deleted_mark")) out.put("deleted_mark", "trash");
        range(out, patch, "bubble_width", 320, 720, Look.WIDTH);
        range(out, patch, "bubble_radius", 1, 18, Look.RADIUS);
        out.put("bubble_radius", Math.min(Look.RADIUS, out.getInt("bubble_radius")));
        range(out, patch, "avatar_radius", 1, 50, Look.AVATARS);
        range(out, patch, "deleted_opacity", 30, 100, Look.OPACITY);
        range(out, patch, "night_start", 0, 23, 22);
        range(out, patch, "night_end", 0, 23, 8);
        flags(out, patch, new String[]{"compact_chats", "night_schedule"});
        JSONObject colors = MemoPrefs.child(patch, "account_accents"), accents = MemoPrefs.child(out, "account_accents");
        for (var it = colors.keys(); it.hasNext();) {
            String id = it.next(), hex = colors.optString(id);
            if (!id.matches("[1-9][0-9]{0,18}")) continue;
            if (hex.isEmpty()) accents.remove(id);
            else if (Look.color(hex) != 0) accents.put(id, hex);
        }
        out.put("account_accents", accents);
        for (String key : MENU) {
            String choice = patch.optString(key);
            if (choice.equals("shown") || choice.equals("hidden") || choice.equals("more")) out.put(key,choice);
            if (!out.has(key)) out.put(key,key.equals("menu_details") ? "shown" : "more");
        }
        out.put("save_chat_on_delete","always".equals(patch.optString("save_chat_on_delete",out.optString("save_chat_on_delete")))?"always":"ask");
        String light=patch.optString("round_low_light",out.optString("round_low_light"));
        out.put("round_low_light","auto".equals(light)?"auto":"off");
        String words=patch.opt("beacon_words") instanceof String text?text:out.optString("beacon_words");
        out.put("beacon_words",Alerts.words(words));
        if (patch.opt("unanswered_hours") instanceof Integer hours && java.util.Arrays.asList(ChatList.WAITS).contains(hours)) out.put("unanswered_hours",hours);
        if (!out.has("unanswered_hours")) out.put("unanswered_hours",0);
        String swipe=patch.optString("swipe_right");
        if (java.util.Arrays.asList(ChatList.SWIPES).contains(swipe)) out.put("swipe_right",swipe);
        if (!out.has("swipe_right")) out.put("swipe_right","off");
        String channel = patch.optString("channel_button");
        if (channel.equals("hide") || channel.equals("mute") || channel.equals("discussion")) out.put("channel_button",channel);
        if (!out.has("channel_button")) out.put("channel_button","mute");
        String format = patch.optString("show_peer_id");
        if ("off".equals(format) || "telegram".equals(format) || "bot_api".equals(format)) out.put("show_peer_id", format);
        if (!out.has("show_peer_id")) out.put("show_peer_id", "off");
        if (patch.opt("media_limit_mb") instanceof Integer mb && mb >= 0) out.put("media_limit_mb", mb);
        if (!out.has("media_limit_mb")) out.put("media_limit_mb", 2048);
        for (String key : new String[]{"filters", "filter_exclusions", "shadow_ban"}) {
            JSONArray array = patch.optJSONArray(key);
            if (array != null) out.put(key, array);
            else if (!out.has(key)) out.put(key, new JSONArray());
        }
        return out;
    }
}
