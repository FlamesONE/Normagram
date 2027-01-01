package org.telegram.memo;
import org.telegram.tlgen.*;

import android.database.sqlite.SQLiteException;
import android.test.AndroidTestCase;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

public class MemoStoreTest extends AndroidTestCase {
    private TLRPC.Message timed(int kind,int ttl,boolean out) {
        var msg=new TLRPC.TL_message();
        msg.out=out;
        msg.id=88;
        msg.flags=512|256;
        msg.date=200;
        msg.message="";
        msg.peer_id=new TLGen_Peer_peerUser();
        msg.peer_id.user_id=6;
        msg.from_id=new TLGen_Peer_peerUser();
        msg.from_id.user_id=out?42:6;
        msg.dialog_id=6;
        if (kind==0) {
            msg.media=new TLRPC.TL_messageMediaPhoto();
            var photo=new TLRPC.TL_photo();
            photo.id=63;
            photo.file_reference=new byte[0];
            msg.media.photo=photo;
        } else {
            msg.media=new TLRPC.TL_messageMediaDocument();
            var doc=new TLRPC.TL_document();
            doc.id=64;
            doc.mime_type=kind==2?"audio/ogg":"video/mp4";
            doc.file_reference=new byte[0];
            TLRPC.DocumentAttribute attr=kind==2?new TLRPC.TL_documentAttributeAudio():new TLRPC.TL_documentAttributeVideo();
            attr.voice=kind==2;
            attr.round_message=kind==3;
            attr.flags=kind==2?1024:kind==3?1:0;
            attr.w=attr.h=240;
            doc.attributes.add(attr);
            msg.media.document=doc;
        }
        msg.media.flags=5;
        msg.media.ttl_seconds=ttl;
        return msg;
    }

    public void testTimedMedia() throws Exception {
        var secret=org.telegram.messenger.DialogObject.makeEncryptedDialogId(7);
        assertFalse(MemoBackup.merge(new org.json.JSONObject(),new org.json.JSONObject()).getBoolean("save_view_once"));
        for (int kind=0;kind<4;kind++) for (int ttl:new int[]{10,Integer.MAX_VALUE}) for (boolean own:new boolean[]{true,false}) {
            var m=timed(kind,ttl,own);
            assertFalse(ViewedMedia.eligible(false,6,m));
            assertFalse(ViewedMedia.eligible(true,secret,m));
            assertFalse(ViewedMedia.eligible(true,-6,m));
            assertTrue("kind "+kind,ViewedMedia.eligible(true,6,m));
            byte[] saved=EditContent.snapshot(m);
            var original=MemoSnapshot.decode(saved,42);
            assertTrue(ViewedMedia.eligible(true,6,original));
            assertEquals(ttl,original.media.ttl_seconds);
            assertEquals(own,original.out);
            if (kind==0) m.media.photo=new TLRPC.TL_photoEmpty();
            else m.media.document=new TLRPC.TL_documentEmpty();
            assertTrue(ViewedMedia.empty(m));
            assertFalse(ViewedMedia.eligible(true,6,m));
            var file=File.createTempFile("retained-", ".db",getContext().getCacheDir());
            var key=new MemoStore.Key(42,6,88);
            try (var db=new MemoStore(file)) {
                db.opened(key,200,saved);
                assertTrue(db.viewed(42,6,88,88,false).isEmpty());
                db.expire(key,240);
                db.opened(key,201,EditContent.snapshot(m));
                db.expire(key,260);
            }
            try (var db=new MemoStore(file)) {
                var rows=db.viewed(42,6,88,88,false);
                assertEquals(1,rows.size());
                assertEquals(240,rows.get(0).expired());
                assertTrue(db.restricted(key));
                assertEquals(1,db.privateFiles(42,6).size());
                assertTrue(db.privateFiles(77,6).isEmpty());
                assertTrue(Arrays.equals(saved,rows.get(0).data()));
                assertTrue(db.viewed(88,6,88,88,false).isEmpty());
                for (boolean edits:new boolean[]{true,false})
                    assertTrue(db.list(new ArchiveQuery(42,edits,false,6,0,0,0,0,""),0,40,new android.os.CancellationSignal()).isEmpty());
                db.remove(key);
                assertTrue(db.viewed(42,6,88,88,true).isEmpty());
            } finally {android.database.sqlite.SQLiteDatabase.deleteDatabase(file);}
        }
        var input=File.createTempFile("media-", ".mp4",getContext().getCacheDir());
        var output=File.createTempFile("kept-", ".once",getContext().getNoBackupFilesDir());
        try {
            byte[] bytes=new byte[131095];
            new java.util.Random(1).nextBytes(bytes);
            try (var stream=new FileOutputStream(input)) {stream.write(bytes);}
            ViewedMedia.copy(input,output);
            assertTrue(input.delete());
            assertTrue(Arrays.equals(bytes,java.nio.file.Files.readAllBytes(output.toPath())));
        } finally {input.delete();output.delete();}
    }

    private org.telegram.messenger.MessageObject hit(int id,boolean deleted) {
        var raw=new TLRPC.TL_message();
        raw.id=id;
        raw.date=100+id;
        raw.peer_id=new TLGen_Peer_peerUser();
        raw.peer_id.user_id=9;
        raw.dialog_id=9;
        raw.message="Тест";
        var hit=new org.telegram.messenger.MessageObject(0,raw,false,false);
        hit.memoDeleted=deleted;
        return hit;
    }

    public void testSearchMerge() {
        var search=new DeletedSearch();
        var first=hit(101,true);
        var older=hit(4,true);
        search.addPage(Arrays.asList(first,older),2);
        var result=new java.util.ArrayList<>(Arrays.asList(hit(102,false),hit(100,false)));
        assertEquals(1,search.merge(result,Arrays.asList(first),0));
        assertEquals(4,result.size());
        var more=new java.util.ArrayList<>(Arrays.asList(hit(102,false),hit(101,false),hit(100,false),hit(7,false)));
        assertEquals(4,search.merge(more,result,3));
        assertEquals(5,more.size());
        assertFalse(more.get(1).memoDeleted);
        assertEquals(1,search.count());
        assertTrue(search.found(4));
        assertFalse(search.found(101));
        var page=new java.util.ArrayList<>(Arrays.asList(hit(102,false),hit(100,false)));
        var ids=new android.util.SparseArray<org.telegram.messenger.MessageObject>();
        DeletedSearch.reveal(older,page,ids);
        DeletedSearch.reveal(older,page,ids);
        assertEquals(3,page.size());
        assertSame(older,page.get(2));
        assertSame(older,ids.get(4));
    }

    public void testOfflineSearch() throws Exception {
        File file=File.createTempFile("search-", ".db", getContext().getCacheDir());
        var token=new android.os.CancellationSignal();
        try (var db=new MemoStore(file)) {
            for (int i=1;i<=105;i++) {
                var key=new MemoStore.Key(42,-9,i);
                db.save(new MemoStore.Entry(key,7,1000+i,1,new byte[]{1},"ЁлКа в ЛЕСУ",i%2+1,"отчёт.PDF"),
                        DeletionEvent.live(2000+i,false),1,0,false);
            }
            assertEquals(105,db.find(42,0,0,0,"ЕЛКА",0,200,token).size());
            assertEquals(53,db.countMatches(42,-9,7,2,"ЛЕСУ",token));
            assertEquals(53,db.find(42,-9,7,2,"лесу",0,200,token).size());
            assertEquals(0,db.find(42,-9,8,0,"лесу",0,200,token).size());
            assertEquals(0,db.find(43,-9,7,0,"лесу",0,200,token).size());
            for (int i=0;i<3;i++) {
                var rows=db.find(42,-9,7,0,"ОтЧеТ.pdf",40*i,40,token);
                assertEquals(i==2?25:40,rows.size());
                assertEquals(105-40*i,rows.get(0).key().id());
            }
            assertEquals(0,db.find(42,-9,0,0,"%",0,40,token).size());
            token.cancel();
            try {db.find(42,-9,0,0,"лесу",0,40,token); fail();}
            catch (android.os.OperationCanceledException expected) {}
        } finally {android.database.sqlite.SQLiteDatabase.deleteDatabase(file);}
    }

    public void testArchiveFilters() throws Exception {
        File file = File.createTempFile("archive-", ".db", getContext().getCacheDir());
        try (MemoStore db = new MemoStore(file)) {
            for (int id=1;id<=85;id++) {
                var key=new MemoStore.Key(77,id==1?12:13,id);
                var entry=new MemoStore.Entry(key,0,100+id,1,new byte[]{1},id==2?"ЗИМА":"",99,id==3?"video/mp4":"");
                assertTrue(db.save(entry,DeletionEvent.live(500-id,false),1,0,false));
                assertFalse(db.save(entry,DeletionEvent.live(700,false),1,0,false));
                if (id==3) {
                    db.snapshot(key,104,"one",new byte[0],"p1","a",new byte[]{1},103,99,"JPEG",false);
                    db.snapshot(key,105,"two",new byte[0],"p2","b",new byte[]{2},103,99,"JPEG",false);
                }
            }
            var token=new android.os.CancellationSignal();
            var all=new ArchiveQuery(77,false,false,0,0,0,0,0,"");
            assertEquals(40,db.list(all,0,40,token).size());
            assertEquals(41,db.list(all,40,40,token).get(0).key().id());
            assertEquals(5,db.list(all,80,40,token).size());
            assertEquals(2,db.peers(all,false,token).size());
            var period=new ArchiveQuery(77,false,false,0,0,1,495,499,"");
            assertEquals(4,db.list(period,1,1,token).get(0).key().id());
            assertEquals(3,db.list(period,0,40,token).size());
            var sent=new ArchiveQuery(77,false,true,0,0,0,102,104,"");
            assertEquals(2,db.list(sent,0,40,token).size());
            assertEquals(85,db.list(new ArchiveQuery(77,false,true,0,0,0,0,0,""),0,1,token).get(0).key().id());
            assertEquals(1,db.list(new ArchiveQuery(77,false,false,13,99,1,498,499,"зима"),0,40,token).size());
            assertEquals(3,db.list(new ArchiveQuery(77,false,false,0,0,3,0,0,""),0,1,token).get(0).key().id());
            assertTrue(db.list(new ArchiveQuery(78,false,false,0,0,0,0,0,""),0,40,token).isEmpty());
            var changes=db.list(new ArchiveQuery(77,true,false,13,99,2,0,0,""),0,40,token);
            assertEquals(1,changes.size());
            assertEquals("two",changes.get(0).text());
            db.db.execSQL("UPDATE deleted SET deletedAt=NULL WHERE mid=1");
            var unknown=new ArchiveQuery(77,false,false,0,0,0,0,1,"");
            assertEquals(1,db.list(unknown,0,40,token).get(0).key().id());
            assertEquals(3,db.list(period,0,40,token).size());
        } finally {android.database.sqlite.SQLiteDatabase.deleteDatabase(file);}
    }

    public void testPermissionsAndExport() throws Exception {
        var file=File.createTempFile("memo-export-", ".db",getContext().getCacheDir());
        var token=new android.os.CancellationSignal();
        var archive=Memo.class.getDeclaredField("archive");
        archive.setAccessible(true);
        var previous=archive.get(null);
        var key=new MemoStore.Key(77,6,88);
        File attachment=MemoMedia.file(key);
        try (var db=new MemoStore(file)) {
            archive.set(null,db);
            var message=timed(0,0,false);
            message.media.flags=1;
            message.message="Фото <лето>";
            var entry=new MemoStore.Entry(key,0,200,1,EditContent.snapshot(message),message.message,6,"JPEG");
            db.save(entry,DeletionEvent.live(210,false),1,0,true);
            for (int i=1;i<=3;i++) {
                var blocked=timed(0,i==2?5:0,false);
                blocked.id=88+i;
                blocked.noforwards=i==1;
                if (i==1) blocked.flags|=1<<26;
                var id=new MemoStore.Key(77,6,88+i);
                db.save(new MemoStore.Entry(id,0,200,1,i==3?new byte[]{0}:EditContent.snapshot(blocked),"",6,"JPEG"),
                        DeletionEvent.live(210,false),1,0,true);
            }
            var rows=db.list(new ArchiveQuery(77,false,true,6,0,0,0,0,""),0,40,token);
            assertFalse(db.restricted(key));
            for (int i=1;i<=3;i++) assertTrue(db.restricted(new MemoStore.Key(77,6,88+i)));
            rows.removeIf(row->!row.key().equals(key));
            Memo.directory().mkdirs();
            try(var output=new FileOutputStream(attachment)) {output.write(new byte[]{1,2,3});}
            var export=new ArchiveFiles(null);
            var json=new java.io.ByteArrayOutputStream();
            export.write(rows,token,json);
            assertEquals(message.message,new org.json.JSONArray(json.toString("UTF-8")).getJSONObject(0).getString("text"));
            var data=new java.io.ByteArrayOutputStream();
            try(var zip=new java.util.zip.ZipOutputStream(data)) {export.write(rows,token,zip);}
            try(var zip=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(data.toByteArray()))) {
                assertEquals("index.html",zip.getNextEntry().getName());
                assertTrue(new String(zip.readAllBytes(),"UTF-8").contains("&lt;лето&gt;"));
                assertEquals("media/"+attachment.getName(),zip.getNextEntry().getName());
                assertEquals(3,zip.readAllBytes().length);
                assertNull(zip.getNextEntry());
            }
        } finally {
            archive.set(null,previous);
            attachment.delete();
            android.database.sqlite.SQLiteDatabase.deleteDatabase(file);
        }
    }

    public void testMigration() throws Exception {
        File file=File.createTempFile("legacy-", ".db", getContext().getCacheDir());
        try (var db=android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null)) {
            db.execSQL("CREATE TABLE deleted(account INTEGER,dialog INTEGER,mid INTEGER,topic INTEGER,date INTEGER,layer INTEGER,data BLOB NOT NULL,body TEXT,sender INTEGER,media TEXT,PRIMARY KEY(account,dialog,mid))");
            db.execSQL("CREATE TABLE edits(account INTEGER,dialog INTEGER,mid INTEGER,date INTEGER,body TEXT NOT NULL,PRIMARY KEY(account,dialog,mid,date,body))");
            db.execSQL("INSERT INTO deleted VALUES(42,3,9,0,100,1,x'07','',7,'')");
            db.execSQL("INSERT INTO edits VALUES(42,3,9,110,'old')");
            db.setVersion(1);
        }
        try (MemoStore db=new MemoStore(file)) {
            var key=new MemoStore.Key(42,3,9);
            assertEquals(0,db.deletion(key).deletedAt());
            assertEquals(7,db.page(42,3,0,9,9).get(0).data()[0]);
            assertEquals("old",db.versions(key).get(0).text());
            assertEquals(1,db.list(new ArchiveQuery(42,true,false,3,0,0,0,0,"old"),0,1,new android.os.CancellationSignal()).size());
        } finally {android.database.sqlite.SQLiteDatabase.deleteDatabase(file);}
    }

    public void testArchive() throws Exception {
        File dir = new File(getContext().getCacheDir(), "memo-test-" + System.nanoTime());
        assertTrue(dir.mkdir());
        File file = new File(dir, "memo.db");
        MemoStore.Key key = new MemoStore.Key(1, 10, 42);
        try (MemoStore db = new MemoStore(file)) {
            db.observe(1,10,java.util.List.of(42),120);
            int time = 140;
            for (long account : new long[]{1, 1, 2}) {
                db.save(new MemoStore.Entry(new MemoStore.Key(account, 10, 42), 7, 100, 1,
                        new byte[]{(byte)account}, "", 5, ""),account==1 ? DeletionEvent.difference(time++,115) : DeletionEvent.live(time++,false),1,105);
            }
            db.edit(key, 100, "first");
            db.edit(key, 101, "second");
            for (String fileId : new String[]{"p1","p2","p2"})
                db.snapshot(key,110,"",new byte[0],fileId,fileId+".jpg",new byte[]{9});
        }
        try (MemoStore db = new MemoStore(file)) {
            var rows = db.page(1, 10, 7, 42, 42);
            assertEquals(1, rows.size());
            db.actor(key,93);
            db.actor(key,94);
            assertEquals(93,db.deletion(key).actor());
            assertEquals(140,db.deletion(key).deletedAt());
            assertEquals("found",db.deletion(key).deletedHow());
            assertEquals(120,db.deletion(key).deletedAfter());
            assertEquals("live",db.deletion(new MemoStore.Key(2,10,42)).deletedHow());
            assertEquals("", rows.get(0).text());
            assertEquals(1, rows.get(0).data()[0]);
            assertEquals(2, db.page(2, 10, 0, 1, 42).get(0).data()[0]);
            assertTrue(db.page(1, 10, 0, 1, 41).isEmpty());
            assertTrue(db.page(1, 10, 0, 43, 90).isEmpty());
            assertTrue(db.page(1, 10, 8, 42, 42).isEmpty());
            assertEquals(4, db.versions(key).size());
            assertNull(db.versions(key).get(0).data());
            assertEquals("p1",db.versions(key).get(2).attachment());
            assertEquals("p2",db.versions(key).get(3).attachment());
            assertEquals(4,db.counts(1,10,42,42).get(42).intValue());
            assertEquals("second", db.versions(key).get(1).text());
            db.remove(key);
            assertTrue(db.versions(key).isEmpty());
            assertEquals(1, db.page(2, 10, 0, 1, 42).size());
            assertEquals(1, db.restore(2, 10, "42").size());
            assertTrue(db.page(2, 10, 0, 1, 42).isEmpty());
            assertEquals(9, MemoHistory.bounds(java.util.Collections.emptySet(), 10, 0, true).high());
            assertEquals(11, MemoHistory.bounds(java.util.Collections.emptySet(), 10, 1, true).low());
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(new byte[4096]);
        }
        try (MemoStore ignored = new MemoStore(file)) {
            fail("Corruption must not recreate the archive");
        } catch (SQLiteException expected) {
            assertTrue(Arrays.stream(dir.listFiles()).anyMatch(f -> f.getName().startsWith("memo.db.backup-") && f.length() == 4096));
            assertEquals(4096, file.length());
        }
        for (File child : dir.listFiles()) assertTrue(child.delete());
        assertTrue(dir.delete());
    }
}
