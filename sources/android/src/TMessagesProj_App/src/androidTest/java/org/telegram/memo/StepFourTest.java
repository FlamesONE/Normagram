package org.telegram.memo;
import org.telegram.tlgen.*;

import android.test.AndroidTestCase;
import org.json.*;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;

public class StepFourTest extends AndroidTestCase {
    public void testMessageSeconds() throws Exception {
        JSONObject before = MemoPrefs.data();
        try {
            MemoPrefs.save(new JSONObject(before.toString()).put("show_seconds", true));
            assertFalse(ChatOptions.time(1700000000).equals(ChatOptions.time(1700000001)));
            MemoPrefs.save(new JSONObject(before.toString()).put("show_seconds", false));
            assertEquals(ChatOptions.time(1700000000), ChatOptions.time(1700000001));
        } finally {
            MemoPrefs.save(before);
        }
    }

    public void testBeacon() {
        assertEquals("Лёша",Alerts.beacon("эй, леша! ты где","город, Лёша"));
        assertNull(Alerts.beacon("алешандра","Леша"));
        assertEquals("C++",Alerts.beacon("ищу C++ разработчика","C++"));
        assertEquals("код",Alerts.beacon("кодекс и код","код"));
        assertNull(Alerts.beacon("текст"," , ,"));
        assertEquals(1024,Alerts.words(" "+"а".repeat(3000)).length());
    }

    public void testPhrase() {
        assertEquals("a.b (c)",Rules.phrase(Rules.quote("a.b (c)")));
        assertNull(Rules.phrase("a.b"));
        assertNull(Rules.phrase("\\d+"));
    }

    public void testCheck() {
        assertNull(Rules.check("(реклама|промокод)\\s+дня"));
        assertNull(Rules.check("[)(]"));
        problem("ab(c",R.string.NormaRuleOpen,3);
        problem("ab)",R.string.NormaRuleExtra,3);
        problem("a[b",R.string.NormaRuleOpen,2);
        problem("ab\\",R.string.NormaRuleSlash,3);
        assertEquals(R.string.NormaRuleRepeat,Rules.check("*a").label());
    }

    private static void problem(String pattern,int label,int at) {
        var found=Rules.check(pattern);
        assertEquals(label,found.label());
        assertEquals(at,found.at());
    }

    private static JSONObject rule(long id,String pattern) throws JSONException {
        return new JSONObject().put("id",id).put("pattern",pattern).put("peer",0);
    }

    public void testMerge() throws Exception {
        var mine=new JSONObject().put("filters",new JSONArray().put(rule(1,"спам"))).put("shadow_ban",new JSONArray().put(7));
        var theirs=new JSONObject().put("filters",new JSONArray().put(rule(1,"реклама")).put(rule(2,"спам")).put(rule(3,"(")))
                .put("filter_exclusions",new JSONArray().put(new JSONObject().put("filter_id",1).put("peer",50)))
                .put("shadow_ban",new JSONArray().put(7).put(8));
        var result=Rules.merge(mine,theirs);
        assertEquals(2,result.added());
        assertEquals(2,result.same());
        assertEquals(1,result.broken());
        long id=result.patch().getJSONArray("filters").getJSONObject(1).getLong("id");
        assertTrue(id!=1);
        assertEquals(id,result.patch().getJSONArray("filter_exclusions").getJSONObject(0).getLong("filter_id"));
        assertEquals(1,mine.getJSONArray("filters").length());
    }

    public void testSettings() throws Exception {
        var empty=MemoBackup.merge(new JSONObject(),new JSONObject());
        assertEquals("off",empty.getString("swipe_right"));
        assertEquals(0,empty.getInt("unanswered_hours"));
        for (String key:new String[]{"filter_show","keep_deleted_notification","beacon_muted"}) assertFalse(empty.getBoolean(key));
        var patch=new JSONObject().put("swipe_right","archive").put("unanswered_hours",24).put("beacon_words"," имя ")
                .put("filter_show",true).put("keep_deleted_notification",true).put("beacon_muted",true);
        var kept=MemoBackup.merge(MemoBackup.merge(empty,patch),new JSONObject());
        assertEquals("archive",kept.getString("swipe_right"));
        assertEquals(24,kept.getInt("unanswered_hours"));
        assertEquals("имя",kept.getString("beacon_words"));
        assertTrue(kept.getBoolean("filter_show") && kept.getBoolean("keep_deleted_notification") && kept.getBoolean("beacon_muted"));
        var bad=MemoBackup.merge(kept,new JSONObject().put("swipe_right","x").put("unanswered_hours",5).put("beacon_words",3));
        assertEquals(kept.toString(),bad.toString());
    }

    public void testWaiting() {
        var user=new TLGen_User_user();
        user.id=46;
        var message=new TLRPC.TL_message();
        message.id=5;
        message.date=1000;
        assertTrue(ChatList.waits(user,message,1000+3600,1));
        assertFalse(ChatList.waits(user,message,1000+3599,1));
        assertFalse(ChatList.waits(user,message,1000000,0));
        message.out=true;
        assertFalse(ChatList.waits(user,message,1000000,1));
        message.out=false;
        user.bot=true;
        assertFalse(ChatList.waits(user,message,1000000,1));
    }

    public void testLock() {
        ChatLock.set(0,-77,true);
        assertFalse(ChatLock.closed(0,-77));
        ChatLock.relock();
        try {
            assertTrue(ChatLock.locked(0,-77));
            assertTrue(ChatLock.closed(0,-77));
            assertFalse(ChatLock.closed(0,-78));
            assertTrue(ChatLock.except(Memo.account(0)).contains("-77"));
        } finally {ChatLock.set(0,-77,false);}
        assertFalse(ChatLock.locked(0,-77));
    }

    public void testNote() {
        PeerNote.save(0,46,"любит чай");
        assertEquals("любит чай",PeerNote.text(0,46));
        PeerNote.save(0,46,"");
        assertEquals("",PeerNote.text(0,46));
    }

    public void testAlertText() {
        String shown=Alerts.text(0,-5,2,1,0,"было",true);
        assertTrue(shown.contains("было"));
        assertFalse(Alerts.text(0,-5,2,1,0,"было",false).contains("было"));
        assertFalse(Alerts.text(0,-5,5,1,0,"секрет",false).contains("секрет"));
        assertTrue(Alerts.text(0,-5,1,3,0,"x",true).contains("3"));
    }
}
