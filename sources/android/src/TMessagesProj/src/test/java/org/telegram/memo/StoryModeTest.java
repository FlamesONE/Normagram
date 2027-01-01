package org.telegram.memo;
import org.telegram.tlgen.*;

import org.json.JSONObject;
import org.telegram.tgnet.tl.TL_stories;

public class StoryModeTest {
    public static void main(String[] args) throws Exception {
        for (boolean previous : new boolean[]{false, true}) {
            JSONObject legacy = new JSONObject().put("ask_before_story", previous);
            JSONObject patch = new JSONObject().put("ghost", legacy).put("ghost_accounts", new JSONObject().put("42", legacy));
            JSONObject result = MemoBackup.merge(new JSONObject(), patch);
            for (JSONObject profile : new JSONObject[]{result.getJSONObject("ghost"), result.getJSONObject("ghost_accounts").getJSONObject("42")}) {
                if (profile.has("ask_before_story") || !"ask".equals(profile.getString("story_view_mode"))) throw new AssertionError();
            }
        }
        for (String value : StoryMode.VALUES) {
            JSONObject patch = new JSONObject().put("ghost", new JSONObject().put("story_view_mode", value));
            JSONObject mode = MemoBackup.merge(new JSONObject(), patch).getJSONObject("ghost");
            if (!StoryMode.decide(mode, false).equals(value) || !StoryMode.decide(mode, true).equals("open")) throw new AssertionError();
            mode.put("enabled", true);
            if (!StoryMode.decide(mode, false).equals("incognito")) throw new AssertionError();
            mode.put("hide_story_views", false);
            if (!StoryMode.decide(mode, false).equals(value)) throw new AssertionError();
        }
        JSONObject old = new JSONObject().put("translucent", false);
        if (!MemoBackup.merge(new JSONObject(), old).getBoolean("translucent")) throw new AssertionError();
        JSONObject explicit = MemoBackup.merge(new JSONObject(), old.put("translucent_explicit", true));
        if (MemoBackup.merge(explicit, new JSONObject()).getBoolean("translucent")) throw new AssertionError();
        var read = new TLMethod_stories_readStories();
        var increment = new TLMethod_stories_incrementStoryViews();
        if (StoryPrivacy.decision(read)!=null || StoryPrivacy.decision(increment)!=null) throw new AssertionError();
        if (!StoryPrivacy.decision(StoryPrivacy.view(read,true)) || StoryPrivacy.decision(StoryPrivacy.view(increment,false))) throw new AssertionError();
        System.out.println("PASS legacy settings, account overrides, 3 viewing modes, own stories, ghost override, both view requests, opacity");
    }
}
