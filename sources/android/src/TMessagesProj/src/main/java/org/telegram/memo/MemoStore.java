package org.telegram.memo;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class MemoStore implements AutoCloseable {
    record Key(long account, long dialog, int id) {
        String[] args() {
            return new String[]{Long.toString(account), Long.toString(dialog), Integer.toString(id)};
        }
    }

    record Entry(Key key, long topic, int date, int layer, byte[] data, String text, long sender, String media, Deletion deletion) {
        Entry(Key key, long topic, int date, int layer, byte[] data, String text, long sender, String media) {
            this(key,topic,date,layer,data,text,sender,media,null);
        }
    }
    record Deletion(long deletedAt, String deletedHow, long deletedAfter, boolean own, Integer readState,long actor) {
        static Deletion from(Cursor c,int offset) {
            return new Deletion(c.getLong(offset),c.getString(offset+1),c.getLong(offset+2),c.getInt(offset+3)==1,
                    c.isNull(offset+4) ? null : c.getInt(offset+4),c.getLong(offset+5));
        }
    }
    record Version(int date, String text, byte[] data, String attachment, String filename) {}
    private static final String MATCH = "account=? AND dialog=? AND mid=?";
    private final File file;
    final SQLiteDatabase db;
    private boolean backedUp;

    MemoStore(File file) {
        this.file = file;
        try {
            db = SQLiteDatabase.openDatabase(file.getPath(), null,
                    SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING,
                    damaged -> backup(new SQLiteException("Corrupt memo database")));
            try {
                migrate();
            } catch (RuntimeException e) {
                db.close();
                throw e;
            }
        } catch (SQLiteException e) {
            backup(e);
            throw e;
        }
    }

    private void migrate() {
        if (db.getVersion() > 10) throw new SQLiteException("Unsupported memo database version");
        if (db.getVersion() == 10) return;
        db.beginTransaction();
        try {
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
            // Older edits use body in the primary key. Two file replacements can have identical captions and timestamps.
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
            if (db.getVersion()<6) {
                db.execSQL("ALTER TABLE deleted ADD COLUMN searchable TEXT");
                db.execSQL("CREATE INDEX chat_search ON deleted(account,dialog,date DESC,mid DESC)");
                db.execSQL("CREATE INDEX pending_search ON deleted(account) WHERE searchable IS NULL");
            }
            db.execSQL("CREATE TABLE IF NOT EXISTS chat_copies(account INTEGER NOT NULL, peer INTEGER NOT NULL, title TEXT NOT NULL, stamp INTEGER NOT NULL, state TEXT NOT NULL, mode TEXT NOT NULL, protected INTEGER NOT NULL, expected INTEGER NOT NULL, cursor INTEGER NOT NULL, PRIMARY KEY(account,peer))");
            db.execSQL("CREATE TABLE IF NOT EXISTS chat_copy_items(account INTEGER NOT NULL, peer INTEGER NOT NULL, mid INTEGER NOT NULL, stamp INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(account,peer,mid))");
            db.execSQL("CREATE TABLE IF NOT EXISTS post_comments(account INTEGER,dialog INTEGER,mid INTEGER,discussion INTEGER,cid INTEGER,stamp INTEGER,author TEXT,body TEXT,edited INTEGER,PRIMARY KEY(account,dialog,mid,discussion,cid))");
            db.execSQL("CREATE TABLE IF NOT EXISTS message_notes(account INTEGER NOT NULL,dialog INTEGER NOT NULL,mid INTEGER NOT NULL,note TEXT NOT NULL DEFAULT '',remind_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account,dialog,mid))");
            db.execSQL("CREATE INDEX IF NOT EXISTS pending_notes ON message_notes(remind_at)");
            db.execSQL("CREATE INDEX IF NOT EXISTS comment_order ON post_comments(account,dialog,mid,stamp,cid,discussion)");
            if (db.getVersion()<9) db.execSQL("ALTER TABLE edit_versions ADD COLUMN origin TEXT");
            db.setVersion(10);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized void backup(SQLiteException error) {
        Log.e("Normagram", "Memo database error", error);
        if (backedUp) return;
        String prefix = file + ".backup-" + System.currentTimeMillis();
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            File source = new File(file + suffix);
            if (!source.exists()) continue;
            try (FileInputStream in = new FileInputStream(source);
                 FileOutputStream out = new FileOutputStream(prefix + suffix)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            } catch (IOException e) {
                Log.e("Normagram", "Cannot back up memo database", e);
                return;
            }
        }
        backedUp = true;
    }

    void actor(Key key,long user) {
        db.execSQL("UPDATE deleted SET actor=? WHERE "+MATCH+" AND actor IS NULL",new Object[]{user,key.account,key.dialog,key.id});
    }

    record Viewed(Key key,int date,byte[] data,long expired) {}

    void opened(Key key,int date,byte[] data) {
        db.execSQL("INSERT OR IGNORE INTO viewed(account,dialog,mid,date,data) VALUES(?,?,?,?,?)",
                new Object[]{key.account,key.dialog,key.id,date,data});
    }

    void expire(Key key,long at) {
        db.execSQL("UPDATE viewed SET expired=? WHERE "+MATCH+" AND expired IS NULL",new Object[]{at,key.account,key.dialog,key.id});
    }

    List<Key> privateFiles(long owner,long dialog) {
        var keys=new ArrayList<Key>();
        try (Cursor c=db.rawQuery("SELECT dialog,mid FROM viewed WHERE account=?"+(dialog==0?"":" AND dialog="+dialog),new String[]{""+owner})) {
            while(c.moveToNext()) keys.add(new Key(owner,c.getLong(0),c.getInt(1)));
        }
        return keys;
    }

    // Before v4 there was no protection flag. Recheck old snapshots lazily, including v4/v5 upgrades.
    private void recheck(Key key) {
        for (String table:new String[]{"deleted","edit_versions"}) {
            var verified=new ArrayList<Long>();
            try (Cursor c=db.rawQuery("SELECT rowid,data FROM "+table+" WHERE "+MATCH+" AND protected=1",key.args())) {
                while (c.moveToNext()) {
                    try {
                        var m=MemoSnapshot.decode(c.getBlob(1),key.account);
                        if (m!=null && m.id==key.id && !(m instanceof org.telegram.tgnet.TLRPC.TL_messageEmpty)
                                && !m.noforwards && m.ttl==0 && m.ttl_period==0 && (m.media==null || m.media.ttl_seconds==0))
                            verified.add(c.getLong(0));
                    } catch (RuntimeException ignored) {}
                }
            }
            for (long id:verified) db.execSQL("UPDATE "+table+" SET protected=0 WHERE rowid=? AND "+MATCH,
                    new Object[]{id,key.account,key.dialog,key.id});
        }
    }

    boolean restricted(Key key) {
        String[] ids=key.args();
        for (String table:new String[]{"deleted","edit_versions","viewed","edits"}) {
            String extra=table.equals("viewed") || table.equals("edits")?"":" AND protected=1";
            try (Cursor c=db.rawQuery("SELECT 1 FROM "+table+" WHERE "+MATCH+extra+" LIMIT 1",ids)) {
                if (c.moveToFirst()) return true;
            }
        }
        return false;
    }

    List<Viewed> viewed(long account,long dialog,int low,int high,boolean active) {
        var rows=new ArrayList<Viewed>();
        try (Cursor c=db.rawQuery("SELECT mid,date,data,expired FROM viewed WHERE account=? AND dialog=? AND mid BETWEEN ? AND ?"+
                (active?"":" AND expired IS NOT NULL"),new String[]{""+account,""+dialog,""+low,""+high})) {
            while (c.moveToNext()) rows.add(new Viewed(new Key(account,dialog,c.getInt(0)),c.getInt(1),c.getBlob(2),c.getLong(3)));
        }
        return rows;
    }

    void observe(long account, long dialog, Iterable<Integer> ids, long now) {
        db.beginTransactionNonExclusive();
        try (var statement = db.compileStatement("INSERT OR REPLACE INTO observed(account,dialog,mid,seen) VALUES(?,?,?,?)")) {
            statement.bindLong(1,account);
            statement.bindLong(2,dialog);
            statement.bindLong(4,now);
            for (int id : ids) {
                statement.bindLong(3,id);
                statement.executeInsert();
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    void save(Entry e, DeletionEvent event, int readState, int edited) {
        save(e,event,readState,edited,false);
    }

    boolean save(Entry e,DeletionEvent event,int readState,int edited,boolean restricted) {
        Key k = e.key;
        long seen = 0;
        if (event.found()) {
            try (Cursor c = db.rawQuery("SELECT seen FROM observed WHERE " + MATCH,k.args())) {
                if (c.moveToFirst()) seen = c.getLong(0);
            }
        }
        Long after = event.after(e.date,edited,seen);
        boolean added=insert("INSERT OR IGNORE INTO deleted(account,dialog,mid,topic,date,layer,data,body,sender,media," +
                        "deletedAt,deletedHow,deletedAfter,deletedByMe,readState,protected,searchable) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                new Object[]{k.account,k.dialog,k.id,e.topic,e.date,e.layer,e.data,e.text,e.sender,e.media,
                        event.at(),event.found() ? "found" : "live",after,event.own() ? 1 : 0,readState,restricted?1:0,SearchText.index(e.text,e.media)});
        db.delete("observed",MATCH,k.args());
        if (added) ArchivePreview.invalidate(k);
        return added;
    }

    Deletion deletion(Key key) {
        try (Cursor c = db.rawQuery("SELECT deletedAt,deletedHow,deletedAfter,deletedByMe,readState,actor FROM deleted WHERE " + MATCH,key.args())) {
            if (!c.moveToFirst()) return null;
            return Deletion.from(c,0);
        }
    }

    ArchiveQuery.Row preview(long owner,long dialog) {
        var rows=list(new ArchiveQuery(owner,false,true,dialog,0,0,0,0,""),0,1,new android.os.CancellationSignal());
        return rows.isEmpty()?null:rows.get(0);
    }

    List<Integer> ids(long account,long dialog,long topic) {
        List<Integer> ids=new ArrayList<>();
        try (Cursor c=db.rawQuery("SELECT mid FROM deleted WHERE account=? AND dialog=?"+
                (topic==0?"":" AND topic="+topic)+" ORDER BY mid DESC",new String[]{""+account,""+dialog})) {
            while (c.moveToNext()) ids.add(c.getInt(0));
        }
        return ids;
    }

    List<Long> peers(ArchiveQuery q,boolean people,android.os.CancellationSignal signal) {
        String select=people?"sender":"dialog";
        String scope=q.dialog()==0?ChatLock.except(q.owner()):"dialog="+q.dialog();
        if (!scope.isEmpty()) scope=" AND "+scope;
        String sql="SELECT DISTINCT "+select+" FROM "+(q.edits()?"edit_versions":"deleted")+" WHERE account=?"+
                scope+" AND "+select+"!=0";
        if (q.edits() && !people) sql+=" UNION SELECT dialog FROM edits WHERE account="+q.owner()+scope;
        List<Long> result=new ArrayList<>();
        try (Cursor c=db.rawQuery(sql,new String[]{Long.toString(q.owner())},signal)) {
            while (c.moveToNext()) result.add(c.getLong(0));
        }
        return result;
    }

    void index(long owner,android.os.CancellationSignal signal) {
        String[] args={Long.toString(owner)};
        while (true) {
            signal.throwIfCanceled();
            var batch=new java.util.LinkedHashMap<Long,String>();
            try (Cursor c=db.rawQuery("SELECT rowid,body,media FROM deleted WHERE account=? AND searchable IS NULL LIMIT 250",args,signal)) {
                while (c.moveToNext()) batch.put(c.getLong(0),SearchText.index(c.getString(1),c.getString(2)));
            }
            if (batch.isEmpty()) return;
            db.beginTransactionNonExclusive();
            try {
                for (var item:batch.entrySet()) db.execSQL("UPDATE deleted SET searchable=? WHERE rowid=? AND account=? AND searchable IS NULL",
                        new Object[]{item.getValue(),item.getKey(),owner});
                db.setTransactionSuccessful();
            } finally {db.endTransaction();}
            if (batch.size()<250) return;
        }
    }

    int countMatches(long owner,long peer,long topic,long sender,String text,android.os.CancellationSignal signal) {
        index(owner,signal);
        String sql="SELECT count(*) FROM deleted WHERE account=? AND dialog=? AND instr(searchable,?)>0"+
                (topic==0?"":" AND topic="+topic)+(sender==0?"":" AND sender="+sender);
        try (Cursor c=db.rawQuery(sql,new String[]{""+owner,""+peer,SearchText.fold(text)},signal)) {
            return c.moveToFirst()?c.getInt(0):0;
        }
    }

    List<ArchiveQuery.Row> find(long owner,long peer,long topic,long sender,String text,int offset,int limit,android.os.CancellationSignal signal) {
        index(owner,signal);
        return new ArchiveQuery(owner,false,true,peer,sender,0,0,0,text).list(db,offset,limit,signal,topic);
    }

    List<ArchiveQuery.Row> list(ArchiveQuery query,int offset,int limit,android.os.CancellationSignal signal) {
        if (!query.edits() && !query.term().isEmpty()) index(query.owner(),signal);
        var rows=query.list(db,offset,limit,signal);
        for (int i=0;i<rows.size();i++) {
            var row=rows.get(i);
            if (!row.protectedContent()) continue;
            signal.throwIfCanceled();
            recheck(row.key());
            if (!restricted(row.key())) rows.set(i,new ArchiveQuery.Row(row.key(),row.sent(),row.event(),row.author(),
                    row.text(),row.media(),row.found(),false));
        }
        return rows;
    }

    private boolean insert(String sql,Object[] values) {
        try (var statement=db.compileStatement(sql)) {
            for (int i=0;i<values.length;i++) android.database.DatabaseUtils.bindObjectToProgram(statement,i+1,values[i]);
            return statement.executeInsert()!=-1;
        }
    }

    List<Entry> page(long account, long dialog, long topic, int first, int last) {
        ArrayList<Entry> result = new ArrayList<>();
        String filter = topic == 0 ? "" : " AND topic=" + topic;
        try (Cursor c = db.rawQuery("SELECT mid,topic,date,layer,data,body,sender,media,deletedAt,deletedHow,deletedAfter,deletedByMe,readState,actor FROM deleted " +
                "WHERE account=? AND dialog=? AND mid BETWEEN ? AND ?" + filter + " ORDER BY mid DESC",
                new String[]{""+account,""+dialog,""+first,""+last})) {
            while (c.moveToNext()) {
                result.add(new Entry(new Key(account,dialog,c.getInt(0)), c.getLong(1), c.getInt(2),
                        c.getInt(3), c.getBlob(4), c.getString(5), c.getLong(6), c.getString(7), Deletion.from(c,8)));
            }
        }
        return result;
    }

    void edit(Key k, int date, String text) {
        db.execSQL("INSERT OR IGNORE INTO edits VALUES(?,?,?,?,?)", new Object[]{k.account,k.dialog,k.id,date,text});
    }

    void snapshot(Key key, int date, String body, byte[] entities, String attachment, String filename, byte[] data) {
        snapshot(key,date,body,entities,attachment,filename,data,0,0,"",false);
    }

    boolean snapshot(Key key,int date,String body,byte[] entities,String attachment,String filename,byte[] data,
                     int sent,long sender,String media,boolean restricted) {
        return insert("INSERT OR IGNORE INTO edit_versions(account,dialog,mid,date,body,entities,attachment,filename,data,sent,sender,media,protected) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",new Object[]{key.account,key.dialog,key.id,date,body,entities,attachment,filename,data,sent,sender,media,restricted?1:0});
    }

    private static final String BOTH = "SELECT account,dialog,mid FROM edits UNION ALL SELECT account,dialog,mid FROM edit_versions";

    java.util.Map<Integer,Integer> counts(long account,long dialog,int low,int high) {
        var counts=new java.util.HashMap<Integer,Integer>();
        String[] args={""+account,""+dialog,""+low,""+high};
        try (Cursor c=db.rawQuery("SELECT mid,count(*) FROM ("+BOTH+") WHERE account=? AND dialog=? AND mid BETWEEN ? AND ? GROUP BY mid",args)) {
            while (c.moveToNext()) counts.put(c.getInt(0),c.getInt(1));
        }
        return counts;
    }

    List<Version> versions(Key key) {
        ArrayList<Version> result = new ArrayList<>();
        String[] args=key.args();
        try (Cursor c = db.rawQuery("SELECT date,body,NULL AS data,'' AS attachment,'' AS filename,rowid AS seq FROM edits WHERE " + MATCH +
                " UNION ALL SELECT date,body,data,attachment,filename,rowid FROM edit_versions WHERE " + MATCH + " ORDER BY date,seq",
                new String[]{args[0],args[1],args[2],args[0],args[1],args[2]})) {
            while (c.moveToNext()) result.add(new Version(c.getInt(0),c.getString(1),c.getBlob(2),c.getString(3),c.getString(4)));
        }
        return result;
    }

    List<Key> restore(long account, long dialog, String ids) {
        String filter = "account=? AND dialog=? AND mid IN (" + ids + ")";
        String[] args = {"" + account, "" + dialog};
        ArrayList<Key> restored = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("SELECT mid FROM deleted WHERE " + filter, args)) {
            while (cursor.moveToNext()) restored.add(new Key(account, dialog, cursor.getInt(0)));
        }
        if (!restored.isEmpty()) db.delete("deleted", filter, args);
        for (Key key:restored) ArchivePreview.invalidate(key);
        return restored;
    }

    void remove(Key key) {
        db.beginTransaction();
        try {
            db.delete("post_comments", MATCH, key.args());
            db.delete("deleted", MATCH, key.args());
            db.delete("viewed",MATCH,key.args());
            ArchivePreview.invalidate(key);
            db.delete("edits", MATCH, key.args());
            db.delete("edit_versions", MATCH, key.args());
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void close() {
        db.close();
    }
}
