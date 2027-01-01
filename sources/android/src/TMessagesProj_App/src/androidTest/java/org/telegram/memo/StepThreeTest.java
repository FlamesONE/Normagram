package org.telegram.memo;

import android.test.AndroidTestCase;
import org.json.*;
import java.io.File;

public class StepThreeTest extends AndroidTestCase {
    public void testNotes() throws Exception {
        File file=File.createTempFile("notes",".db",getContext().getCacheDir());
        var a=new MemoStore.Key(42,-21,7);
        var b=new MemoStore.Key(19,-21,7);
        try{
            try(var store=new MemoStore(file)){
                Notes.write(store,a,"камера",null);
                Notes.write(store,a,null,200L);
                Notes.write(store,b,"другая",null);
                Notes.write(store,a,"встреча",null);
            }
            try(var store=new MemoStore(file)){
                assertEquals("встреча",Notes.text(store.db,a));
                assertEquals("другая",Notes.text(store.db,b));
                Notes.write(store,a,"",null);
                assertEquals(200L,android.database.DatabaseUtils.longForQuery(store.db,"SELECT remind_at FROM message_notes WHERE "+Notes.MATCH,a.args()));
                Notes.write(store,a,null,0L);
                assertEquals(1L,android.database.DatabaseUtils.queryNumEntries(store.db,"message_notes"));
            }
        }finally{android.database.sqlite.SQLiteDatabase.deleteDatabase(file);}
    }
    public void testPresets(){
        var all=PanelSearch.preset(2);
        assertTrue(all.get("save_deleted"));assertTrue(all.get("enabled"));
        for(String key:new String[]{"save_view_once","hide_stories","hide_ads","round_light","confirm_voice"})assertFalse(all.containsKey(key));
        assertTrue(PanelSearch.matches("еЩё","Сведения и ещё"));
        assertTrue(PanelSearch.matches("ИНКОГНИТО",PanelSearch.aliases(org.telegram.messenger.R.string.NormaGhost,"enabled")));
        assertTrue(PanelSearch.matches("кружки",PanelSearch.aliases(org.telegram.messenger.R.string.NormaMediaSection,"round_light")));
        assertFalse(PanelSearch.matches("ужки","кружки"));
    }
    public void testFrameRate(){
        var a=org.telegram.utils.recorder.normagram.RoundProfiles.Profile.A;
        assertTrue(org.telegram.utils.recorder.normagram.RoundRate.wide(a,60));
        assertFalse(org.telegram.utils.recorder.normagram.RoundRate.wide(a,30));
        assertFalse(org.telegram.utils.recorder.normagram.RoundRate.wide(org.telegram.utils.recorder.normagram.RoundProfiles.Profile.B,60));
    }
    public void testMenuMigration() throws Exception{
        var old=new JSONArray("[\"details\",\"msg_repeat\",\"msg_note\",\"msg_remind\",\"msg_more\",\"msg_author\",\"create\",\"ban\",\"msg_mine\"]");
        var prefs=new JSONObject().put("message_menu",old);
        assertEquals("msg_repeat",MenuOrder.saved(prefs).get(0));
        assertEquals("msg_more",MenuOrder.saved(prefs).get(1));
        assertEquals("details",MenuOrder.saved(prefs.put("menu_custom",true)).get(0));
        assertEquals(5,MenuOrder.id("msg_repeat"));
        assertEquals(4,MenuOrder.id("details"));
    }
    public void testOrder() throws Exception {
        var list=MenuOrder.read(new JSONArray("[\"-msg_note\",\"msg_note\",\"spoof\",\"-msg_more\"]"));
        assertEquals("-msg_note",list.get(0));assertEquals("msg_more",list.get(1));assertEquals(MenuOrder.DEFAULT.size(),list.size());
        var root=MemoBackup.merge(new JSONObject(),new JSONObject().put("message_menu",new JSONArray(list)));
        assertTrue(root.getBoolean("voice_resume"));assertTrue(root.getBoolean("voice_autoplay"));assertFalse(root.getBoolean("round_light"));
        assertEquals(list,MenuOrder.read(root.getJSONArray("message_menu")));
    }
}
