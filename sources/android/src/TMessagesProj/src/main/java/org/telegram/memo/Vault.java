package org.telegram.memo;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.*;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import org.telegram.messenger.FileLog;
import org.telegram.tgnet.TLRPC;

/** One file with the whole history, readable by Normagram on macOS and Android. */
final class Vault {
    record Summary(int added,int existing,int files) {}
    record Plan(File source,Summary summary,Map<String,File> files,long bytes) {}
    static final class NoSpace extends IOException {}

    private static final int APPLICATION=1313295665,PART=1048576,PAGE=100;
    private static final String[] SCHEMA={
            "CREATE TABLE messages(account INTEGER NOT NULL,peer INTEGER NOT NULL,mid INTEGER NOT NULL,stamp INTEGER NOT NULL,payload BLOB NOT NULL,PRIMARY KEY(account,peer,mid)) WITHOUT ROWID",
            "CREATE TABLE cache(account INTEGER NOT NULL,peer INTEGER NOT NULL,mid INTEGER NOT NULL,stamp INTEGER NOT NULL,payload BLOB NOT NULL,PRIMARY KEY(account,peer,mid)) WITHOUT ROWID",
            "CREATE TABLE edits(account INTEGER NOT NULL,peer INTEGER NOT NULL,mid INTEGER NOT NULL,stamp INTEGER NOT NULL,payload BLOB NOT NULL)",
            "CREATE TABLE message_notes(account INTEGER NOT NULL,peer INTEGER NOT NULL,mid INTEGER NOT NULL,note TEXT NOT NULL DEFAULT '',due INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account,peer,mid))",
            "CREATE TABLE local_chats(account INTEGER NOT NULL,peer INTEGER NOT NULL,note TEXT NOT NULL DEFAULT '',locked INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account,peer))",
            "CREATE TABLE chat_copies(account INTEGER NOT NULL,peer INTEGER NOT NULL,title TEXT NOT NULL,stamp INTEGER NOT NULL,state TEXT NOT NULL,mode TEXT NOT NULL,protected INTEGER NOT NULL,expected INTEGER NOT NULL,cursor INTEGER NOT NULL,PRIMARY KEY(account,peer))",
            "CREATE TABLE chat_copy_items(account INTEGER NOT NULL,peer INTEGER NOT NULL,mid INTEGER NOT NULL,stamp INTEGER NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(account,peer,mid))",
            "CREATE TABLE media_chunks(path TEXT,part INTEGER,bytes BLOB,PRIMARY KEY(path,part)) WITHOUT ROWID"};

    private final MemoStore store;
    private final File root;
    private final Runnable check;
    private final Map<String,PeerNote.Local> chats=new HashMap<>();

    Vault(MemoStore store,File root,Runnable check) {
        this.store=store;
        this.root=root;
        this.check=check;
    }

    private static SQLiteDatabase open(File file,int flags) {
        return SQLiteDatabase.openDatabase(file.getPath(),null,flags|SQLiteDatabase.NO_LOCALIZED_COLLATORS,damaged->{});
    }

    private static void insert(SQLiteDatabase db,String table,Object... values) {
        db.execSQL("INSERT OR IGNORE INTO "+table+" VALUES("+String.join(",",Collections.nCopies(values.length,"?"))+")",values);
    }

    private static byte[] text(JSONObject o) {return o.toString().getBytes(StandardCharsets.UTF_8);}

    static String media(MemoStore.Key key,long peer,String token) {
        return "media/"+key.account()+"_"+peer+"_"+key.id()+(token.isEmpty()?"":"_edit_"+token)+".bin";
    }

    private static String copy(long account,long peer,String name) {return "chat_copies/"+account+"/"+peer+"/"+name;}


    /** Files from chats that forbid saving leave the device only inside an encrypted copy. */
    void create(File out,boolean media,boolean sealed,MacFormat.Peers peers,java.util.function.LongToIntFunction slots) throws Exception {
        if (out.exists() && !out.delete()) throw new IOException();
        if (media && root.getUsableSpace()<size(root)*11/10) throw new NoSpace();
        try (var db=open(out,SQLiteDatabase.CREATE_IF_NECESSARY)) {
            for (String sql:SCHEMA) db.execSQL(sql);
            db.beginTransaction();
            try {
                deleted(db,media,sealed,peers,slots);
                edits(db,media,sealed,peers,slots);
                plain(db,peers);
                copies(db,media);
                db.setTransactionSuccessful();
            } finally {db.endTransaction();}
            db.execSQL("PRAGMA application_id="+APPLICATION);
            db.setVersion(1);
        }
    }

    private static long size(File file) {
        File[] children=file.listFiles();
        if (children==null) return file.length();
        long sum=0;
        for (File child:children) sum+=size(child);
        return sum;
    }

    private void deleted(SQLiteDatabase db,boolean media,boolean sealed,MacFormat.Peers peers,java.util.function.LongToIntFunction slots) throws Exception {
        long last=0;
        while (true) {
            int n=0;
            try (Cursor c=store.db.rawQuery("SELECT rowid,account,dialog,mid,topic,date,data,body,sender,media,deletedAt,deletedHow,deletedAfter,deletedByMe,readState,actor,layer,protected FROM deleted WHERE rowid>"+last+" ORDER BY rowid LIMIT "+PAGE,null)) {
                for (;c.moveToNext();n++) {
                    check.run();
                    last=c.getLong(0);
                    var key=new MemoStore.Key(c.getLong(1),c.getLong(2),c.getInt(3));
                    var m=decode(c.getBlob(6),key.account());
                    long peer=m==null || m.peer_id==null?MacFormat.peer(key.dialog(),peers):MacFormat.peer(m.peer_id);
                    if (MacFormat.dialog(peer)!=key.dialog()) peer=MacFormat.peer(key.dialog(),peers);
                    var o=m==null?bare(c.getString(7),c.getLong(8),key,peers):MacFormat.encode(m,slots.applyAsInt(key.account()),key.account(),peers,null);
                    if (m==null && !c.isNull(9)) o.put("kind",c.getString(9));
                    o.put("topic",c.getLong(4));
                    if (c.getLong(10)>0) o.put("deletedAt",c.getLong(10)).put("deletedHow",c.getString(11));
                    if (c.getLong(12)>0) o.put("deletedAfter",c.getLong(12));
                    if (c.getInt(13)==1) o.put("deletedByMe",true);
                    if (!c.isNull(14)) o.put("readByMe",(c.getInt(14)&1)!=0);
                    if (c.getLong(15)>0) o.put("deletedBy",""+c.getLong(15));
                    if (c.getInt(17)==1) o.put("protected",true);
                    snapshot(o,c.getBlob(6),c.getInt(16));
                    insert(db,"messages",key.account(),peer,key.id(),c.getLong(5),text(o));
                    if (media && (sealed || shared(key,peers))) attach(db,media(key,peer,""),MemoMedia.file(root,key));
                }
            }
            if (n<PAGE) return;
        }
    }

    private boolean shared(MemoStore.Key key,MacFormat.Peers peers) {
        return !store.restricted(key) && !peers.restricted(key.account(),key.dialog());
    }

    private void edits(SQLiteDatabase db,boolean media,boolean sealed,MacFormat.Peers peers,java.util.function.LongToIntFunction slots) throws Exception {
        try (Cursor c=store.db.rawQuery("SELECT account,dialog,mid,date,body FROM edits ORDER BY rowid",null)) {
            while (c.moveToNext()) {
                check.run();
                var key=new MemoStore.Key(c.getLong(0),c.getLong(1),c.getInt(2));
                insert(db,"edits",key.account(),MacFormat.peer(key.dialog(),peers),key.id(),c.getLong(3),text(bare(c.getString(4),0,key,peers).put("protected",true)));
            }
        }
        long last=0;
        while (true) {
            int n=0;
            try (Cursor c=store.db.rawQuery("SELECT rowid,account,dialog,mid,date,data,attachment,filename,protected,origin FROM edit_versions WHERE rowid>"+last+" ORDER BY rowid LIMIT "+PAGE,null)) {
                for (;c.moveToNext();n++) {
                    check.run();
                    last=c.getLong(0);
                    var key=new MemoStore.Key(c.getLong(1),c.getLong(2),c.getInt(3));
                    var m=decode(c.getBlob(5),key.account());
                    if (m==null) continue;
                    long peer=MacFormat.peer(m.peer_id);
                    if (MacFormat.dialog(peer)!=key.dialog()) peer=MacFormat.peer(key.dialog(),peers);
                    String attachment=c.getString(6);
                    boolean file=attachment.matches("[pd]-?[0-9]+");
                    JSONObject o;
                    if (!c.isNull(9)) o=new JSONObject(c.getString(9));
                    else {
                        o=MacFormat.encode(m,slots.applyAsInt(key.account()),key.account(),peers,file?MemoMedia.version(root,key,attachment,true):null);
                        if (file) o.put("editFile",MacFormat.token(key,attachment)).put("filename",c.getString(7));
                        if (c.getInt(8)==1) o.put("protected",true);
                        snapshot(o,c.getBlob(5),TLRPC.LAYER);
                    }
                    insert(db,"edits",key.account(),peer,key.id(),c.getLong(4),c.isNull(9)?text(o):c.getString(9).getBytes(StandardCharsets.UTF_8));
                    String token=o.optString("editFile");
                    if (media && file && !token.isEmpty() && (sealed || shared(key,peers))) attach(db,media(key,peer,token),MemoMedia.version(root,key,attachment,false));
                }
            }
            if (n<PAGE) return;
        }
    }

    private static JSONObject bare(String body,long sender,MemoStore.Key key,MacFormat.Peers peers) throws JSONException {
        long from=sender==0?key.dialog():sender;
        return new JSONObject().put("text",body==null?"":body).put("entities",new JSONArray()).put("author",""+MacFormat.peer(from,peers))
                .put("name",peers.name(key.account(),from)).put("out",from==key.account());
    }

    private static void snapshot(JSONObject o,byte[] data,int layer) throws JSONException {
        o.put("android",Base64.encodeToString(data,Base64.NO_WRAP)).put("android_layer",layer);
    }

    private static TLRPC.Message decode(byte[] data,long owner) {
        try {
            var m=MemoSnapshot.decode(data,owner);
            return m==null || m.peer_id==null?null:m;
        } catch (RuntimeException e) {
            FileLog.e(e);
            return null;
        }
    }

    private void plain(SQLiteDatabase db,MacFormat.Peers peers) {
        try (Cursor c=store.db.rawQuery("SELECT account,dialog,mid,note,remind_at FROM message_notes",null)) {
            while (c.moveToNext()) insert(db,"message_notes",c.getLong(0),MacFormat.peer(c.getLong(1),peers),c.getInt(2),c.getString(3),c.getLong(4));
        }
        for (var chat:PeerNote.all().entrySet()) {
            String[] id=chat.getKey().split("/");
            insert(db,"local_chats",Long.parseLong(id[0]),MacFormat.peer(Long.parseLong(id[1]),peers),chat.getValue().text(),chat.getValue().locked()?1:0);
        }
    }

    private void copies(SQLiteDatabase db,boolean media) throws Exception {
        try (Cursor c=store.db.rawQuery("SELECT account,peer,title,stamp,state,mode,protected,expected,cursor FROM chat_copies",null)) {
            while (c.moveToNext()) insert(db,"chat_copies",c.getLong(0),c.getLong(1),c.getString(2),c.getLong(3),"running".equals(c.getString(4))?"paused":c.getString(4),
                    c.getString(5),c.getInt(6),c.getInt(7),c.getInt(8));
        }
        long last=0;
        while (true) {
            int n=0;
            try (Cursor c=store.db.rawQuery("SELECT rowid,account,peer,mid,stamp,payload FROM chat_copy_items WHERE rowid>"+last+" ORDER BY rowid LIMIT "+PAGE,null)) {
                for (;c.moveToNext();n++) {
                    check.run();
                    last=c.getLong(0);
                    long account=c.getLong(1),peer=c.getLong(2);
                    var scan=new CopyScan(store.db,root,account,peer);
                    var o=new JSONObject(c.getString(5));
                    each(o,part->{
                        flags(part);
                        String name=part.optString("file");
                        if (name.isEmpty()) return;
                        if (part.optBoolean("ephemeral")) {part.remove("file");return;}
                        String portable=name.endsWith(".bin")?name:name.replaceFirst("(\\.[A-Za-z0-9]+)?$","")+".bin";
                        part.put("file",portable);
                        if (media) attach(db,copy(account,peer,portable),scan.file(name));
                    });
                    insert(db,"chat_copy_items",account,peer,c.getInt(3),c.getLong(4),o.toString());
                }
            }
            if (n<PAGE) return;
        }
    }

    private interface Part {void apply(JSONObject part) throws Exception;}

    private static void each(JSONObject item,Part action) throws Exception {
        action.apply(item);
        var versions=item.optJSONArray("versions");
        for (int i=0;versions!=null && i<versions.length();i++) if (versions.optJSONObject(i)!=null) action.apply(versions.getJSONObject(i));
    }

    /** macOS describes a file with flags and milliseconds, Android with a kind and seconds. */
    private static void flags(JSONObject part) throws JSONException {
        String kind=part.optString("media"),asset=part.optString("asset");
        if (kind.isEmpty() || part.has("mediaId")) return;
        for (String name:new String[]{"photo","voice","round","sticker"}) part.put(name,name.equals(kind));
        part.put("video",kind.equals("video") || kind.equals("round")).put("kind",kind).put("mediaId",asset.length()>1?asset.substring(1):"0");
        if (part.has("duration")) part.put("duration",part.getDouble("duration")*1000);
    }

    private static void kind(JSONObject part) throws JSONException {
        if (!part.has("mediaId")) return;
        String kind=part.optBoolean("photo")?"photo":part.optBoolean("round")?"round":part.optBoolean("voice")?"voice":
                part.optBoolean("sticker")?"sticker":part.optBoolean("video")?"video":"file";
        if (part.optJSONObject("native")!=null) {
            var source=part.getJSONObject("native");
            for (String name:new String[]{"width","height","duration","stickerEmoji"}) if (!part.has(name) && source.has(name)) part.put(name,source.get(name));
        }
        if (!part.has("asset")) part.put("asset",(kind.equals("photo")?"p":"d")+part.optString("mediaId"));
        part.put("media",kind);
        part.remove("mediaId");
        if (part.has("duration")) part.put("duration",part.getDouble("duration")/1000);
    }

    private void attach(SQLiteDatabase db,String path,File file) throws IOException {
        if (!file.isFile()) return;
        try (Cursor c=db.rawQuery("SELECT 1 FROM media_chunks WHERE path=? LIMIT 1",new String[]{path})) {if (c.moveToFirst()) return;}
        byte[] buffer=new byte[PART];
        try (var in=new FileInputStream(file);var row=db.compileStatement("INSERT INTO media_chunks VALUES(?,?,?)")) {
            for (int n,part=0;(n=Crypt.fill(in,buffer,0))>0;part++) {
                check.run();
                row.bindString(1,path);
                row.bindLong(2,part);
                row.bindBlob(3,n==PART?buffer:Arrays.copyOf(buffer,n));
                row.executeInsert();
            }
        }
    }


    Plan inspect(File source) throws Exception {
        var files=new LinkedHashMap<String,File>();
        try (var db=trusted(source)) {
            var summary=walk(db,files,false);
            long bytes=0;
            for (var it=files.entrySet().iterator();it.hasNext();) {
                long size=chunks(db,it.next().getKey());
                if (size==0) it.remove();
                bytes+=size;
            }
            return new Plan(source,new Summary(summary.added,summary.existing,files.size()),files,bytes);
        }
    }

    private static SQLiteDatabase trusted(File source) throws IOException {
        var db=open(source,SQLiteDatabase.OPEN_READONLY);
        boolean ok=false;
        try {
            ok=DatabaseUtils.longForQuery(db,"PRAGMA application_id",null)==APPLICATION && db.getVersion()==1
                    && DatabaseUtils.longForQuery(db,"SELECT count(*) FROM sqlite_master WHERE type IN ('trigger','view') OR sql LIKE 'CREATE VIRTUAL%'",null)==0
                    && db.isDatabaseIntegrityOk();
        } finally {if (!ok) db.close();}
        if (!ok) throw new IOException("Unknown file");
        return db;
    }

    private static long chunks(SQLiteDatabase db,String path) throws IOException {
        try (Cursor c=db.rawQuery("SELECT count(*),max(part),min(part),sum(length(bytes)),max(length(bytes)) FROM media_chunks WHERE path=?",new String[]{path})) {
            c.moveToFirst();
            if (c.getInt(0)==0) return 0;
            if (c.getInt(1)!=c.getInt(0)-1 || c.getInt(2)!=0 || c.getLong(4)>PART) throw new IOException("Broken attachment");
            return c.getLong(3);
        }
    }

    /** Nothing existing is ever replaced: files are staged first, then rows and files appear together. */
    Summary merge(Plan plan,File stage) throws Exception {
        if (root.getUsableSpace()<plan.bytes*11/10) throw new NoSpace();
        var ready=new LinkedHashMap<File,File>();
        try (var db=trusted(plan.source)) {
            for (var item:plan.files.entrySet()) {
                File part=new File(stage,ready.size()+".part");
                extract(db,item.getKey(),part);
                ready.put(part,item.getValue());
            }
            var moved=new ArrayList<File>();
            boolean done=false;
            store.db.beginTransactionNonExclusive();
            try {
                var summary=walk(db,new HashMap<>(),true);
                for (var file:ready.entrySet()) {
                    File target=file.getValue(),folder=target.getParentFile();
                    if (target.exists()) continue;
                    if (!folder.isDirectory() && !folder.mkdirs() || !file.getKey().renameTo(target)) throw new IOException("Cannot place file");
                    moved.add(target);
                }
                store.db.setTransactionSuccessful();
                done=true;
                return new Summary(summary.added,summary.existing,moved.size());
            } finally {
                try {store.db.endTransaction();}
                catch (SQLiteException e) {done=false;throw e;}
                finally {
                    if (done) PeerNote.add(chats);
                    else for (File file:moved) if (!file.delete()) FileLog.e("Cannot remove "+file.getName());
                }
            }
        }
    }

    private void extract(SQLiteDatabase db,String path,File out) throws IOException {
        try (var stream=new FileOutputStream(out)) {
            for (int part=0;;part++) {
                check.run();
                try (Cursor c=db.rawQuery("SELECT bytes FROM media_chunks WHERE path=? AND part=?",new String[]{path,""+part})) {
                    if (!c.moveToFirst()) break;
                    stream.write(c.getBlob(0));
                }
            }
            stream.getFD().sync();
        }
    }

    private Summary walk(SQLiteDatabase db,Map<String,File> files,boolean write) throws Exception {
        int[] count=new int[2];
        messages(db,files,write,count);
        versions(db,files,write,count);
        notes(db,write,count);
        library(db,files,write,count);
        return new Summary(count[0],count[1],0);
    }

    private boolean exists(String sql,Object... args) {
        String[] text=new String[args.length];
        for (int i=0;i<args.length;i++) text[i]=args[i].toString();
        try (Cursor c=store.db.rawQuery("SELECT 1 FROM "+sql+" LIMIT 1",text)) {return c.moveToFirst();}
    }

    private static MemoStore.Key key(Cursor c) {
        long dialog=MacFormat.dialog(c.getLong(1)),id=c.getLong(2);
        return c.getLong(0)<=0 || dialog==0 || id<=0 || id>Integer.MAX_VALUE?null:new MemoStore.Key(c.getLong(0),dialog,(int)id);
    }

    private static JSONObject payload(Cursor c,int column) throws JSONException {
        return new JSONObject(c.getType(column)==Cursor.FIELD_TYPE_BLOB?new String(c.getBlob(column),StandardCharsets.UTF_8):c.getString(column));
    }

    private static TLRPC.Message message(JSONObject o,MemoStore.Key key,long peer,int date) {
        TLRPC.Message m=null;
        if (o.optInt("android_layer")>0 && o.optInt("android_layer")<=TLRPC.LAYER) {
            try {m=decode(Base64.decode(o.optString("android"),Base64.DEFAULT),key.account());}
            catch (IllegalArgumentException e) {FileLog.e(e);}
            if (m!=null && (m.id!=key.id() || MacFormat.dialog(MacFormat.peer(m.peer_id))!=key.dialog())) m=null;
        }
        if (m==null) m=MacFormat.decode(o,key.account(),peer,key.id(),date);
        m.attachPath="";
        m.params=null;
        return m;
    }

    private static byte[] packed(TLRPC.Message m) {
        return MemoSnapshot.pack(EditContent.snapshot(m),m.replyMessage==null?null:EditContent.snapshot(m.replyMessage));
    }

    private void messages(SQLiteDatabase db,Map<String,File> files,boolean write,int[] count) throws Exception {
        try (Cursor c=db.rawQuery("SELECT account,peer,mid,stamp,payload FROM messages",null)) {
            while (c.moveToNext()) {
                check.run();
                var key=key(c);
                if (key==null) continue;
                File file=MemoMedia.file(root,key);
                if (!file.exists()) files.put(media(key,c.getLong(1),""),file);
                boolean known=exists("deleted WHERE account=? AND dialog=? AND mid=?",key.account(),key.dialog(),key.id());
                count[known?1:0]++;
                if (known || !write) continue;
                var o=payload(c,4);
                int date=c.getInt(3);
                var m=message(o,key,c.getLong(1),date);
                String body=m.message==null?"":m.message,media=MemoMedia.describe(m);
                long at=o.optLong("deletedAt");
                store.db.execSQL("INSERT INTO deleted(account,dialog,mid,topic,date,layer,data,body,sender,media,deletedAt,deletedHow,deletedAfter,deletedByMe,readState,actor,protected,searchable) "+
                        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",new Object[]{key.account(),key.dialog(),key.id(),o.optLong("topic"),date,TLRPC.LAYER,packed(m),body,
                        org.telegram.messenger.MessageObject.getFromChatId(m),media,at==0?null:at,at==0?null:o.optString("deletedHow","found"),o.optLong("deletedAfter")==0?null:o.optLong("deletedAfter"),
                        o.optBoolean("deletedByMe")?1:0,o.has("readByMe")?o.optBoolean("readByMe")?1:0:null,MacFormat.number(o.optString("deletedBy"))==0?null:MacFormat.number(o.optString("deletedBy")),
                        m.noforwards || o.optBoolean("protected")?1:0,SearchText.index(body,media)});
            }
        }
    }

    private static String attachment(JSONObject o) {
        String id=o.optString("mediaId");
        return id.matches("[0-9]{1,20}") && !o.optBoolean("timed")?(o.optBoolean("photo")?"p":"d")+MacFormat.number(id):"";
    }

    private void versions(SQLiteDatabase db,Map<String,File> files,boolean write,int[] count) throws Exception {
        try (Cursor c=db.rawQuery("SELECT account,peer,mid,stamp,payload FROM edits",null)) {
            while (c.moveToNext()) {
                check.run();
                var key=key(c);
                if (key==null) continue;
                var o=payload(c,4);
                String attachment=attachment(o),token=o.optString("editFile"),body=o.optString("text");
                int date=c.getInt(3);
                if (!attachment.isEmpty() && token.matches("[0-9a-f-]{36}")) {
                    File file=MemoMedia.version(root,key,attachment,false);
                    if (!file.exists()) files.put(media(key,c.getLong(1),token),file);
                }
                boolean known=exists("edit_versions WHERE account=? AND dialog=? AND mid=? AND date=? AND body=? AND attachment=?",key.account(),key.dialog(),key.id(),date,body,attachment)
                        || attachment.isEmpty() && exists("edits WHERE account=? AND dialog=? AND mid=? AND date=? AND body=?",key.account(),key.dialog(),key.id(),date,body);
                count[known?1:0]++;
                if (known || !write) continue;
                var m=message(o,key,c.getLong(1),date);
                store.db.execSQL("INSERT INTO edit_versions(account,dialog,mid,date,body,entities,attachment,filename,data,sent,sender,media,protected,origin) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{key.account(),key.dialog(),key.id(),date,body,EditContent.entities(m),attachment,o.optString("filename"),EditContent.snapshot(m),m.date,
                                org.telegram.messenger.MessageObject.getFromChatId(m),MemoMedia.describe(m),m.noforwards || o.optBoolean("protected")?1:0,o.has("android")?null:c.getType(4)==Cursor.FIELD_TYPE_BLOB?new String(c.getBlob(4),StandardCharsets.UTF_8):c.getString(4)});
            }
        }
    }

    private void notes(SQLiteDatabase db,boolean write,int[] count) {
        try (Cursor c=db.rawQuery("SELECT account,peer,mid,note,due FROM message_notes",null)) {
            while (c.moveToNext()) {
                var key=key(c);
                if (key==null) continue;
                boolean known=exists("message_notes WHERE account=? AND dialog=? AND mid=?",key.account(),key.dialog(),key.id());
                count[known?1:0]++;
                if (!known && write) store.db.execSQL("INSERT INTO message_notes(account,dialog,mid,note,remind_at) VALUES(?,?,?,?,?)",
                        new Object[]{key.account(),key.dialog(),key.id(),c.getString(3),c.getLong(4)});
            }
        }
        var present=PeerNote.all();
        chats.clear();
        try (Cursor c=db.rawQuery("SELECT account,peer,note,locked FROM local_chats",null)) {
            while (c.moveToNext()) {
                long dialog=MacFormat.dialog(c.getLong(1));
                if (c.getLong(0)<=0 || dialog==0 || c.getString(2).isEmpty() && c.getInt(3)==0) continue;
                String id=c.getLong(0)+"/"+dialog;
                var old=present.getOrDefault(id,new PeerNote.Local("",false));
                var both=new PeerNote.Local(old.text().isEmpty()?c.getString(2):old.text(),old.locked() || c.getInt(3)!=0);
                boolean known=both.equals(old);
                count[known?1:0]++;
                if (!known) chats.put(id,both);
            }
        }
    }

    private void library(SQLiteDatabase db,Map<String,File> files,boolean write,int[] count) throws Exception {
        try (Cursor c=db.rawQuery("SELECT account,peer,title,stamp,state,mode,protected,expected,cursor FROM chat_copies",null)) {
            while (c.moveToNext()) {
                boolean known=exists("chat_copies WHERE account=? AND peer=?",c.getLong(0),c.getLong(1));
                count[known?1:0]++;
                if (!known && write) insert(store.db,"chat_copies",c.getLong(0),c.getLong(1),c.getString(2),c.getLong(3),"running".equals(c.getString(4))?"paused":c.getString(4),
                        c.getString(5),c.getInt(6),c.getInt(7),c.getInt(8));
            }
        }
        try (Cursor c=db.rawQuery("SELECT account,peer,mid,stamp,payload FROM chat_copy_items",null)) {
            while (c.moveToNext()) {
                check.run();
                long account=c.getLong(0),peer=c.getLong(1),mid=c.getLong(2);
                if (account<=0 || peer==0 || Math.abs(mid)>Integer.MAX_VALUE) continue;
                var scan=new CopyScan(store.db,root,account,peer);
                var o=payload(c,4);
                each(o,part->{
                    kind(part);
                    String name=part.optString("file");
                    if (name.isEmpty()) return;
                    File image=scan.file(name.replaceFirst("\\.bin$",".jpg"));
                    if (image.isFile()) part.put("file",image.getName());
                    else if (!scan.file(name).exists()) files.put(copy(account,peer,name),scan.file(name));
                });
                boolean known=exists("chat_copy_items WHERE account=? AND peer=? AND mid=?",account,peer,mid);
                count[known?1:0]++;
                if (!known && write) insert(store.db,"chat_copy_items",account,peer,mid,c.getLong(3),o.toString());
            }
        }
    }

}
