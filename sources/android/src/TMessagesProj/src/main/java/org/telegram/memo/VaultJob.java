package org.telegram.memo;
import org.telegram.tlgen.*;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Runs history transfer, weekly copies and the database check outside the interface. */
public final class VaultJob {
    record Health(int records,int missing) {}

    static final DispatchQueue queue=new DispatchQueue("normaVault");
    static final String FOLDER="weekly_folder",LAST="weekly_last",SIZE="weekly_size",FAILED="weekly_failed";
    private static final String COPY="Normagram-weekly-\\d{8}-\\d{6}\\.normagram(\\.bin)?",MIME="application/octet-stream";
    private static final long DAY=86400000;
    private static final int KEEP=3;
    private static boolean swept;

    private static final class Live implements MacFormat.Peers {
        private final Map<Long,TLObject> known=new HashMap<>();

        private TLObject peer(long dialog) {
            return known.computeIfAbsent(dialog,id->{
                for (int slot=0;slot<UserConfig.MAX_ACCOUNT_COUNT;slot++) {
                    if (Memo.account(slot)==0) continue;
                    var controller=MessagesController.getInstance(slot);
                    TLObject found=id>0?controller.getUser(id):controller.getChat(-id);
                    if (found==null) found=id>0?MessagesStorage.getInstance(slot).getUserSync(id):MessagesStorage.getInstance(slot).getChatSync(-id);
                    if (found!=null) return found;
                }
                return new TLGen_Null();
            });
        }

        @Override public boolean channel(long dialog) {return !(peer(dialog) instanceof TLGen_Chat chat) || ChatObject.isChannel(chat);}

        private final Map<Long,Boolean> personal=new HashMap<>();

        private boolean personal(int slot,long user) {
            var loaded=MessagesController.getInstance(slot).getUserFull(user);
            if (loaded!=null) return MessagesController.getInstance(slot).isUserNoForwards(loaded);
            return personal.computeIfAbsent(user,id->{
                var storage=MessagesStorage.getInstance(slot);
                var saved=new java.util.concurrent.FutureTask<>(()->storage.loadUserInfos(new HashSet<>(Set.of(id))));
                storage.getStorageQueue().postRunnable(saved);
                try {
                    var found=saved.get(10,java.util.concurrent.TimeUnit.SECONDS);
                    // Never opened profiles have no record; the ban itself always arrives with one.
                    return !found.isEmpty() && MessagesController.getInstance(slot).isUserNoForwards(found.get(0));
                } catch (Exception e) {
                    FileLog.e(e);
                    return true;
                }
            });
        }

        @Override public boolean restricted(long owner,long dialog) {
            for (int slot=0;slot<UserConfig.MAX_ACCOUNT_COUNT;slot++) {
                if (Memo.account(slot)!=owner) continue;
                if (dialog>0) return personal(slot,dialog);
                return (!(peer(dialog) instanceof TLGen_Chat chat) || chat.min || chat.noforwards);
            }
            return true;
        }

        @Override public String name(long owner,long dialog) {
            var found=peer(dialog);
            return found instanceof TLGen_User user?UserObject.getUserName(user):found instanceof TLGen_Chat chat?chat.title:"";
        }
    }

    private static int slot(long owner) {
        for (int slot=0;slot<UserConfig.MAX_ACCOUNT_COUNT;slot++) if (Memo.account(slot)==owner) return slot;
        return UserConfig.selectedAccount;
    }

    private static Vault vault(Runnable check) {return new Vault(Memo.store(),Memo.directory(),check);}

    static void remove(File file) {
        File[] children=file.listFiles();
        if (children!=null) for (File child:children) remove(child);
        if (file.exists() && !file.delete()) FileLog.e("Cannot remove "+file.getName());
    }

    private static File stage(String name) throws IOException {
        File stage=new File(Memo.directory(),name);
        remove(stage);
        if (!stage.mkdirs()) throw new IOException("Cannot prepare transfer");
        return stage;
    }

    static void save(OutputStream out,String password,Runnable check) throws Exception {
        File stage=stage("transfer-save");
        try {
            File plain=new File(stage,"history");
            vault(check).create(plain,true,!password.isEmpty(),new Live(),VaultJob::slot);
            try (var in=new FileInputStream(plain)) {
                if (!password.isEmpty()) Crypt.seal(in,out,password,check);
                else copy(in,out,check);
            }
        } finally {remove(stage);}
    }

    private static void copy(InputStream in,OutputStream out,Runnable check) throws IOException {
        byte[] buffer=new byte[1048576];
        for (int n;(n=in.read(buffer))!=-1;) {
            check.run();
            out.write(buffer,0,n);
        }
    }

    static Vault.Plan open(InputStream in,String password,Runnable check) throws Exception {
        File plain=new File(stage("transfer-restore"),"history");
        try (var out=new FileOutputStream(plain)) {Crypt.open(in,out,password,check);}
        return vault(check).inspect(plain);
    }

    static Vault.Summary merge(Vault.Plan plan,Runnable check) throws Exception {
        File before=new File(Memo.directory(),"before-restore.normagram"),fresh=new File(plan.source().getParentFile(),"before");
        vault(check).create(fresh,false,false,new Live(),VaultJob::slot);
        if (before.exists() && !before.delete() || !fresh.renameTo(before)) throw new IOException("Cannot keep the current history");
        var done=vault(check).merge(plan,plan.source().getParentFile());
        reload();
        return done;
    }

    private static void reload() {
        ArchivePreview.clear();
        MemoMedia.resetFull();
        ChatLock.reread();
        Notes.loaded.clear();
        for (int slot=0;slot<UserConfig.MAX_ACCOUNT_COUNT;slot++) Notes.load(Memo.account(slot));
        Memo.read(store->{
            try (Cursor c=store.db.rawQuery("SELECT account,dialog,mid,remind_at FROM message_notes WHERE remind_at>"+System.currentTimeMillis()/1000,null)) {
                while (c.moveToNext()) Notes.schedule(ApplicationLoader.applicationContext,new MemoStore.Key(c.getLong(0),c.getLong(1),c.getInt(2)),c.getLong(3));
            }
            return true;
        },false);
        AndroidUtilities.runOnUIThread(()->{
            for (int slot=0;slot<UserConfig.MAX_ACCOUNT_COUNT;slot++)
                if (Memo.account(slot)!=0) NotificationCenter.getInstance(slot).postNotificationName(NotificationCenter.dialogsNeedReload);
        });
    }

    static Health health(Runnable check) throws IOException {
        var store=Memo.store();
        String state=DatabaseUtils.stringForQuery(store.db,"PRAGMA quick_check(1)",null);
        if (!"ok".equals(state)) {
            store.backup(new SQLiteException(state));
            throw new IOException(state);
        }
        long records=0;
        for (String table:new String[]{"deleted","edits","edit_versions","message_notes","chat_copy_items"}) records+=DatabaseUtils.queryNumEntries(store.db,table);
        int missing=0;
        try (Cursor c=store.db.rawQuery("SELECT account,dialog,mid FROM deleted WHERE media<>''",null)) {
            while (c.moveToNext()) {
                check.run();
                if (!MemoMedia.file(new MemoStore.Key(c.getLong(0),c.getLong(1),c.getInt(2))).isFile()) missing++;
            }
        }
        return new Health((int)Math.min(Integer.MAX_VALUE,records),missing);
    }

    static void folder(Uri tree) {
        var context=ApplicationLoader.applicationContext;
        var prefs=ChatLock.local();
        String old=prefs.getString(FOLDER,"");
        int access=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if (tree!=null) context.getContentResolver().takePersistableUriPermission(tree,access);
        if (!old.isEmpty() && (tree==null || !old.equals(tree.toString()))) {
            try {context.getContentResolver().releasePersistableUriPermission(Uri.parse(old),access);}
            catch (SecurityException e) {FileLog.e(e);}
        }
        prefs.edit().putString(FOLDER,tree==null?"":tree.toString()).remove(LAST).remove(SIZE).remove(FAILED).apply();
    }

    public static void resume() {
        if (!swept) queue.postRunnable(()->{for (String name:new String[]{"transfer-save","transfer-restore"}) remove(new File(Memo.directory(),name));});
        swept=true;
        var prefs=ChatLock.local();
        long now=System.currentTimeMillis();
        if (prefs.getString(FOLDER,"").isEmpty() || now-prefs.getLong(LAST,0)<7*DAY || now-prefs.getLong(FAILED,0)<DAY/4) return;
        prefs.edit().putLong(FAILED,now).apply();
        queue.postRunnable(()->weekly(()->{}),15000);
    }

    static boolean weekly(Runnable check) {
        var prefs=ChatLock.local();
        Context context=ApplicationLoader.applicationContext;
        ContentResolver files=context.getContentResolver();
        String folder=prefs.getString(FOLDER,"");
        if (folder.isEmpty()) return false;
        Uri created=null;
        try {
            Uri tree=Uri.parse(folder),root=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
            String name="Normagram-weekly-"+new SimpleDateFormat("yyyyMMdd-HHmmss",Locale.ROOT).format(new Date())+".normagram";
            created=DocumentsContract.createDocument(files,root,MIME,name);
            if (created==null) throw new IOException("Cannot create a copy");
            long[] size={0};
            try (var out=files.openOutputStream(created,"wt");var counted=new FilterOutputStream(out) {
                @Override public void write(byte[] data,int from,int count) throws IOException {out.write(data,from,count);size[0]+=count;}
            }) {save(counted,"",check);}
            prefs.edit().putLong(LAST,System.currentTimeMillis()).putLong(SIZE,size[0]).remove(FAILED).apply();
            prune(files,tree);
            return true;
        } catch (Exception e) {
            FileLog.e(e);
            prefs.edit().putLong(FAILED,System.currentTimeMillis()).apply();
            discard(created);
            return false;
        }
    }

    static void discard(Uri document) {
        if (document==null) return;
        try {DocumentsContract.deleteDocument(ApplicationLoader.applicationContext.getContentResolver(),document);}
        catch (Exception e) {FileLog.e(e);}
    }

    static List<String> outdated(Collection<String> names) {
        var copies=new ArrayList<String>();
        for (String name:names) if (name.matches(COPY)) copies.add(name);
        copies.sort(Comparator.reverseOrder());
        return copies.subList(Math.min(KEEP,copies.size()),copies.size());
    }

    private static void prune(ContentResolver files,Uri tree) throws Exception {
        var ids=new HashMap<String,String>();
        try (Cursor c=files.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree)),
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_DOCUMENT_ID},null,null,null)) {
            while (c!=null && c.moveToNext()) ids.put(c.getString(0),c.getString(1));
        }
        for (String name:outdated(ids.keySet())) DocumentsContract.deleteDocument(files,DocumentsContract.buildDocumentUriUsingTree(tree,ids.get(name)));
    }

    private VaultJob() {}
}
