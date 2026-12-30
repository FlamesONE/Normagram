package org.telegram.memo;

import android.content.Context;
import android.view.*;
import androidx.recyclerview.widget.*;
import org.telegram.messenger.*;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.Forum.ForumUtilities;
import org.telegram.ui.Components.RecyclerListView;
import java.util.*;
import static org.telegram.messenger.LocaleController.getString;

public final class Drafts extends BaseFragment {
    record Row(long dialog,long thread,int date,String text) {}
    private List<Row> rows=List.of();
    private RecyclerListView list;

    static List<Row> collect(int slot) {
        var found=new ArrayList<Row>();
        var drafts=MediaDataController.getInstance(slot).getDrafts();
        for (int i=0;i<drafts.size();i++) {
            var threads=drafts.valueAt(i);
            for (int j=0;j<threads.size();j++) {
                var draft=threads.valueAt(j);
                CharSequence text=draft.rich_message==null?draft.message:MessageObject.formatRichMessage(draft.rich_message,false,false,150);
                if (text!=null && !text.toString().trim().isEmpty()) found.add(new Row(drafts.keyAt(i),threads.keyAt(j),draft.date,text.toString()));
            }
        }
        found.sort(Comparator.comparingInt(Row::date).reversed());
        return found;
    }

    private TLRPC.TL_forumTopic topic(Row row) {
        return row.thread==0 || row.dialog>0?null:getMessagesController().getTopicsController().findTopic(-row.dialog,row.thread);
    }

    @Override public View createView(Context context) {
        actionBar.setTitle(getString(R.string.NormaDrafts));
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){
            @Override public void onItemClick(int id) {if (id==-1) finishFragment();}
        });
        list=new RecyclerListView(context);
        list.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(new RecyclerListView.SelectionAdapter(){
            @Override public boolean isEnabled(RecyclerView.ViewHolder holder) {return true;}
            @Override public int getItemCount() {return rows.size();}
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type) {
                return new RecyclerListView.Holder(new DialogCell(null,context,false,false,currentAccount,getResourceProvider()));
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder,int position) {
                var row=rows.get(position);
                var topic=topic(row);
                var model=new DialogCell.CustomDialog();
                model.name=DialogObject.getName(currentAccount,row.dialog)+(topic==null?"":" · "+topic.title);
                model.id=Long.hashCode(row.dialog);
                model.message=ChatLock.closed(currentAccount,row.dialog)?ChatLock.label():row.text;
                model.date=row.date;
                var cell=(DialogCell)holder.itemView;
                cell.useSeparator=position+1<rows.size();
                cell.setDialog(model);
                SavedDialogs.avatar(currentAccount,row.dialog,model.name,cell.avatarImage);
            }
        });
        list.setOnItemClickListener((view,position)->{
            var row=rows.get(position);
            var topic=topic(row);
            if (topic!=null) ForumUtilities.openTopic(this,-row.dialog,topic,0);
            else presentFragment(ChatActivity.of(row.dialog));
        });
        return fragmentView=list;
    }

    @Override public void onResume() {
        super.onResume();
        rows=collect(currentAccount);
        list.getAdapter().notifyDataSetChanged();
        actionBar.setSubtitle(rows.isEmpty()?getString(R.string.NormaDraftsEmpty):null);
    }
}
