package org.telegram.memo;

import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.io.*;
import java.util.*;

final class CopyScan {
    record Item(int id,int date,JSONObject body) {}
    record Page(int count,List<Item> items) {}
    interface Source {
        Page fetch(int offset) throws Exception;
        default void prepare(Item item) throws Exception {}
        default void local() throws Exception {}
        default void progress(int count,int expected) {}
        default void check() throws Exception {}
    }
    final SQLiteDatabase db;
    final long owner,peer;
    final String[] args;
    final File folder;
    final String where="account=? AND peer=?";
    long stamp;
    int cursor,expected,failures,actual;
    String mode;
    boolean restricted,incomplete;
    CopyScan(SQLiteDatabase db,File root,long owner,long peer) {
        this.db=db;this.owner=owner;this.peer=peer;
        args=new String[]{""+owner,""+peer};
        folder=new File(root,"chat_copies/"+owner+"/"+peer);
    }
    void start(String title,String choice,boolean protect,boolean resume) {
        stamp=System.currentTimeMillis()/1000;
        try(var c=db.rawQuery("SELECT stamp,cursor,state,mode,protected,expected FROM chat_copies WHERE "+where,args)) {
            if(c.moveToFirst()) {
                protect|=c.getInt(4)!=0;
                if(resume && choice.equals(c.getString(3)) && Set.of("paused","running").contains(c.getString(2))) {
                    stamp=c.getLong(0);cursor=c.getInt(1);expected=c.getInt(5);
                } else stamp=Math.max(stamp,c.getLong(0)+1);
            }
        }
        restricted=protect;
        mode=protect?"text":choice;
        db.execSQL("INSERT OR REPLACE INTO chat_copies VALUES(?,?,?,?,?,?,?,?,?)",
                new Object[]{owner,peer,title,stamp,"running",mode,protect?1:0,expected,cursor});
    }
    void state(String value) {
        db.execSQL("UPDATE chat_copies SET state=?,cursor=?,expected=? WHERE "+where,
                new Object[]{value,cursor,expected,owner,peer});
    }
    JSONObject get(int id) throws Exception {
        try(var c=db.rawQuery("SELECT payload FROM chat_copy_items WHERE "+where+" AND mid=?",new String[]{args[0],args[1],Integer.toString(id)})) {
            return c.moveToFirst()?new JSONObject(c.getString(0)):null;
        }
    }
    void put(Item item) throws Exception {
        JSONObject body=item.body(),old=get(item.id());
        if(old!=null) {
            if(!body.has("versions") && old.has("versions")) body.put("versions",old.get("versions"));
            if(!restricted && !body.has("file") && !old.optBoolean("ephemeral") && old.has("file") && old.optString("asset").equals(body.optString("asset")))
                body.put("file",old.get("file"));
        }
        db.execSQL("INSERT OR REPLACE INTO chat_copy_items VALUES(?,?,?,?,?)",
                new Object[]{owner,peer,item.id(),item.date(),body.toString()});
    }
    int scalar(String expression) {
        try(var c=db.rawQuery("SELECT "+expression+" FROM chat_copy_items WHERE "+where,args)) {
            c.moveToFirst();return c.getInt(0);
        }
    }
    File file(String name) throws IOException {
        if(!name.matches("[a-zA-Z0-9_-]+(\\.[a-zA-Z0-9_-]+)*")) throw new IOException();
        File f=new File(folder,name);
        if(!folder.getCanonicalFile().equals(f.getCanonicalFile().getParentFile())) throw new IOException();
        return f;
    }
    private int pass(Source src,int offset,int stop,String mark) throws Exception {
        int top=0,count=0;
        while(true) {
            src.check();
            Page p=src.fetch(offset);
            if(offset==0) expected=p.count;
            if(p.items.isEmpty()) break;
            int next=offset;
            boolean reached=false;
            List<Item> rows=new ArrayList<>();
            for(Item item:p.items) {
                src.check();
                if(item.id<=0 || next!=0 && item.id>=next) throw new IOException("history order");
                next=item.id;
                if(top==0) top=next;
                if(next<=stop) {reached=true;break;}
                item.body.put("scan",""+stamp);
                if(!mark.equals(""+stamp)) item.body.put("audit",mark);
                src.prepare(item);
                rows.add(item);
            }
            src.check();
            db.beginTransaction();
            try {
                for(Item item:rows) put(item);
                if(stop==0 && mark.equals(""+stamp)) cursor=next;
                state("running");
                db.setTransactionSuccessful();
            } finally {db.endTransaction();}
            count+=rows.size();
            src.progress(count,expected);
            if(reached) break;
            offset=next;
        }
        return top;
    }
    private boolean missing(JSONObject body) throws Exception {
        String name=body.optString("file");
        if(!name.isEmpty()) {
            File f=file(name);
            if(!f.isFile() || f.length()==0 || f.length()!=body.optLong("stored",f.length())) return true;
            try(FileInputStream in=new FileInputStream(f)) {if(in.read()<0) return true;}
        }
        return body.optBoolean("missing");
    }
    void requirePrevious(String state) throws IOException {
        if(!"ready".equals(state))throw new IOException("incomplete older group");
    }
    String run(Source src,Runnable verified) throws Exception {
        try {
            int boundary=cursor==0?0:scalar("max(mid)");
            pass(src,cursor,0,""+stamp);
            if(boundary>0) pass(src,0,boundary,""+stamp);
            src.local();
            // A second traversal detects removals even if a new arrival kept the count unchanged.
            String mark=stamp+"v"+UUID.randomUUID();
            int high=pass(src,0,0,mark);
            boolean stable=false;
            for(int n=0;n<5;n++) {
                src.check();
                Page head=src.fetch(0);
                expected=head.count;
                int latest=head.items.isEmpty()?0:head.items.get(0).id;
                if(latest==high) {stable=true;break;}
                if(latest<high) {high=pass(src,0,0,mark=UUID.randomUUID().toString());continue;}
                high=pass(src,0,high,mark);
            }
            for(int attempt=0;;attempt++) {
                failures=0;
                int live=0,read=0,total=scalar("count(*)");
                boolean missing=false;
                int last=Integer.MIN_VALUE;
                while(read<total) {
                    src.check();
                    try(var c=db.rawQuery("SELECT mid,stamp,payload FROM chat_copy_items WHERE "+where+" AND mid>"+last+" ORDER BY mid LIMIT 100",args)) {
                        if(!c.moveToFirst()) throw new IOException("short read");
                        do {
                            last=c.getInt(0);read++;
                            JSONObject body=new JSONObject(c.getString(2));
                            if(last>0 && !mark.equals(body.optString("audit"))) body.put("deleted",true);
                            if(last>0 && !body.optBoolean("deleted")) live++;
                            if(missing(body)) {missing=true;failures++;}
                            JSONArray versions=body.optJSONArray("versions");
                            if(versions!=null) for(int i=0;i<versions.length();i++) if(missing(versions.getJSONObject(i))) {missing=true;failures++;}
                            if(last>0 && body.optBoolean("deleted") && !mark.equals(body.optString("audit"))) put(new Item(last,c.getInt(1),body));
                        } while(c.moveToNext());
                    }
                }
                src.check();
                if(read!=total || scalar("count(*)")!=total) throw new IOException("count");
                actual=live;cursor=0;
                Page finalHead=src.fetch(0);
                int newest=finalHead.items.isEmpty()?0:finalHead.items.get(0).id;
                if(stable && newest!=high && attempt<4) {
                    if(newest>high) high=pass(src,0,high,mark);
                    else high=pass(src,0,0,mark=UUID.randomUUID().toString());
                    continue;
                }
                stable &= high==newest;
                expected=finalHead.count;
                String result=!stable?"paused":missing?"missing":live!=expected || incomplete?"partial":"ready";
                state(result);
                src.check();
                if("ready".equals(result)) verified.run();
                return result;
            }
        } catch(Exception e) {state("paused");throw e;}
    }
}
