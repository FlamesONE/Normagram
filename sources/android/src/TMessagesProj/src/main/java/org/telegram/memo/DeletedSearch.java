package org.telegram.memo;

import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import java.util.*;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

public final class DeletedSearch {
    public static final int SECTION=944;
    private static final DispatchQueue queue=new DispatchQueue("memoSearch");
    private CancellationSignal signal;
    private String term;
    private List<ArchiveQuery.Row> rows=Collections.emptyList();
    private final ArrayList<MessageObject> hits=new ArrayList<>();
    private final Set<Integer> visible=new HashSet<>();
    private Runnable next;
    private int total,duplicates;

    public void clear() {
        if (signal!=null) signal.cancel();
        rows=Collections.emptyList();
        hits.clear();
        visible.clear();
        total=duplicates=0;
        next=null;
    }

    public int count() {return Math.max(0,total-duplicates);}
    public boolean found(int id) {return visible.contains(id);}
    public boolean more() {return next!=null;}
    public void load() {if (next!=null) next.run();}

    public void start(int slot,long dialog,long topic,long author,String query,Runnable ready) {
        clear();
        long owner=Memo.account(slot);
        if (owner==0 || TextUtils.isEmpty(query) && author==0 || DialogObject.isEncryptedDialog(dialog)
                || dialog!=0 && HistoryOptions.on(slot,dialog,"hidden")) return;
        String text=term=query==null?"":query.trim();
        var token=signal=new CancellationSignal();
        queue.postRunnable(()->{
            try {
                if (dialog!=0) {
                    int count=Memo.read(db->db.countMatches(owner,dialog,topic,author,text,token),0);
                    if (count>0) fetch(token,slot,owner,dialog,topic,author,text,count,0,ready);
                    return;
                }
                var page=Memo.read(db->db.find(owner,0,0,0,text,0,4,token),null);
                if (page==null || page.isEmpty()) return;
                page.removeIf(row->ArchiveUndo.pending(row.key()));
                var peers=new ArchivePeers();
                for (var row:page) peers.add(row.key().dialog());
                MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(()->{
                    if (token.isCanceled()) return;
                    peers.load(slot,owner);
                    AndroidUtilities.runOnUIThread(()->{
                        if (!token.isCanceled() && owner==Memo.account(slot)) {rows=page;ready.run();}
                    });
                });
            } catch (OperationCanceledException ignored) {}
        });
    }

    private void fetch(CancellationSignal token,int slot,long owner,long dialog,long topic,long author,String query,int count,int offset,Runnable ready) {
        List<ArchiveQuery.Row> page;
        try {page=Memo.read(db->db.find(owner,dialog,topic,author,query,offset,40,token),null);}
        catch (OperationCanceledException ignored) {return;}
        if (page==null) return;
        int end=offset+page.size();
        var loaded=new ArrayList<MessageObject>();
        for (var row:page) {
            if (ArchiveUndo.pending(row.key())) continue;
            if (token.isCanceled()) return;
            var key=row.key();
            var data=Memo.page(owner,key.dialog(),0,key.id(),key.id());
            if (data.isEmpty()) continue;
            org.telegram.tgnet.TLRPC.Message raw=null;
            try {raw=MemoSnapshot.decode(data.get(0).data(),owner);} catch(RuntimeException e) {FileLog.e(e);}
            MessageObject m=MemoChat.restore(slot,data.get(0),Memo.settings(),raw);
            m.setQuery(query);
            loaded.add(m);
        }
        AndroidUtilities.runOnUIThread(()->{
            if (token.isCanceled() || owner!=Memo.account(slot)) return;
            addPage(loaded,count);
            next=end>=count || page.size()<40?null:()->{
                next=null;
                queue.postRunnable(()->fetch(token,slot,owner,dialog,topic,author,query,count,end,ready));
            };
            ready.run();
        });
    }

    void addPage(List<MessageObject> page,int size) {
        hits.addAll(page);
        total=size;
    }

    public int merge(List<MessageObject> result,List<MessageObject> previous,int index) {
        visible.clear();
        duplicates=0;
        if (hits.isEmpty()) return index;
        var selected=index>=0 && index<previous.size()?previous.get(index):null;
        var live=new HashSet<MemoStore.Key>();
        for (var m:result) live.add(new MemoStore.Key(0,m.getDialogId(),m.getId()));
        for (var m:hits) {
            if (live.add(new MemoStore.Key(0,m.getDialogId(),m.getId()))) {
                visible.add(m.getId());
                result.add(m);
            } else duplicates++;
        }
        result.sort(Comparator.comparingInt((MessageObject m)->m.messageOwner.date).thenComparingInt(MessageObject::getId).reversed());
        if (selected!=null) for (int i=0;i<result.size();i++) {
            var m=result.get(i);
            if (selected.getId()==m.getId() && selected.getDialogId()==m.getDialogId()) return i;
        }
        return index;
    }

    public static void reveal(MessageObject hit,List<MessageObject> messages,android.util.SparseArray<MessageObject> byId) {
        if (!hit.memoDeleted || byId.get(hit.getId())!=null) return;
        int pos=0;
        for (var item:messages) {
            if (item.getDialogId()==hit.getDialogId() && item.getId()==hit.getId()) {
                byId.put(hit.getId(),item);
                return;
            }
            if (item.messageOwner.date<hit.messageOwner.date ||
                    item.messageOwner.date==hit.messageOwner.date && item.getId()>0 && item.getId()<hit.getId()) break;
            pos++;
        }
        messages.add(pos,hit);
        byId.put(hit.getId(),hit);
    }

    public int sections() {return rows.isEmpty()?0:1;}
    public void bind(BaseFragment host,LinearLayout box) {
        box.removeAllViews();
        box.setOrientation(LinearLayout.VERTICAL);
        var header=new LinearLayout(box.getContext());
        header.addView(label(box,getString(R.string.NormaLogDeleted),Theme.key_windowBackgroundWhiteGrayText),new LinearLayout.LayoutParams(0,-2,1));
        var all=label(box,getString(R.string.NormaShowAll),Theme.key_windowBackgroundWhiteBlueText);
        all.setOnClickListener(v->host.presentFragment(new ArchiveScreen(0,term)));
        header.addView(all);
        box.addView(header,-1,-2);
        for (var row:rows.subList(0,Math.min(3,rows.size()))) {
            var peer=host.getMessagesController().getUserOrChat(row.key().dialog());
            String title=peer==null?Long.toString(row.key().dialog()):DialogObject.getDialogTitle(peer);
            var line=label(box,title+"\n"+ArchiveScreen.preview(row).replace('\n',' '),Theme.key_windowBackgroundWhiteBlackText);
            line.setMaxLines(2);
            line.setEllipsize(TextUtils.TruncateAt.END);
            line.setOnClickListener(v->ArchiveJump.open(host,row));
            box.addView(line,-1,-2);
        }
    }

    private TextView label(LinearLayout box,String text,int color) {
        var label=new TextView(box.getContext());
        label.setText(text);
        label.setTextSize(15);
        label.setGravity(android.view.Gravity.CENTER_VERTICAL);
        label.setTextColor(Theme.getColor(color));
        label.setMinHeight(dp(48));
        label.setPadding(dp(16),dp(7),dp(16),dp(7));
        label.setBackground(Theme.getSelectorDrawable(false));
        return label;
    }
}
