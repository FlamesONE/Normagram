package org.telegram.memo;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.util.LruCache;
import org.telegram.messenger.*;
import org.telegram.ui.Cells.DialogCell;

public final class ArchivePreview {
    private record Peer(long owner,long dialog) {}
    private record Preview(int date,int id,String text) {}
    private static final LruCache<Peer,Preview> latest=new LruCache<>(256);

    static void clear() {latest.evictAll();}

    static void invalidate(MemoStore.Key key) {
        latest.remove(new Peer(key.account(),key.dialog()));
    }

    public static CharSequence text(DialogCell cell,int slot,long dialog,MessageObject live,CharSequence fallback) {
        if (live!=null && live.memoDeleted && fallback!=null) {
            var marked=new SpannableStringBuilder("  ");
            marked.setSpan(new TrashSpan(),0,1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return marked.append(fallback);
        }
        if (!ChatOptions.on("deleted_in_preview") || dialog==0 || HistoryOptions.on(slot,dialog,"hidden")) return fallback;
        Peer key=new Peer(Memo.account(slot),dialog);
        if (key.owner==0) return fallback;
        Preview preview=latest.get(key);
        if (preview==null) {
            var placeholder=new Preview(0,0,"");
            latest.put(key,placeholder);
            MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(()->{
                var result=Memo.read(db->db.preview(key.owner,dialog),null);
                if (result==null) return;
                AndroidUtilities.runOnUIThread(()->{
                    if (latest.get(key)!=placeholder || key.owner!=Memo.account(slot)) return;
                    latest.put(key,new Preview(result.sent(),result.key().id(),ArchiveScreen.preview(result)));
                    if (cell.getDialogId()==dialog && cell.isAttachedToWindow()) cell.update(0,false);
                });
            });
            return fallback;
        }
        if (preview.id==0 || live!=null && (live.getId()<0 || live.messageOwner.date>preview.date ||
                live.messageOwner.date==preview.date && live.getId()>preview.id)) return fallback;
        var label=new SpannableStringBuilder(LocaleController.getString(R.string.MemoDeleted));
        label.setSpan(new TrashSpan(),0,label.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label.append(" ").append(preview.text);
    }
}
