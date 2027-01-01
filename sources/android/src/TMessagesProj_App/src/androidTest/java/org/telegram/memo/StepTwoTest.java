package org.telegram.memo;
import org.telegram.tlgen.*;

import android.test.AndroidTestCase;
import org.json.JSONObject;
import org.telegram.tgnet.*;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.messenger.BuildVars;
import java.util.*;

public class StepTwoTest extends AndroidTestCase {
    private JSONObject original;
    private int sent,local;

    protected void setUp() throws Exception {
        super.setUp();
        original=MemoPrefs.data();
        assertEquals(0L,Memo.account(0));
    }

    protected void tearDown() throws Exception {
        if(original!=null) MemoPrefs.save(original);
        super.tearDown();
    }

    private void expect(TLObject req,boolean network) {
        int before=sent,ignored=local;
        ConnectionsManager.dispatch(0,req,response->local++,()->sent++);
        assertEquals(req.getClass().getSimpleName(),before+(network?1:0),sent);
        assertEquals(ignored+(network?0:1),local);
    }

    public void testTransport() throws Exception {
        assertFalse(BuildVars.LOGS_ENABLED);
        var peer=new TLGen_InputPeer_inputPeerUser();
        peer.user_id=7;
        var read=new TLMethod_messages_readHistory();
        read.peer=peer;read.max_id=42;
        var typing=new TLMethod_messages_setTyping();
        typing.peer=peer;
        for(boolean enabled:new boolean[]{true,false}) {
            MemoPrefs.save(new JSONObject().put("ghost",new JSONObject().put("enabled",enabled)));
            expect(read,!enabled);
            expect(typing,!enabled);
            expect(new TLMethod_account_updateStatus(),!enabled);
            for(TLObject req:new TLObject[]{new TLMethod_stories_readStories(),new TLMethod_stories_incrementStoryViews()}) {
                expect(req,false);
                expect(StoryPrivacy.view(req,true),false);
                expect(StoryPrivacy.view(req,false),true);
            }
            var rules=new JSONObject().put("0/7",new JSONObject().put("read",enabled?"always":"never").put("typing",enabled?"always":"never"));
            MemoPrefs.save(new JSONObject(MemoPrefs.data().toString()).put("exclusions",rules));
            expect(read,enabled);
            expect(typing,enabled);
        }
        assertEquals(9,sent);
        assertEquals(13,local);
    }

    public void testUpgradeAndProfiles() throws Exception {
        JSONObject data=MemoBackup.merge(new JSONObject(),new JSONObject("""
                {"ghost":{"ask_before_story":false,"send_silently":true,"show_ghost_status":true},
                 "ghost_per_account":true,"ghost_accounts":{"42":{"enabled":true},"43":{"enabled":false}},
                 "ghost_until":{"42":1},"exclusions":{"42/7":{"read":"never"}}}
                """));
        assertTrue(data.getBoolean("show_ghost_status"));
        assertEquals("ghost",data.getJSONObject("ghost").getString("silent_mode"));
        assertEquals("ask",StoryMode.read(data.getJSONObject("ghost")));
        assertEquals("open",StoryMode.decide(data.getJSONObject("ghost"),true));
        assertEquals("incognito",StoryMode.decide(MemoPrefs.profile(data,42),false));
        assertFalse(MemoPrefs.profile(data,43).getBoolean("enabled"));
        assertEquals(1L,GhostSession.until(data,42));
        assertEquals(0L,GhostSession.until(data,43));
        assertEquals("never",data.getJSONObject("exclusions").getJSONObject("42/7").getString("read"));
    }

    private TLRPC.Document sticker(long id) {
        var doc=new TLRPC.TL_document();
        doc.id=id;doc.dc_id=1;doc.file_reference=new byte[0];doc.mime_type="image/webp";
        return doc;
    }

    public void testShelf() throws Exception {
        long owner=-System.nanoTime();
        try {
            MemoPrefs.save(new JSONObject().put("frequent_stickers",true));
            var shelf=new StickerShelf(0,owner);
            var first=sticker(9001);
            var second=sticker(9002);
            shelf.pin(first,true);
            shelf.pin(second,true);
            shelf.move(1,0);
            shelf.label(first,"С Новым Годом, Ёлка");
            assertTrue(shelf.favorite(second,false,5,5));
            shelf.sent(second,8,1,GhostSession.now());
            shelf.sent(second,8,2,GhostSession.now());
            shelf.sent(first,8,3,GhostSession.now());
            shelf.sent(first,8,3,GhostSession.now());
            shelf.sent(sticker(9003),8,4,GhostSession.now()-31L*86400);
            var opened=new StickerShelf(0,owner);
            assertEquals(first.id,opened.combine(new ArrayList<>(),true).get(0).id);
            assertEquals(first.id,opened.search("ЕЛКА").get(0).id);
            assertTrue(opened.search("").isEmpty());
            assertEquals(second.id,opened.combine(new ArrayList<>(),false).get(0).id);
            assertEquals(2,opened.frequent().size());
            assertEquals(second.id,opened.frequent().get(0).id);
            assertFalse(new StickerShelf(0,owner-1).pinned(first.id));
            opened.label(first,"");
            assertTrue(opened.search("елка").isEmpty());
            opened.pin(first,false);
            assertFalse(opened.pinned(first.id));
            MemoPrefs.save(new JSONObject());
            assertTrue(opened.frequent().isEmpty());
        } finally {getContext().deleteSharedPreferences("norma_stickers_"+owner);}
    }

    public void testRecentLimit() throws Exception {
        var docs=new ArrayList<TLRPC.Document>();
        for(int i=0;i<250;i++) {var d=new TLRPC.TL_document();d.id=i+1;docs.add(d);}
        var history=new StickerHistory(0);
        for(int size:new int[]{30,100,200,0}) {
            MemoPrefs.save(new JSONObject().put("recent_stickers_limit",size));
            var merged=history.merge(docs,docs,List.of());
            assertEquals(250,merged.size());
            assertEquals(size==0?250:size,Math.min(StickerHistory.limit(),merged.size()));
        }
    }
}
