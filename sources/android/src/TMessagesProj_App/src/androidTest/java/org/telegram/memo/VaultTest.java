package org.telegram.memo;
import org.telegram.tlgen.*;

import android.test.InstrumentationTestCase;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import java.io.*;
import java.util.Arrays;

/** mac.normagram is written by the macOS code: two archived messages, an edit, a note, a locked chat and a saved chat. */
public class VaultTest extends InstrumentationTestCase {
    private static final long OWNER=777,GROUP=-1234567890L;
    private static final long CLOSED=-4242;
    private static final MacFormat.Peers PEERS=new MacFormat.Peers(){
        public boolean channel(long dialog) {return dialog==GROUP;}
        public String name(long owner,long dialog) {return "n"+dialog;}
        public boolean restricted(long owner,long dialog) {return dialog==CLOSED;}
    };
    private File root,stage;
    private MemoStore store;

    @Override protected void setUp() throws Exception {
        super.setUp();
        place(new File(getInstrumentation().getTargetContext().getCacheDir(),"vault-"+System.nanoTime()));
    }

    private void place(File folder) {
        root=folder;
        stage=new File(root,"stage");
        assertTrue(stage.mkdirs());
        store=new MemoStore(new File(root,"memo.db"));
        forget();
    }

    @Override protected void tearDown() throws Exception {
        store.close();
        forget();
        super.tearDown();
    }

    private static void forget() {
        ChatLock.local().edit().remove("note/777/42").remove("lock/777/42").commit();
        ChatLock.reread();
    }

    private Vault vault() {return new Vault(store,root,()->{});}

    private File mac() throws Exception {
        File file=new File(root,"mac.db");
        try (var in=getInstrumentation().getContext().getAssets().open("mac.normagram");var out=new FileOutputStream(file)) {
            Crypt.open(in,out,"Пароль 1",()->{});
        }
        return file;
    }

    public void testMac() throws Exception {
        var plan=vault().inspect(mac());
        assertEquals(new Vault.Summary(7,0,3),plan.summary());
        assertTrue(store.page(OWNER,42,0,1,100).isEmpty());
        assertEquals(plan.summary(),vault().merge(plan,stage));
        assertEquals(new Vault.Summary(0,7,0),vault().inspect(mac()).summary());

        var row=store.page(OWNER,42,0,1,100).get(0);
        var m=MemoSnapshot.decode(row.data(),OWNER);
        assertEquals("Привет, мир",m.message);
        assertEquals(1700000000,m.date);
        assertEquals(42,MessageObject.getFromChatId(m));
        assertEquals(9,m.reply_to.reply_to_msg_id);
        assertEquals("Когда?",m.replyMessage.message);
        assertTrue(m.entities.get(0) instanceof TLRPC.TL_messageEntityBold);
        assertEquals("https://example.com",m.entities.get(1).url);
        assertEquals(2,m.reactions.results.get(0).count);
        assertEquals("live",row.deletion().deletedHow());
        assertEquals(1700000100,row.deletion().deletedAt());
        assertEquals(Integer.valueOf(1),row.deletion().readState());

        var photo=store.page(OWNER,GROUP,3,1,100).get(0);
        assertEquals(5555555555L,MessageObject.getPhoto(MemoSnapshot.decode(photo.data(),OWNER)).id);
        assertEquals(4,MemoMedia.file(root,photo.key()).length());
        var edit=store.versions(row.key()).get(0);
        assertEquals("d66",edit.attachment());
        assertEquals("a.mp4",edit.filename());
        assertEquals(12.5,MessageObject.getDocument(MemoSnapshot.decode(edit.data(),OWNER)).attributes.get(0).duration);
        assertEquals(3,MemoMedia.version(root,row.key(),"d66",false).length());

        var chat=PeerNote.all().get("777/42");
        assertEquals("Сестра",chat.text());
        assertTrue(chat.locked());
        var copy=new CopyScan(store.db,root,OWNER,-1001234567890L);
        assertEquals("photo",copy.get(11).getString("media"));
        assertEquals(800,copy.get(11).getInt("width"));
        assertTrue(copy.file(copy.get(11).getString("file")).isFile());
    }

    public void testBothWays() throws Exception {
        vault().merge(vault().inspect(mac()),stage);
        var full=new TLRPC.TL_message();
        full.id=50;
        full.message="жирный";
        full.date=1700000500;
        full.flags=256;
        full.peer_id=new TLGen_Peer_peerUser();
        full.peer_id.user_id=42;
        full.from_id=full.peer_id;
        var key=new MemoStore.Key(OWNER,42,50);
        store.save(new MemoStore.Entry(key,0,full.date,TLRPC.LAYER,EditContent.snapshot(full),full.message,42,""),DeletionEvent.live(1700000600,true),0,0);
        full.message="тонкий";
        store.snapshot(key,1700000500,"тонкий",new byte[0],"","",EditContent.snapshot(full),full.date,42,"",false);
        File out=new File(root,"android.db");
        vault().create(out,true,true,PEERS,owner->0);
        File shared=new File(getInstrumentation().getTargetContext().getExternalFilesDir(null),"android.normagram");
        try (var in=new FileInputStream(out);var file=new FileOutputStream(shared)) {Crypt.seal(in,file,"Пароль 1",()->{});}
        assertEquals(new Vault.Summary(0,9,0),vault().inspect(out).summary());

        store.close();
        place(new File(root,"second"));
        assertEquals(new Vault.Summary(9,0,3),vault().merge(vault().inspect(out),stage));
        assertEquals("жирный",MemoSnapshot.decode(store.page(OWNER,42,0,50,50).get(0).data(),OWNER).message);
        assertTrue(store.page(OWNER,42,0,50,50).get(0).deletion().own());
        File again=new File(root,"again.db");
        vault().create(again,true,true,PEERS,owner->0);
        assertEquals(new Vault.Summary(0,9,0),vault().inspect(again).summary());
    }

    public void testGuards() throws Exception {
        var key=new MemoStore.Key(OWNER,42,60);
        File media=MemoMedia.file(root,key);
        assertTrue(media.getParentFile().isDirectory() || media.getParentFile().mkdirs());
        try (var out=new FileOutputStream(media)) {out.write(7);}
        store.save(new MemoStore.Entry(key,0,1700000500,TLRPC.LAYER,new byte[]{1,2,3,4},"закрыто",42,"photo"),DeletionEvent.live(1700000600,false),0,0,true);
        var closedChat=new MemoStore.Key(OWNER,CLOSED,62);
        File shared=MemoMedia.file(root,closedChat);
        assertTrue(shared.getParentFile().isDirectory() || shared.getParentFile().mkdirs());
        try (var out=new FileOutputStream(shared)) {out.write(8);}
        store.save(new MemoStore.Entry(closedChat,0,1700000500,TLRPC.LAYER,new byte[]{1,2,3,4},"группа без копирования",42,"photo"),DeletionEvent.live(1700000600,false),0,0,false);
        store.db.execSQL("INSERT INTO edits(account,dialog,mid,date,body) VALUES(?,42,61,1700000500,'старая правка')",new Object[]{OWNER});
        File open=new File(root,"open.db"),closed=new File(root,"closed.db");
        vault().create(open,true,false,PEERS,owner->0);
        vault().create(closed,true,true,PEERS,owner->0);
        assertTrue(media.delete() && shared.delete());
        assertEquals(0,vault().inspect(open).summary().files());
        assertEquals(2,vault().inspect(closed).summary().files());

        ChatLock.local().edit().putBoolean("lock/777/42",true).commit();
        File locked=new File(root,"locked.db");
        vault().create(locked,false,false,PEERS,owner->0);
        ChatLock.local().edit().remove("lock/777/42").putString("note/777/42","своя заметка").commit();
        vault().merge(vault().inspect(locked),stage);
        assertEquals(new PeerNote.Local("своя заметка",true),PeerNote.all().get("777/42"));

        store.close();
        place(new File(root,"guard"));
        vault().merge(vault().inspect(open),stage);
        assertTrue(store.restricted(key));
        assertTrue(store.restricted(new MemoStore.Key(OWNER,42,61)));
    }

    public void testRefusals() throws Exception {
        byte[] sealed;
        try (var in=getInstrumentation().getContext().getAssets().open("mac.normagram")) {
            sealed=new byte[in.available()];
            Crypt.fill(in,sealed,0);
        }
        var sink=new ByteArrayOutputStream();
        try {Crypt.open(new ByteArrayInputStream(sealed),sink,"пароль 1",()->{});fail();} catch (Crypt.WrongPassword expected) {}
        sealed[sealed.length/2]^=1;
        try {Crypt.open(new ByteArrayInputStream(sealed),sink,"Пароль 1",()->{});fail();} catch (Crypt.WrongPassword expected) {}
        try {Crypt.open(new ByteArrayInputStream(Arrays.copyOf(sealed,40)),sink,"Пароль 1",()->{});fail();} catch (EOFException expected) {}

        File broken=mac();
        try (var db=android.database.sqlite.SQLiteDatabase.openDatabase(broken.getPath(),null,0)) {
            db.execSQL("CREATE TRIGGER t AFTER INSERT ON edits BEGIN DELETE FROM edits; END");
        }
        refused(broken);
        File junk=new File(root,"junk");
        try (var out=new FileOutputStream(junk)) {out.write(new byte[5000]);}
        refused(junk);
        assertTrue(junk.exists());
    }

    private void refused(File file) {
        try {vault().inspect(file);}
        catch (Exception expected) {return;}
        fail("Accepted "+file.getName());
    }

    public void testRollback() throws Exception {
        var plan=vault().inspect(mac());
        assertTrue(new File(root,"chat_copies").createNewFile());
        try {vault().merge(plan,stage);fail();} catch (IOException expected) {}
        assertTrue(store.page(OWNER,42,0,1,100).isEmpty());
        assertFalse(PeerNote.all().containsKey("777/42"));
        for (File file:root.listFiles()) assertFalse(file.getName().endsWith(".media"));
    }

    public void testSizes() throws Exception {
        for (int size:new int[]{0,1,16,17,65519,65520,65535,65536,65537,131072}) {
            byte[] data=new byte[size];
            new java.util.Random(size).nextBytes(data);
            var sealed=new ByteArrayOutputStream();
            Crypt.seal(new ByteArrayInputStream(data),sealed,"k",()->{});
            assertEquals(size+51,sealed.size());
            var plain=new ByteArrayOutputStream();
            Crypt.open(new ByteArrayInputStream(sealed.toByteArray()),plain,"k",()->{});
            assertTrue(Arrays.equals(data,plain.toByteArray()));
        }
    }
}
