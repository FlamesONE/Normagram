package org.telegram.memo;

import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;
import android.test.AndroidTestCase;
import android.util.Log;
import java.io.File;
import java.util.Arrays;

public final class PerfTest extends AndroidTestCase {
    private void measure(String name, Runnable work) {
        work.run();
        long[] times = new long[7];
        for (int i=0;i<times.length;i++) {
            long start=System.nanoTime();
            work.run();
            times[i]=(System.nanoTime()-start)/1000;
        }
        Arrays.sort(times);
        Log.i("NormaPerf",name+" us="+times[3]);
    }

    public void testArchive() throws Exception {
        File dir=new File(getContext().getCacheDir(),"perf-"+System.nanoTime());
        assertTrue(dir.mkdir());
        File file=new File(dir,"memo.db");
        try (var store=new MemoStore(file)) {
            var db=store.db;
            db.execSQL("WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<100000) "+
                    "INSERT INTO deleted(account,dialog,mid,date,deletedAt,data,body,media,searchable) "+
                    "SELECT 42,i%100+1,i,i,i+10,zeroblob(128),'hello',CASE WHEN i%7=0 THEN 'video/mp4' ELSE '' END,'hello' FROM n");
            db.execSQL("INSERT INTO edit_versions(account,dialog,mid,date,body,entities,attachment,data) "+
                    "SELECT account,dialog,mid,date,body,x'','',data FROM deleted WHERE mid<=10000");
            for(String sql:new String[]{"SELECT mid FROM deleted WHERE account=42 AND dialog=40 ORDER BY deletedAt DESC,dialog,mid DESC LIMIT 40",
                    "SELECT mid FROM edit_versions WHERE account=42 ORDER BY date DESC,dialog,mid DESC",
                    "SELECT mid FROM deleted WHERE account=42 ORDER BY deletedAt DESC,dialog,mid DESC LIMIT 40"}) {
                try(var c=db.rawQuery("EXPLAIN QUERY PLAN "+sql,null)) {
                    while(c.moveToNext()) Log.i("NormaPerf",c.getString(3));
                }
            }
            var signal=new CancellationSignal();
            for(var q:new ArchiveQuery[]{new ArchiveQuery(42,false,false,40,0,0,0,0,""),
                    new ArchiveQuery(42,false,false,0,0,3,0,0,""),
                    new ArchiveQuery(42,false,false,0,0,0,500,700,""),
                    new ArchiveQuery(42,true,false,0,0,0,0,0,"")}) {
                measure("peer="+q.dialog()+" type="+q.type()+" from="+q.from()+" edits="+q.edits(),
                        ()->assertEquals(40,q.list(db,0,40,signal).size()));
            }
            var scan=new CopyScan(db,dir,42,10);
            db.execSQL("INSERT INTO chat_copy_items SELECT account,10,mid,date,'{}' FROM deleted WHERE mid<=1000");
            measure("copy",()->{try{for(int i=1;i<=1000;i++)assertNotNull(scan.get(i));}catch(Exception e){throw new RuntimeException(e);}});
        } finally {
            SQLiteDatabase.deleteDatabase(file);
            assertTrue(dir.delete());
        }
    }

    public void testSeconds() throws Exception {
        var old=MemoPrefs.data();
        try {
            MemoPrefs.save(new org.json.JSONObject(old.toString()).put("show_seconds",true));
            measure("seconds",()->{for(int i=0;i<2000;i++)assertTrue(ChatOptions.time(1700000000+i).length()>=7);});
        } finally {MemoPrefs.save(old);}
    }

    public void testSettings() throws Exception {
        var prefs=getContext().getSharedPreferences("memo",0);
        String old=prefs.getString("history",null);
        try {
            MemoSettings.importJson(getContext(),MemoSettings.DEFAULT.exportJson());
            measure("settings",()->{for(int i=0;i<10000;i++)assertTrue(Memo.settings().saveDeleted());});
        } finally {prefs.edit().putString("history",old).commit();}
    }
}
