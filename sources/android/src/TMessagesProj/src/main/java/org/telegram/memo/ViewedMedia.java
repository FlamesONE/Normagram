package org.telegram.memo;

import android.net.Uri;
import android.text.TextUtils;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.FileDataSource;
import org.telegram.messenger.*;
import org.telegram.messenger.secretmedia.ExtendedDefaultDataSource;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ChatActivity;
import java.io.*;
import java.util.*;

public final class ViewedMedia {
    static boolean eligible(boolean enabled,long dialog,TLRPC.Message message) {
        if (!enabled || !DialogObject.isUserDialog(dialog) || !(message instanceof TLRPC.TL_message)
                || message instanceof TLRPC.TL_message_secret || message instanceof TLRPC.TL_message_secret_layer72
                || message.id<=0 || message.media==null || message.media.ttl_seconds<=0 || message.memoLocalFile!=null
                || message.peer_id==null || message.peer_id.user_id==0 || DialogObject.isEncryptedDialog(message.dialog_id)) return false;
        if (message.media instanceof TLRPC.TL_messageMediaPhoto) return message.media.photo instanceof TLRPC.TL_photo;
        return message.media instanceof TLRPC.TL_messageMediaDocument && message.media.document instanceof TLRPC.TL_document &&
                (MessageObject.isVideoMessage(message) || MessageObject.isRoundVideoMessage(message) || MessageObject.isVoiceMessage(message));
    }

    public static CharSequence timer(CharSequence time) {
        var text=new android.text.SpannableStringBuilder("  ").append(time);
        var drawable=androidx.core.content.ContextCompat.getDrawable(ApplicationLoader.applicationContext,R.drawable.msg_autodelete);
        if (drawable==null) return time;
        drawable=drawable.mutate();
        int size=AndroidUtilities.dp(14);
        drawable.setBounds(0,0,size,size);
        text.setSpan(new android.text.style.ImageSpan(drawable,android.text.style.ImageSpan.ALIGN_BASELINE) {
            @Override public void draw(android.graphics.Canvas canvas,CharSequence value,int start,int end,float x,int top,int y,int bottom,android.graphics.Paint paint) {
                getDrawable().setTint(paint.getColor());
                super.draw(canvas,value,start,end,x,top,y,bottom,paint);
            }
        },0,1,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    static boolean empty(TLRPC.Message m) {
        return m!=null && m.media!=null && m.media.ttl_seconds>0 &&
                (m.media instanceof TLRPC.TL_messageMediaPhoto && (m.media.photo==null || m.media.photo instanceof TLRPC.TL_photoEmpty)
                || m.media instanceof TLRPC.TL_messageMediaDocument && (m.media.document==null || m.media.document instanceof TLRPC.TL_documentEmpty));
    }

    static File file(MemoStore.Key key) {
        return new File(Memo.directory(),key.account()+"_"+key.dialog()+"_"+key.id()+".once");
    }

    public static void opened(MessageObject obj) {
        if (obj==null || obj.memoExpiredAt>0 || !eligible(ChatOptions.on("save_view_once"),obj.getDialogId(),obj.messageOwner)) return;
        int slot=obj.currentAccount;
        long owner=Memo.account(slot);
        if (owner==0) return;
        var key=new MemoStore.Key(owner,obj.getDialogId(),obj.getId());
        byte[] data;
        try {data=EditContent.snapshot(obj.messageOwner);}
        catch (RuntimeException error) {FileLog.e(error);return;}
        String path=obj.messageOwner.attachPath;
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(()->{
            if (owner!=Memo.account(slot) || !ChatOptions.on("save_view_once")) return;
            try {
                var original=MemoSnapshot.decode(data,owner);
                original.attachPath=path;
                save(slot,key,original,data);
            } catch (RuntimeException e) {FileLog.e(e);}
        });
    }

    public static void expire(int slot,long dialog,TLRPC.Message original) {
        if (!ChatOptions.on("save_view_once") || !DialogObject.isUserDialog(dialog) || original==null || original.id<=0) return;
        long owner=Memo.account(slot);
        if (owner==0 || DialogObject.isEncryptedDialog(original.dialog_id)) return;
        var key=new MemoStore.Key(owner,dialog,original.id);
        try {
            if (original.out && eligible(true,dialog,original)) save(slot,key,original,EditContent.snapshot(original));
        } catch (RuntimeException error) {FileLog.e(error);}
        if (file(key).isFile()) Memo.read(db->{db.expire(key,Memo.now(slot));return true;},false);
    }

    private static void save(int slot,MemoStore.Key key,TLRPC.Message message,byte[] data) {
        if (!eligible(true,key.dialog(),message)) return;
        File target=file(key);
        if (target.isFile()) return;
        FileLoader loader=FileLoader.getInstance(slot);
        File source=loader.getPathToMessage(message);
        if (!source.isFile()) source=new File(source+".enc");
        if (!source.isFile() && message.media.document!=null) {
            source=loader.getPathToAttach(message.media.document);
            if (!source.isFile()) source=new File(source+".enc");
        }
        if (!source.isFile() && !TextUtils.isEmpty(message.attachPath)) source=new File(message.attachPath);
        if (!source.isFile() || source.length()==0) return;
        if (message.media.document!=null && source.length()<message.media.document.size) return;
        long available=Memo.settings().mediaLimitMb()*1048576L;
        if (available>0) {
            var files=Memo.directory().listFiles((dir,name)->name.endsWith(".media") || name.endsWith(".once"));
            if (files!=null) for (var f:files) available-=f.length();
            if (source.length()>available) {MemoMedia.markFull();return;}
        }
        if (!Memo.read(db->{db.opened(key,message.date,data);return true;},false)) return;
        File temp=new File(target+".part");
        try {
            copy(source,temp);
            if (key.account()!=Memo.account(slot) || !ChatOptions.on("save_view_once")) return;
            if (!temp.renameTo(target)) throw new IOException("Cannot commit media");
        } catch(Exception e) {FileLog.e(e);}
        finally {if (temp.exists() && !temp.delete()) FileLog.e("Could not discard incomplete media");}
    }

    @androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
    static void copy(File source,File target) throws IOException {
        var input=new ExtendedDefaultDataSource(ApplicationLoader.applicationContext,new FileDataSource(),null);
        try (var out=new FileOutputStream(target)) {
            long expected=input.open(new DataSpec(Uri.fromFile(source)));
            byte[] block=new byte[65536];
            long size=0;
            for (int n;(n=input.read(block,0,block.length))>0;) {
                out.write(block,0,n);
                size+=n;
            }
            if (size==0 || expected>=0 && size!=expected) throw new EOFException();
        } finally {input.close();}
    }

    static MessageObject restore(int slot,MemoStore.Viewed row) {
        var key=row.key();
        File local=file(key);
        if (!local.isFile() || row.expired()==0) return null;
        try {
            var m=MemoSnapshot.decode(row.data(),key.account());
            if (!eligible(true,key.dialog(),m)) return null;
            m.dialog_id=key.dialog();
            m.id=key.id();
            m.memoLocalFile=local;
            m.attachPath=local.getAbsolutePath();
            m.noforwards=true;
            m.media_unread=m.unread=m.mentioned=false;
            m.ttl=m.media.ttl_seconds;
            m.destroyTime=0;
            m.destroyTimeMillis=0;
            MessageObject obj=new MessageObject(slot,m,true,false);
            obj.memoExpiredAt=row.expired();
            obj.mediaExists=obj.attachPathExists=true;
            return obj;
        } catch(RuntimeException e) {FileLog.e(e);return null;}
    }

    static void merge(int slot,long owner,long dialog,MemoHistory.Bounds range,List<MessageObject> live,
                      List<MessageObject> saved,Set<Integer> replaced) {
        if (!ChatOptions.on("save_view_once") || !DialogObject.isUserDialog(dialog)) return;
        var rows=Memo.read(db->db.viewed(owner,dialog,range.low(),range.high(),true),List.<MemoStore.Viewed>of());
        if (rows.isEmpty()) return;
        Map<Integer,MessageObject> current=new HashMap<>();
        for (var obj:live) current.put(obj.getId(),obj);
        for (var row:rows) {
            int id=row.key().id();
            var obj=current.get(id);
            if (row.expired()==0 && (obj==null || !empty(obj.messageOwner))) continue;
            var item=row;
            if (row.expired()==0) {
                int now=Memo.now(slot);
                Memo.read(db->{db.expire(row.key(),now);return true;},false);
                item=new MemoStore.Viewed(row.key(),row.date(),row.data(),now);
            }
            var copy=restore(slot,item);
            if (copy==null || ArchiveUndo.pending(row.key())) continue;
            if (replaced.contains(id)) saved.removeIf(m->m.getId()==id);
            saved.add(copy);
            replaced.add(id);
        }
    }

    public static void refresh(ChatActivity chat,TLRPC.Message expired,MessageObject current) {
        if (!ChatOptions.on("save_view_once") || !empty(expired) || !DialogObject.isUserDialog(chat.getDialogId())) return;
        int slot=chat.getCurrentAccount(),id=expired.id;
        long owner=Memo.account(slot),dialog=chat.getDialogId();
        chat.getMessagesStorage().getStorageQueue().postRunnable(()->{
            var rows=Memo.read(db->db.viewed(owner,dialog,id,id,false),List.<MemoStore.Viewed>of());
            if (rows.isEmpty()) return;
            MessageObject copy=restore(slot,rows.get(0));
            if (copy!=null) AndroidUtilities.runOnUIThread(()->{
                if (chat.getParentActivity()==null || owner!=Memo.account(slot) || !ChatOptions.on("save_view_once")
                        || current.getId()!=id || current.getDialogId()!=dialog || !empty(current.messageOwner)) return;
                current.messageOwner=copy.messageOwner;
                current.memoExpiredAt=copy.memoExpiredAt;
                current.forceExpired=false;
                current.forceUpdate=true;
                current.mediaExists=current.attachPathExists=true;
                current.updateMessageText();
                current.generateThumbs(false);
                current.setType();
                chat.updateMessages(new ArrayList<>(List.of(current)),true);
            });
        });
    }

    public static void menu(ChatActivity host,MessageObject obj,Runnable removed) {
        var key=new MemoStore.Key(Memo.account(obj.currentAccount),obj.getDialogId(),obj.getId());
        host.showDialog(new org.telegram.ui.ActionBar.AlertDialog.Builder(host.getContext())
                .setItems(new String[]{LocaleController.getString(R.string.NormaMessageTools),LocaleController.getString(R.string.NormaLogRemove)},
                        (d,i)->{
                            if (i==0) MessageInfo.open(host,obj);
                            else {
                                removed.run();
                                ArchiveUndo.hide(host,List.of(key),()->host.presentFragment(new ChatActivity(new android.os.Bundle(host.getArguments())),true));
                            }
                        }).create());
    }

    static void remove(MemoStore.Key key) {
        File local=file(key);
        if (local.exists() && !local.delete()) FileLog.e("Could not delete expired media");
    }
}
