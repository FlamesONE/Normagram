package org.telegram.memo;
import org.telegram.tlgen.*;

import android.test.AndroidTestCase;
import android.database.sqlite.*;
import java.io.*;
import org.telegram.tgnet.TLRPC;
import java.util.*;
import org.json.*;
import static org.telegram.memo.CopyScan.*;

public class CopyTest extends AndroidTestCase {
    File path;
    MemoStore store;
    CopyScan scan;
    int sent;
    protected void setUp() throws Exception {
        path=File.createTempFile("copy-test",".db",getContext().getCacheDir());
        reopen();
    }
    void reopen() {
        store=new MemoStore(path);
        scan=new CopyScan(store.db,path.getParentFile(),44,-1000000000088L);
        scan.start("forum","all",false,true);
    }
    protected void tearDown(){store.close();SQLiteDatabase.deleteDatabase(path);}
    class Server implements Source {
        int top=5,heads,first=-1;
        boolean stream,arrival,removed,estimate,missing,full,kill;
        public Page fetch(int offset) throws Exception {
            if(first<0)first=offset;
            if(offset==0)heads++;
            if(offset==0 && (stream || arrival && heads==3))top++;
            if(offset!=0 && kill) throw new Error("lost process");
            List<Item> items=new ArrayList<>();
            for(int i=offset==0?top:offset-1;i>0 && items.size()<2;i--) {
                if(removed && heads>=2 && i==4)continue;
                items.add(new Item(i,100+i,new JSONObject().put("topic","123").put("text","test").put("missing",missing)));
            }
            return new Page(top+(estimate?1:0)-(removed && heads>=2?1:0),items);
        }
        public void prepare(Item item) throws Exception {
            if(full)throw new SQLiteFullException();
        }
    }
    String run(Server s) throws Exception {
        return scan.run(s,()->{
            var request=new TLMethod_messages_deleteHistory();
            request.peer=new TLGen_InputPeer_inputPeerUser();
            request.peer.user_id=88;
            org.telegram.tgnet.ConnectionsManager.dispatch(0,request,response->fail(),()->sent++);
        });
    }
    public void testForumAndUpdate() throws Exception {
        assertEquals("ready",run(new Server()));assertEquals(1,sent);
        assertEquals("123",scan.get(3).getString("topic"));
        scan.start("forum","all",false,true);
        Server s=new Server();s.arrival=true;
        assertEquals("ready",run(s));assertEquals(6,scan.scalar("count(*)"));assertEquals(2,sent);
    }
    public void testRemoved() throws Exception {
        Server s=new Server();s.removed=true;
        assertEquals("ready",run(s));assertTrue(scan.get(4).getBoolean("deleted"));assertEquals(1,sent);
    }
    public void testContinuous() throws Exception {
        Server s=new Server();s.stream=true;assertEquals("paused",run(s));assertEquals(0,sent);
    }
    public void testEstimate() throws Exception {
        Server s=new Server();s.estimate=true;assertEquals("partial",run(s));assertEquals(0,sent);
    }
    public void testMissing() throws Exception {
        Server s=new Server();s.missing=true;assertEquals("missing",run(s));assertEquals(0,sent);
    }
    public void testDiskFull() throws Exception {
        Server s=new Server();s.full=true;try {run(s);fail();}catch(SQLiteFullException ok){}assertEquals(0,sent);
    }
    public void testRestart() throws Exception {
        Server s=new Server();s.kill=true;
        try {run(s);fail();}catch(Error e){assertEquals("lost process",e.getMessage());}
        store.close();reopen();assertEquals(4,scan.cursor);
        Server next=new Server();assertEquals("ready",scan.run(next,()->{}));
        assertEquals(4,next.first);assertEquals(5,scan.scalar("count(*)"));assertEquals(0,sent);
    }
    public void testEmpty() throws Exception {
        Server s=new Server();s.top=0;assertEquals("ready",run(s));assertEquals(1,sent);
    }
    public void testMigrated() throws Exception {
        var older=new CopyScan(store.db,path.getParentFile(),44,-7);
        older.start("old","all",false,true);
        assertEquals("ready",run(new Server(){
            public void local() throws Exception {scan.requirePrevious(older.run(new Server(),()->{}));}
        }));
        assertEquals(5,scan.scalar("count(*)"));assertEquals(5,older.scalar("count(*)"));
        assertEquals(1,scan.scalar("min(mid)"));assertEquals(1,sent);
        try {
            run(new Server(){public void local() throws Exception {scan.requirePrevious("missing");}});
            fail();
        } catch(IOException expected){}
        assertEquals(1,sent);
    }
    public void testSlowProgress() {
        var timer=new CopyHistory.Progress(0);
        for(int i=1;i<20;i++)assertFalse(timer.stalled(50000L*i,1024L*i));
        assertFalse(timer.stalled(1000000,19456));assertTrue(timer.stalled(1010000,19456));
    }
    public void testBackoff() throws Exception {
        assertEquals(1000L,CopyHistory.delay(-1,null,0));assertEquals(4000L,CopyHistory.delay(500,"TIMEOUT",2));
        assertEquals(95000L,CopyHistory.delay(420,"FLOOD_PREMIUM_WAIT_95",3));
        assertEquals(42000L,CopyHistory.delay(420,"FLOOD_WAIT_42",0));
        try {CopyHistory.delay(403,"FORBIDDEN",0);fail();} catch(IOException ok){}
    }
    public void testLight() throws Exception {
        var m=new org.telegram.tgnet.TLRPC.TL_message();
        m.media=new org.telegram.tgnet.TLRPC.TL_messageMediaDocument();
        var doc=new org.telegram.tgnet.TLRPC.TL_document();m.media.document=doc;
        doc.mime_type="image/webp";doc.attributes.add(new org.telegram.tgnet.TLRPC.TL_documentAttributeSticker());
        assertEquals("sticker",CopyHistory.kind(m));assertTrue(CopyHistory.include("light",CopyHistory.kind(m)));
        doc.attributes.clear();doc.mime_type="video/mp4";
        var attr=new org.telegram.tgnet.TLRPC.TL_documentAttributeVideo();attr.round_message=true;attr.w=attr.h=320;doc.attributes.add(attr);
        assertEquals("round",CopyHistory.kind(m));assertTrue(CopyHistory.include("light","round"));
        assertFalse(CopyHistory.include("light","file"));assertFalse(CopyHistory.include("light","video"));
    }
    public void testZip() throws Exception {
        scan.folder.mkdirs();
        File f=scan.file("safe.mp4");
        try {
            try(var out=new FileOutputStream(f)){out.write(123);}
            scan.put(new Item(7,1,new JSONObject().put("text","<script>").put("file",f.getName()).put("native","private").put("native_layer",232)));
            var buffer=new ByteArrayOutputStream();CopyExport.write(scan,"<preview>",buffer,true);
            try(var in=new java.util.zip.ZipInputStream(new ByteArrayInputStream(buffer.toByteArray()))){
                assertEquals("index.html",in.getNextEntry().getName());
                var html=new String(in.readAllBytes(),"UTF-8");
                assertTrue(html.contains("&lt;script&gt;"));assertTrue(html.contains("files/safe.mp4"));
                assertEquals("files/safe.mp4",in.getNextEntry().getName());assertEquals(123,in.read());
            }
            buffer.reset();CopyExport.write(scan,"title",buffer,false);assertFalse(buffer.toString("UTF-8").contains("native"));
        }finally{f.delete();scan.folder.delete();}
    }
    public void testNative() throws Exception {
        var m=new org.telegram.tgnet.TLRPC.TL_message();m.id=9;m.message="local";m.peer_id=CopyMessages.peer(2);
        var b=new JSONObject().put("text","portable").put("native_layer",org.telegram.tgnet.TLRPC.LAYER)
                .put("native",android.util.Base64.encodeToString(EditContent.snapshot(m),android.util.Base64.NO_WRAP));
        assertEquals("local",CopyMessages.decode(b,44,false).message);
        assertEquals("portable",CopyMessages.decode(b,44,true).message);
        assertEquals("portable",CopyMessages.decode(b.put("native_layer",99999),44,false).message);
    }
    public void testProtection() throws Exception {
        scan.start("private","all",true,false);
        assertEquals("text",scan.mode);assertTrue(scan.restricted);
        assertFalse(ChatCopy.eligible(org.telegram.messenger.DialogObject.makeEncryptedDialogId(9)));
        try {scan.file("../bad");fail();}catch(IOException ok){}
    }
    public void testArrivalDuringReadback() throws Exception {
        Server server=new Server() {
            public Page fetch(int offset) throws Exception {
                if(offset==0 && heads==3)top++;
                return super.fetch(offset);
            }
        };
        assertEquals("ready",run(server));assertEquals(6,scan.scalar("count(*)"));assertEquals(1,sent);
    }
    public void testStopAndResume() throws Exception {
        try {
            run(new Server(){
                public Page fetch(int offset) throws Exception {
                    if(offset!=0)throw new InterruptedIOException();
                    return super.fetch(offset);
                }
            });
            fail();
        } catch(InterruptedIOException ok) {}
        assertEquals(0,sent);store.close();reopen();
        Server server=new Server();
        assertEquals("ready",scan.run(server,()->{}));assertEquals(4,server.first);assertEquals(0,sent);
    }
    public void testCorruptFile() throws Exception {
        assertEquals("missing",run(new Server(){
            public void prepare(Item item) throws Exception {item.body().put("file","absent.jpg");}
        }));
        assertEquals(0,sent);
    }
    public void testV6() throws Exception {
        store.close();SQLiteDatabase.deleteDatabase(path);
        try(var db=SQLiteDatabase.openOrCreateDatabase(path,(SQLiteDatabase.CursorFactory)null)) {
            createSix(db);
            db.execSQL("INSERT INTO deleted(account,dialog,mid,data,body) VALUES(44,7,1,x'01','before')");
            db.execSQL("INSERT INTO edits VALUES(44,7,1,5,'edit')");
        }
        reopen();assertEquals(10,store.db.getVersion());
        assertEquals("before",store.page(44,7,0,1,1).get(0).text());
        assertEquals("edit",store.versions(new MemoStore.Key(44,7,1)).get(0).text());
    }
    public void testCommentsAfterRestartAndRemoval() throws Exception {
        var first = new MemoStore.Key(44, 7, 1);
        var other = new MemoStore.Key(45, 7, 1);
        for (long account : new long[]{44, 45}) {
            store.db.execSQL("INSERT INTO post_comments VALUES(?,7,1,-55,2,100,'Alice','test',0)", new Object[]{account});
        }
        store.close();
        reopen();
        assertTrue(PostComments.has(store, first));
        store.remove(first);
        assertFalse(PostComments.has(store, first));
        assertTrue(PostComments.has(store, other));
    }

    void createSix(SQLiteDatabase db) {
            if (db.getVersion() == 0) {
                db.execSQL("CREATE TABLE deleted(account INTEGER,dialog INTEGER,mid INTEGER,topic INTEGER,date INTEGER," +
                        "layer INTEGER,data BLOB NOT NULL,body TEXT,sender INTEGER,media TEXT,PRIMARY KEY(account,dialog,mid))");
                db.execSQL("CREATE INDEX by_topic ON deleted(account,dialog,topic,mid)");
                db.execSQL("CREATE TABLE edits(account INTEGER,dialog INTEGER,mid INTEGER,date INTEGER,body TEXT NOT NULL," +
                        "PRIMARY KEY(account,dialog,mid,date,body))");
            }
            if (db.getVersion() < 2) {
                db.execSQL("ALTER TABLE deleted ADD COLUMN deletedAt INTEGER");
                db.execSQL("ALTER TABLE deleted ADD COLUMN deletedHow TEXT");
                db.execSQL("ALTER TABLE deleted ADD COLUMN deletedAfter INTEGER");
                db.execSQL("ALTER TABLE deleted ADD COLUMN deletedByMe INTEGER");
                db.execSQL("ALTER TABLE deleted ADD COLUMN readState INTEGER");
                db.execSQL("CREATE TABLE observed(account INTEGER,dialog INTEGER,mid INTEGER,seen INTEGER NOT NULL," +
                        "PRIMARY KEY(account,dialog,mid))");
            }
            if (db.getVersion()<3) db.execSQL("CREATE TABLE edit_versions(account INTEGER,dialog INTEGER,mid INTEGER,date INTEGER,body TEXT NOT NULL," +
                    "entities BLOB NOT NULL,attachment TEXT NOT NULL,filename TEXT,data BLOB NOT NULL," +
                    "UNIQUE(account,dialog,mid,date,body,entities,attachment))");
            if (db.getVersion()<4) {
                db.execSQL("ALTER TABLE deleted ADD COLUMN protected INTEGER DEFAULT 1");
                db.execSQL("ALTER TABLE edit_versions ADD COLUMN protected INTEGER DEFAULT 1");
                db.execSQL("ALTER TABLE edit_versions ADD COLUMN sent INTEGER");
                db.execSQL("ALTER TABLE edit_versions ADD COLUMN sender INTEGER");
                db.execSQL("ALTER TABLE edit_versions ADD COLUMN media TEXT");
                db.execSQL("CREATE INDEX deletion_time ON deleted(account,deletedAt DESC,dialog,mid DESC)");
                db.execSQL("CREATE INDEX sent_time ON deleted(account,date DESC,dialog,mid DESC)");
            }
            if (db.getVersion()<5) {
                db.execSQL("ALTER TABLE deleted ADD COLUMN actor INTEGER");
                db.execSQL("CREATE TABLE viewed(account INTEGER,dialog INTEGER,mid INTEGER,date INTEGER,data BLOB NOT NULL,expired INTEGER,PRIMARY KEY(account,dialog,mid))");
            }
            db.execSQL("ALTER TABLE deleted ADD COLUMN searchable TEXT");
            db.execSQL("CREATE INDEX chat_search ON deleted(account,dialog,date DESC,mid DESC)");
            db.execSQL("CREATE INDEX pending_search ON deleted(account) WHERE searchable IS NULL");
            db.setVersion(6);
    }
    static JSONObject sample(int type) throws Exception {
        TLRPC.TL_message m=new TLRPC.TL_message();
        m.flags=512;m.id=1;m.message="";m.peer_id=CopyMessages.peer(46);
        switch(type){
            case 0:
                m.media=new TLRPC.TL_messageMediaGeo();
                m.media.geo=new TLGen_GeoPoint_geoPoint();m.media.geo.lat=43.23;m.media.geo._long=76.95;break;
            case 1:
                m.media=new TLRPC.TL_messageMediaContact();m.media.first_name="Анна";m.media.last_name="Иванова";
                m.media.phone_number="15550100000";m.media.vcard="";break;
            case 2:
                var p=new TLRPC.TL_messageMediaPoll();p.poll=new TLGen_Poll_poll();p.poll.id=99;
                p.poll.question.text="Когда встречаемся?";
                for(String name:new String[]{"В субботу","В воскресенье"}){
                    var a=new TLRPC.TL_pollAnswer();a.text=new TLRPC.TL_textWithEntities();a.text.text=name;
                    a.option=new byte[]{(byte)p.poll.answers.size()};p.poll.answers.add(a);
                }
                p.results=new TLGen_PollResults_pollResults();m.media=p;break;
            default:
                var page=new TLGen_WebPage_webPage();page.flags=14;page.url="https://example.org";page.display_url="example.org";
                page.site_name="Путешествия";page.title="Горные озёра";page.description="Маршруты выходного дня";
                m.message=page.url;m.media=new TLRPC.TL_messageMediaWebPage();m.media.webpage=page;
        }
        return new JSONObject().put("name","Анна").put("author","46").put("native_layer",TLRPC.LAYER)
                .put("native",android.util.Base64.encodeToString(EditContent.snapshot(m),android.util.Base64.NO_WRAP));
    }

    TLRPC.MessageMedia restored(int i) throws Exception {
        scan.restricted=false;
        return CopyMessages.restore(scan,0,1,1700000000,sample(i),false).messageOwner.media;
    }
    public void testGeo() throws Exception {assertEquals(43.23,restored(0).geo.lat,.0001);}
    public void testContact() throws Exception {assertEquals("Анна",restored(1).first_name);}
    public void testPoll() throws Exception {
        var p=(TLRPC.TL_messageMediaPoll)restored(2);
        assertTrue(p.poll.closed);assertEquals(2,p.poll.answers.size());
    }
    public void testWeb() throws Exception {assertEquals("Горные озёра",restored(3).webpage.title);}
}
