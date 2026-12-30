package org.telegram.memo;

import android.text.TextUtils;
import android.util.Log;
import android.util.SparseArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ChatActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.telegram.messenger.LocaleController.getString;

public final class MemoChat {
    public static boolean showClear(int slot,TLRPC.Message m) {
        return !m.out && Memo.settings().saveDeleted() && !HistoryOptions.on(slot,MessageObject.getDialogId(m),"hidden");
    }

    public static String cleared(int slot,TLRPC.Message m) {
        if (!showClear(slot,m) || m.date<=0) return getString(R.string.HistoryCleared);
        return LocaleController.formatString(R.string.NormaLogCleared,MessageInfo.date(m.date));
    }

    public static final int VERSIONS = -71001;

    public static void merge(int slot, long dialog, long topic, int mode, int type, int anchor, boolean end, boolean cache,
                             ArrayList<MessageObject> objects, Runnable deliver) {
        long account = Memo.account(slot);
        if (mode != 0 || account == 0) {
            deliver.run();
            return;
        }
        Set<Integer> ids = new HashSet<>();
        for (MessageObject obj : objects) ids.add(obj.getId());
        MemoHistory.Bounds range = MemoHistory.bounds(ids, anchor, type, end);
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(() -> {
            Notes.load(account);
            ArrayList<MessageObject> saved = new ArrayList<>();
            Set<Integer> replaced = new HashSet<>();
            MemoSettings prefs = Memo.settings();
            var entries=HistoryOptions.on(slot,dialog,"hidden")?List.<MemoStore.Entry>of():Memo.page(account,dialog,topic,range.low(),range.high());
            var peers=new ArchivePeers();
            var decoded=new java.util.HashMap<Integer,TLRPC.Message>();
            for (var row:entries) {
                peers.add(row.sender());
                try {
                    var raw=MemoSnapshot.decode(row.data(),account);
                    peers.add(raw);
                    decoded.put(row.key().id(),raw);
                } catch (RuntimeException e) {Log.w("Normagram","Unsupported TL layer "+row.layer(),e);}
            }
            peers.load(slot,account);
            for (MemoStore.Entry row:entries) {
                if (ArchiveUndo.pending(row.key())) continue;
                if (!cache && ids.contains(row.key().id())) continue;
                try {
                    saved.add(restore(slot,row,prefs,decoded.get(row.key().id())));
                    replaced.add(row.key().id());
                } catch (RuntimeException e) {
                    Log.e("Normagram", "Cannot display archived message", e);
                }
            }
            if (!HistoryOptions.on(slot,dialog,"hidden")) {
                java.util.Map<Integer,MessageObject> byId=new java.util.HashMap<>();
                for (var item:saved) byId.put(item.getId(),item);
                for (var item:objects) {
                    int reply=item.getReplyMsgId();
                    if (reply<=0 || MessageObject.getReplyToDialogId(item.messageOwner)!=dialog) continue;
                    MessageObject target=byId.get(reply);
                    if (target==null && (reply<range.low() || reply>range.high())) {
                        var rows=Memo.page(account,dialog,0,reply,reply);
                        if (!rows.isEmpty() && !ArchiveUndo.pending(rows.get(0).key())) {
                            var row=rows.get(0);
                            try {
                                var raw=MemoSnapshot.decode(row.data(),account);
                                var extra=new ArchivePeers();
                                extra.add(raw);extra.load(slot,account);
                                target=restore(slot,row,prefs,raw);
                            } catch (RuntimeException e) {Log.w("Normagram","Cannot restore reply",e);}
                        }
                    }
                    if (target!=null) {
                        item.replyMessageObject=target;
                        item.messageOwner.replyMessage=target.messageOwner;
                    }
                }
            }
            if (topic==0) ViewedMedia.merge(slot,account,dialog,range,objects,saved,replaced);
            var counts = Memo.read(db -> db.counts(account,dialog,range.low(),range.high()),java.util.Collections.<Integer,Integer>emptyMap());
            AndroidUtilities.runOnUIThread(() -> MemoFilter.mark(slot, objects, saved, () -> {
                for (MessageObject obj:objects) obj.memoEdits=counts.getOrDefault(obj.getId(),0);
                for (MessageObject obj:saved) obj.memoEdits=counts.getOrDefault(obj.getId(),0);
                if (Memo.account(slot) != account) return;
                if (!saved.isEmpty()) {
                    objects.removeIf(obj -> replaced.contains(obj.getId()));
                    objects.addAll(saved);
                    objects.sort((a,b) -> a.messageOwner.date == b.messageOwner.date ?
                            Integer.compare(b.getId(), a.getId()) : Integer.compare(b.messageOwner.date, a.messageOwner.date));
                }
                deliver.run();
            }));
        });
    }

    static MessageObject restore(int slot,MemoStore.Entry entry,MemoSettings prefs,TLRPC.Message message) {
        MemoStore.Key key=entry.key();
        if (message==null) {
            message = new TLRPC.TL_message();
            message.noforwards=true;
            message.peer_id = MessagesController.getInstance(slot).getPeer(key.dialog());
            message.from_id = MessagesController.getInstance(slot).getPeer(entry.sender());
            message.out = entry.sender() == key.account();
            message.message = entry.text();
        }
        message.dialog_id = key.dialog();
        message.id = key.id();
        message.date = entry.date();
        message.unread = message.media_unread = message.mentioned = false;
        MemoSnapshot.restoreSticker(MessageObject.getDocument(message));
        File file = MemoMedia.file(key);
        boolean local = file.isFile();
        if (local) message.memoLocalFile = file;
        message.attachPath = local ? file.getAbsolutePath() : "";
        if (!local && !TextUtils.isEmpty(entry.media())) {
            message.media = new TLRPC.TL_messageMediaEmpty();
            message.message=(TextUtils.isEmpty(message.message)?"":message.message+"\n")+entry.media()+"\n"+getString(R.string.NormaLogMissing);
        }
        if (TextUtils.isEmpty(message.message) && message.action == null &&
                (message.media == null || message.media instanceof TLRPC.TL_messageMediaEmpty)) {
            message.message = getString(R.string.MemoUnavailable);
        }
        MessageObject obj = new MessageObject(slot, message, true, false);
        obj.mediaExists = obj.attachPathExists = local;
        mark(obj, prefs);
        if (entry.deletion()!=null && "live".equals(entry.deletion().deletedHow())) obj.memoDeletedAt=entry.deletion().deletedAt();
        obj.memoDeletionHint = MessageInfo.hint(entry.deletion(),entry.date());
        return obj;
    }

    private static void mark(MessageObject obj, MemoSettings prefs) {
        if (!obj.messageOwner.post || obj.messageOwner.views<=0) obj.messageOwner.flags&=~TLRPC.MESSAGE_FLAG_HAS_VIEWS;
        obj.memoDeleted = true;
        obj.memoLabel = prefs.showLabel();
        obj.memoTranslucent = prefs.translucent();
        obj.forceUpdate = true;
    }

    public static void revive(MessageObject obj) {
        if (obj == null || !obj.memoDeleted) return;
        obj.memoDeletionHint = null;
        obj.memoDeleted = obj.memoLabel = obj.memoTranslucent = false;
        obj.forceUpdate = true;
    }

    public static boolean retain(MessageObject obj, boolean timer) {
        if (obj==null || obj.getId()<=0) return false;
        if (obj.memoExpiredAt>0) return true;
        if (MessageObject.isSecretMedia(obj.messageOwner)) return false;
        if (HistoryOptions.on(obj.currentAccount,obj.getDialogId(),"hidden") || HistoryOptions.on(obj.currentAccount,obj.getDialogId(),"disabled") ||
                org.telegram.messenger.DialogObject.isEncryptedDialog(obj.getDialogId())) return false;
        if (obj.memoDeleted) return true;
        MemoSettings prefs = Memo.settings();
        if (!prefs.saveDeleted() || !prefs.saveExpired() && (timer || Memo.expired(obj.currentAccount, obj.messageOwner))
                || !prefs.saveBots() && Memo.bot(obj.currentAccount, obj.messageOwner, false)) return false;
        mark(obj, prefs);
        MessageInfo.loadHint(obj);
        return true;
    }

    public static ArrayList<Integer> filter(ArrayList<Integer> ids, SparseArray<MessageObject> messages,
                                            Object[] args, Runnable refresh) {
        boolean archive = args.length > 7 && Boolean.TRUE.equals(args[7]);
        boolean timer = args.length > 8 && Boolean.TRUE.equals(args[8]);
        ArrayList<Integer> remove = new ArrayList<>();
        for (int id : ids) {
            MessageObject obj = messages.get(id);
            if (obj == null || !obj.memoDeleted && (!archive || !retain(obj, timer))) remove.add(id);
        }
        if (remove.size() != ids.size()) refresh.run();
        return remove;
    }

    public static CharSequence label(CharSequence time,MessageObject obj) {
        if (obj.memoDeletedAt>0 && ChatOptions.on("show_deleted_time")) time=ChatOptions.time((int)obj.memoDeletedAt)+" · "+time;
        String mark = MemoPrefs.data().optString("deleted_mark","trash");
        if ("none".equals(mark)) return time;
        if (!"trash".equals(mark) && !"eye".equals(mark)) return android.text.TextUtils.concat(
                "cross".equals(mark) ? "×" : mark, " ", time);
        android.text.SpannableStringBuilder label = new android.text.SpannableStringBuilder(getString(R.string.MemoDeleted)).append(" ");
        label.setSpan(new TrashSpan("eye".equals(mark)), 0, label.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label.append(time);
    }

    public static void edited(int slot,long dialog,List<MessageObject> objects) {
        long owner=Memo.account(slot);
        if (owner==0 || objects.isEmpty()) return;
        ArrayList<MessageObject> copy=new ArrayList<>();
        int low=Integer.MAX_VALUE,high=0;
        for (var obj:objects) {
            if (obj==null || obj.getId()<=0 || obj.messageOwner.edit_date<=0) continue;
            copy.add(obj);
            low=Math.min(low,obj.getId());
            high=Math.max(high,obj.getId());
        }
        if (copy.isEmpty()) return;
        int first=low,last=high;
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(()->{
            var counts=Memo.read(db->db.counts(owner,dialog,first,last),java.util.Collections.<Integer,Integer>emptyMap());
            AndroidUtilities.runOnUIThread(()->{
                if (owner==Memo.account(slot))
                    for (var obj:copy) obj.memoEdits=counts.getOrDefault(obj.getId(),0);
            });
        });
    }

    public static void option(MessageObject obj, ArrayList<Integer> icons, ArrayList<CharSequence> items, ArrayList<Integer> options) {
        MessageTools.options(obj,icons,items,options);
        if (obj.memoEdits<=0) return;
        items.add(EditSheet.title(obj.memoEdits));
        icons.add(R.drawable.msg_edit);
        options.add(VERSIONS);
    }

    public static void show(ChatActivity chat, MessageObject obj, Runnable removed) {
        if (removed==null) {
            EditSheet.open(chat,obj);
            return;
        }
        int slot=chat.getCurrentAccount();
        MemoStore.Key key=new MemoStore.Key(Memo.account(slot),obj.getDialogId(),obj.getId());
        chat.getMessagesStorage().getStorageQueue().postRunnable(()->{
            boolean comments=Memo.read(db->PostComments.has(db,key),false);
            int count=Memo.read(db->db.counts(key.account(),key.dialog(),key.id(),key.id()).getOrDefault(key.id(),0),0);
            AndroidUtilities.runOnUIThread(()->{
                if (chat.getParentActivity()==null || Memo.account(slot)!=key.account()) return;
                ArrayList<String> labels=new ArrayList<>();
                ArrayList<Runnable> actions=new ArrayList<>();
                if (count>0) {
                    labels.add(EditSheet.title(count));
                    actions.add(()->EditSheet.open(chat,obj));
                }
                if (comments) {
                    labels.add(PostComments.title());
                    actions.add(() -> PostComments.open(chat,obj));
                }
                ArchivedActions.add(chat,obj,key,labels,actions);
                labels.add(getString(R.string.NormaMessageTools));
                actions.add(()->MessageInfo.open(chat,obj));
                labels.add(getString(R.string.NormaLogRemove));
                actions.add(()->{
                    removed.run();
                    ArchiveUndo.hide(chat,List.of(key),()->chat.presentFragment(new ChatActivity(new android.os.Bundle(chat.getArguments())),true));
                });
                var dialog=new AlertDialog.Builder(chat.getContext()).setTitle(getString(R.string.MemoDeleted))
                        .setItems(labels.toArray(new String[0]),(d,i)->actions.get(i).run()).create();
                MessageInfo.present(chat,obj,dialog);
            });
        });
    }

}
