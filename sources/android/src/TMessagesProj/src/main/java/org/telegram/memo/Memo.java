package org.telegram.memo;
import org.telegram.tlgen.*;

import android.database.sqlite.SQLiteException;
import android.text.TextUtils;
import android.util.Log;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Memo {
    private static MemoStore archive;

    static File directory() {
        return new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), "memo");
    }

    static MemoSettings settings() {
        return MemoSettings.read(ApplicationLoader.applicationContext);
    }

    static long account(int slot) {
        return UserConfig.getInstance(slot).getClientUserId();
    }

    static synchronized MemoStore store() {
        if (archive == null) {
            File dir = directory();
            if (!dir.isDirectory() && !dir.mkdirs()) throw new SQLiteException("Cannot create archive directory");
            archive = new MemoStore(new File(dir, "memo.db"));
        }
        return archive;
    }

    interface Read<T> {
        T run(MemoStore db);
    }

    static <T> T read(Read<T> operation, T fallback) {
        try {
            return operation.run(store());
        } catch (SQLiteException e) {
            if (archive != null) archive.backup(e);
            else Log.e("Normagram", "Cannot open memo.db", e);
            return fallback;
        }
    }

    static List<MemoStore.Entry> page(long account, long dialog, long topic, int low, int high) {
        return read(db -> db.page(account, dialog, topic, low, high), Collections.emptyList());
    }

    public static int now(int slot) {
        return ConnectionsManager.getInstance(slot).getCurrentTime();
    }

    private static android.content.SharedPreferences channelDates(int slot) {
        return ApplicationLoader.applicationContext.getSharedPreferences("memo_channels_"+account(slot),0);
    }

    public static int previousChannelDate(int slot,long channel,int pts) {
        long checkpoint = channelDates(slot).getLong(Long.toString(channel),0);
        int savedPts = (int)(checkpoint >>> 32);
        return savedPts > 0 && savedPts <= pts ? (int)checkpoint : 0;
    }

    public static void channelSynced(int slot,long owner,long channel,int pts,int started) {
        if (owner == 0 || account(slot) != owner || pts <= 0) return;
        channelDates(slot).edit().putLong(Long.toString(channel),((long)pts << 32) | (started & 0xffffffffL)).apply();
    }

    public static void queued(int slot, long dialog, List<Integer> ids, boolean timer, boolean found) {
        long owner = account(slot);
        int received = now(slot);
        ArrayList<Integer> copy = new ArrayList<>(ids);
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(() -> {
            if (account(slot) == owner) capture(slot, dialog, copy, timer, found ?
                    DeletionEvent.difference(received,0) : DeletionEvent.live(received,!timer));
        });
    }

    public static void deleted(int slot, long dialog, List<Integer> ids, boolean timer) {
        capture(slot,dialog,ids,timer,DeletionEvent.live(now(slot),false));
    }

    public static void capture(int slot, long dialog, List<Integer> ids, boolean timer, DeletionEvent event) {
        if (!ids.isEmpty()) scan(slot,dialog,"mid IN (" + TextUtils.join(",",ids) + ")",null,timer,event);
    }

    public static void moderator(int slot,TLGen_Chat chat,TLGen_ChannelAdminLogEvent event) {
        if (!(event.action instanceof TLGen_ChannelAdminLogEventAction_channelAdminLogEventActionDeleteMessage action) ||
                !org.telegram.messenger.ChatObject.hasAdminRights(chat) || action.message==null || event.user_id<=0) return;
        var key=new MemoStore.Key(account(slot),-chat.id,action.message.id);
        long actor=event.user_id;
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(()->read(db->{db.actor(key,actor);return true;},false));
    }

    public static void through(int slot, long dialog, int max, DeletionEvent event) {
        if (dialog!=0 && max>0) scan(slot,dialog,"mid <= " + max,null,false,event);
    }

    public static void empty(int slot, long dialog, TLRPC.Message message) {
        if (MessageObject.getPeerId(message.peer_id) != 0) dialog = MessageObject.getPeerId(message.peer_id);
        queued(slot,dialog,Collections.singletonList(message.id),false,true);
    }

    public static void observeUpdates(int slot, List<TLRPC.Message> messages) {
        if (!settings().saveDeleted()) return;
        long owner = account(slot);
        if (owner == 0) return;
        int received = now(slot);
        Map<Long,List<Integer>> peers = new HashMap<>();
        for (var message : messages) {
            if (message.id <= 0 || message instanceof TLRPC.TL_messageEmpty) continue;
            long peer = MessageObject.getDialogId(message);
            if (message.action instanceof TLGen_MessageAction_messageActionHistoryClear && !message.out) {
                MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(()->{
                    if (account(slot)==owner) {
                        through(slot,peer,message.id,DeletionEvent.live(received,false));
                        ChatCopy.cleared(slot,owner,peer);
                    }
                });
                continue;
            }
            if (peer != 0 && !DialogObject.isEncryptedDialog(peer))
                peers.computeIfAbsent(peer, id -> new ArrayList<>()).add(message.id);
        }
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(() -> {
            if (owner != account(slot)) return;
            peers.forEach((peer,ids) -> read(db -> { db.observe(owner,peer,ids,received); return true; },false));
        });
    }

    public static void checkPage(int slot, long dialog, List<TLRPC.Message> messages, int type, long topic) {
        checkPage(slot,dialog,messages,type,topic,DeletionEvent.difference(now(slot),0));
    }

    public static void checkPage(int slot, long dialog, List<TLRPC.Message> messages, int type, long topic, DeletionEvent event) {
        if (messages.isEmpty() || DialogObject.isEncryptedDialog(dialog)) return;
        Map<Integer, TLRPC.Message> live = new HashMap<>();
        Map<Integer, List<TLRPC.Message>> batches = new HashMap<>();
        int first = Integer.MAX_VALUE, last = 0;
        for (TLRPC.Message message : messages) {
            if (message.id <= 0) continue;
            if (message.action instanceof TLGen_MessageAction_messageActionHistoryClear && !message.out) {
                through(slot,dialog,message.id,event);
                continue;
            }
            first = Math.min(first, message.id);
            last = Math.max(last, message.id);
            if (!(message instanceof TLRPC.TL_messageEmpty)) {
                live.putIfAbsent(message.id,message);
                if (live.get(message.id)!=message)
                    batches.computeIfAbsent(message.id,id->new ArrayList<>()).add(message);
            }
        }
        if (last == 0) return;
        int received = now(slot);
        long owner = account(slot);
        if (!live.isEmpty()) {
            if (owner != 0 && settings().saveDeleted())
                read(db -> { db.observe(owner,dialog,live.keySet(),received); return true; },false);
            String ids = TextUtils.join(",", live.keySet());
            List<MemoStore.Key> restored = read(db -> db.restore(account(slot), dialog, ids), Collections.emptyList());
            for (MemoStore.Key key : restored) MemoMedia.remove(key);
        }
        String predicate = type >= 0 && topic == 0 ? "mid BETWEEN " + first + " AND " + last :
                "mid IN (" + TextUtils.join(",", live.keySet()) + ")";
        scan(slot, dialog, predicate, live, false,event);
        MemoSettings prefs=settings();
        if (prefs.saveEdits()) for (var batch:batches.entrySet()) {
            TLRPC.Message prior=live.get(batch.getKey());
            for (var item:batch.getValue()) {
                try {
                    archiveEdit(slot,new MemoStore.Key(owner,dialog,item.id),prior,item,null,prefs);
                } catch (RuntimeException e) { Log.e("Normagram","Cannot archive intermediate edit",e); }
                prior=item;
            }
        }
    }

    public static void differenceEdits(int slot,List<TLRPC.Message> messages) {
        if (!settings().saveEdits()) return;
        Map<Long,Map<Integer,TLRPC.Message>> peers=new HashMap<>();
        for (var message:messages) {
            if (message.id<=0 || message.edit_date<=0 || message instanceof TLRPC.TL_messageEmpty) continue;
            long dialog=MessageObject.getDialogId(message);
            if (dialog!=0 && !DialogObject.isEncryptedDialog(dialog))
                peers.computeIfAbsent(dialog,k->new HashMap<>()).put(message.id,message);
        }
        peers.forEach((peer,items)->scan(slot,peer,"mid IN ("+TextUtils.join(",",items.keySet())+")",items,false,
                DeletionEvent.difference(now(slot),0)));
    }

    private static void archiveEdit(int slot,MemoStore.Key key,TLRPC.Message old,TLRPC.Message next,byte[] raw,MemoSettings prefs) {
        if (key.account()==0 || old.id<=0 || MessageObject.isSecretMedia(old) || MessageObject.isSecretMedia(next)
                || !prefs.saveBots() && bot(slot,old,true) || !EditContent.changed(old,next)) return;
        String attachment=EditContent.attachment(old);
        byte[] data=raw==null ? EditContent.snapshot(old) : raw;
        boolean stored=read(db->{
            return db.snapshot(key,old.edit_date>0 ? old.edit_date : old.date,old.message==null ? "" : old.message,
                    EditContent.entities(old),attachment,MemoMedia.filename(old),data,old.date,MessageObject.getFromChatId(old),MemoMedia.describe(old),old.noforwards || old.ttl>0 || old.ttl_period>0);
        },false);
        if (stored && !old.out) Alerts.changed(slot,key,MessageObject.getFromChatId(old),old.message,true);
        if (stored && prefs.saveMedia() && !attachment.isEmpty()) MemoMedia.version(slot,key,old,prefs.mediaLimitMb()*1048576L);
    }

    private static void scan(int slot, long dialog, String predicate, Map<Integer, TLRPC.Message> live, boolean timer, DeletionEvent event) {
        long owner = account(slot);
        if (owner == 0 || DialogObject.isEncryptedDialog(dialog)) return;
        MemoSettings prefs = settings();
        if (!prefs.saveDeleted() && (live == null || !prefs.saveEdits()) && !ChatOptions.on("save_view_once")) return;
        MessagesStorage storage = MessagesStorage.getInstance(slot);
        SQLiteCursor cursor = null;
        try {
            String peer = dialog == 0 ? "is_channel=0" : "uid=" + dialog;
            cursor = storage.getDatabase().queryFinalized("SELECT uid,mid,data,replydata,read_state,send_state FROM messages_v2 WHERE " + peer + " AND mid>0 AND " + predicate);
            while (cursor.next()) {
                long did = cursor.longValue(0);
                if (DialogObject.isEncryptedDialog(did)) continue;
                int id = cursor.intValue(1);
                TLRPC.Message next = live == null ? null : live.get(id);
                if (next != null && (!prefs.saveEdits() || next.edit_date == 0) && !ViewedMedia.empty(next)) continue;
                boolean disabled=!prefs.saveDeleted() || HistoryOptions.on(slot,did,"disabled");
                if (next==null && disabled && !ChatOptions.on("save_view_once")) continue;
                try {
                    byte[] bytes = cursor.byteArrayValue(2);
                    TLRPC.Message old = MemoSnapshot.decode(bytes, owner);
                    if (old instanceof TLRPC.TL_messageEmpty || old.peer_id == null || old.action instanceof TLGen_MessageAction_messageActionHistoryClear) continue;
                    if (MessageObject.isSecretMedia(old)) {
                        if (next==null || ViewedMedia.empty(next)) ViewedMedia.expire(slot,did,old);
                        continue;
                    }
                    if (next==null && disabled || next!=null && (!prefs.saveEdits() || next.edit_date==0)) continue;
                    old.dialog_id = did;
                    old.id = id;
                    if (!prefs.saveBots() && bot(slot, old, true)) continue;
                    MemoStore.Key key = new MemoStore.Key(owner, did, id);
                    if (next != null) {
                        if (cursor.intValue(5)==MessageObject.MESSAGE_SEND_STATE_EDITING && old.params!=null && old.params.containsKey("prevMedia")) {
                            EditContent.previous(old,android.util.Base64.decode(old.params.get("prevMedia"),android.util.Base64.DEFAULT));
                            bytes=null;
                        }
                        archiveEdit(slot,key,old,next,bytes,prefs);
                    } else if (prefs.saveExpired() || !timer && !expired(slot, old)) {
                        long topic = MessageObject.getTopicId(slot, old, storage.getForumTypeFlags(did));
                        String media = MemoMedia.describe(old);
                        MemoStore.Entry entry = new MemoStore.Entry(key, topic, old.date, TLRPC.LAYER,
                                MemoSnapshot.pack(bytes, cursor.isNull(3) ? null : cursor.byteArrayValue(3)),
                                old.message, MessageObject.getFromChatId(old), media);
                        int readState = cursor.intValue(4);
                        boolean saved = read(db -> {
                            return db.save(entry,event,readState,old.edit_date,old.noforwards || old.ttl>0 || old.ttl_period>0);
                        }, false);
                        if (saved && !event.own() && !predicate.startsWith("mid <=")) Alerts.changed(slot,key,entry.sender(),old.message,false);
                        if (saved && prefs.saveMedia() && !media.isEmpty()) {
                            MemoMedia.preserve(slot, key, old, prefs.mediaLimitMb() * 1048576L);
                        }
                    }
                } catch (RuntimeException e) {
                    Log.e("Normagram", "Cannot archive message", e);
                }
            }
        } catch (Exception e) {
            Log.e("Normagram", "Cannot read cached messages", e);
        } finally {
            if (cursor != null) cursor.dispose();
        }
    }

    static boolean expired(int slot, TLRPC.Message message) {
        return message.ttl_period > 0 && (long)message.date + message.ttl_period <= ConnectionsManager.getInstance(slot).getCurrentTime();
    }

    static boolean bot(int slot, TLRPC.Message message, boolean storageThread) {
        long sender = MessageObject.getFromChatId(message);
        for (long id : new long[]{sender, message.dialog_id}) {
            if (id <= 0) continue;
            TLGen_User user = MessagesController.getInstance(slot).getUser(id);
            if (user == null && storageThread) user = MessagesStorage.getInstance(slot).getUser(id);
            if (user != null && user.bot) return true;
        }
        return false;
    }
}
