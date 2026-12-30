package org.telegram.memo;

import org.json.JSONObject;

public class MemoBackupTest {
    public static void main(String[] args) throws Exception {
        JSONObject base = new JSONObject("{\"save_deleted\":false,\"ghost\":{\"hide_read\":false},\"show_peer_id\":\"bot_api\"}");
        JSONObject result = MemoBackup.merge(base, new JSONObject("""
                {"future_setting":1,"save_media":false,"save_deleted":"bad","ghost":{"enabled":true},
                 "ghost_accounts":{"42":{"send_silently":true}},"show_peer_id":"invalid","shadow_ban":[-1000000000034]}
                """));
        if (result.getBoolean("save_deleted") || result.getBoolean("save_media") || result.has("future_setting")
                || !result.getString("show_peer_id").equals("bot_api") || !result.getJSONObject("ghost").getBoolean("enabled")
                || result.getJSONObject("ghost").getBoolean("hide_read") || !result.getJSONObject("ghost").getString("story_view_mode").equals("ask")
                || !result.getJSONObject("ghost_accounts").getJSONObject("42").getString("silent_mode").equals("ghost")
                || result.getJSONArray("shadow_ban").getLong(0) != -1000000000034L) throw new AssertionError();
        JSONObject profile = result.getJSONObject("ghost");
        profile.put("exclusions", new JSONObject().put("-42", new JSONObject().put("read","never").put("typing","always")));
        JSONObject copy = MemoBackup.merge(new JSONObject(), new JSONObject(result.toString())).getJSONObject("ghost");
        if (!MemoBackup.hidden(copy,-42,"read") || MemoBackup.hidden(copy,-42,"typing") || MemoBackup.hidden(copy,42,"read")
                || !MemoBackup.hidden(copy,42,"typing") || result.getJSONObject("ghost_accounts").getJSONObject("42").has("send_silently")) throw new AssertionError();
        System.out.println("PASS ghost exceptions, legacy silent mode, export and import");
        System.out.println("PASS partial desktop JSON, defaults, account overrides, unknown and invalid keys, signed peer");
    }
}
