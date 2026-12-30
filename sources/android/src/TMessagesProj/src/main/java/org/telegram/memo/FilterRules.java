package org.telegram.memo;

import com.google.re2j.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

final class FilterRules {
    private record Rule(long scope, Set<Long> excluded, Pattern pattern, boolean reversed) {}
    private final ArrayList<Rule> rules = new ArrayList<>();
    private final Set<Long> banned = new HashSet<>();
    final boolean blocked;

    static long peer(long id, boolean channel) {
        return channel && id < 0 ? -1000000000000L + id : id;
    }

    static Pattern compile(String source, boolean insensitive) {
        if (source.isEmpty() || source.length() > 1024) throw new IllegalArgumentException();
        return Pattern.compile(source, insensitive ? Pattern.CASE_INSENSITIVE : 0);
    }

    FilterRules(JSONObject data) {
        boolean active = data.optBoolean("filters_enabled", true) && data.optBoolean("filters_in_chats", true);
        blocked = active && data.optBoolean("hide_blocked");
        if (!active) return;
        JSONArray hidden = data.optJSONArray("shadow_ban");
        for (int i = 0; hidden != null && i < hidden.length(); i++) {
            long id = hidden.optLong(i);
            if (id != 0) banned.add(id);
        }
        HashMap<Long, Set<Long>> exclusions = new HashMap<>();
        JSONArray exceptions = data.optJSONArray("filter_exclusions");
        for (int i = 0; exceptions != null && i < exceptions.length(); i++) {
            JSONObject e = exceptions.optJSONObject(i);
            if (e != null) exclusions.computeIfAbsent(e.optLong("filter_id"), key -> new HashSet<>()).add(e.optLong("peer"));
        }
        JSONArray filters = data.optJSONArray("filters");
        for (int i = 0; filters != null && i < filters.length(); i++) {
            JSONObject f = filters.optJSONObject(i);
            if (f == null || !f.optBoolean("enabled", true) || f.optLong("id") == 0) continue;
            try {
                Pattern pattern = compile(f.optString("pattern"), f.optBoolean("ignore_case"));
                rules.add(new Rule(f.optLong("peer"), exclusions.getOrDefault(f.optLong("id"), Set.of()), pattern, f.optBoolean("reversed")));
            } catch (IllegalArgumentException | com.google.re2j.PatternSyntaxException ignored) {
                // Unsupported desktop expressions must not turn an inverse rule into a blanket ban.
            }
        }
    }

    boolean active() { return blocked || !banned.isEmpty() || !rules.isEmpty(); }

    boolean hide(long chat, long author, String text) {
        if (banned.contains(author)) return true;
        for (Rule rule : rules) {
            if (rule.scope != 0 && rule.scope != chat || rule.excluded.contains(chat)) continue;
            if (rule.pattern.matcher(text == null ? "" : text).find() != rule.reversed) return true;
        }
        return false;
    }
}
