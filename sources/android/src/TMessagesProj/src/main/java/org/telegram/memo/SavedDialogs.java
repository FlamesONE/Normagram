package org.telegram.memo;

import android.content.Context;
import android.os.Bundle;
import android.view.*;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.RecyclerListView;
import java.util.ArrayList;
import static org.telegram.messenger.LocaleController.getString;

public final class SavedDialogs extends BaseFragment {
    private final ArrayList<Bundle> rows=new ArrayList<>();
    private RecyclerListView list;
    private long owner;
    static void avatar(int slot,long peer,String title,ImageReceiver receiver){
        long id=CopyHistory.localId(peer);
        var controller=MessagesController.getInstance(slot);
        var user=id>0?controller.getUser(id):null;
        var chat=id<0?controller.getChat(-id):null;
        var small=user!=null && user.photo!=null?user.photo.photo_small:chat!=null && chat.photo!=null?chat.photo.photo_small:null;
        if(small==null)return;
        var file=FileLoader.getInstance(slot).getPathToAttach(small,true);
        if(!file.isFile())return;
        var drawable=new org.telegram.ui.Components.AvatarDrawable();drawable.setInfo(id,title,null);
        receiver.setImage(ImageLocation.getForPath(file.getAbsolutePath()),"50_50",drawable,"jpg",null,1);
    }
    public View createView(Context context) {
        owner=Memo.account(currentAccount);
        actionBar.setTitle(getString(R.string.NormaCopySaved));
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){
            public void onItemClick(int id){if(id==-1)finishFragment();}
        });
        list=new RecyclerListView(context);
        list.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(new RecyclerListView.SelectionAdapter(){
            public boolean isEnabled(RecyclerView.ViewHolder holder){return true;}
            public int getItemCount(){return rows.size();}
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
                return new RecyclerListView.Holder(new DialogCell(null,context,false,false,currentAccount,getResourceProvider()));
            }
            public void onBindViewHolder(RecyclerView.ViewHolder holder,int pos){
                var row=rows.get(pos);var model=new DialogCell.CustomDialog();
                model.name=row.getString("title");
                model.id=Long.hashCode(row.getLong("copy_peer"));
                model.message=row.getString("preview");
                model.date=(int)row.getLong("stamp");
                var cell=(DialogCell)holder.itemView;
                cell.useSeparator=pos+1<rows.size();
                cell.setDialog(model);
                avatar(currentAccount,row.getLong("copy_peer"),model.name,cell.avatarImage);
            }
        });
        list.setOnItemClickListener((view,i)->{
            if(owner!=Memo.account(currentAccount))return;
            var chat=new ChatActivity(new Bundle(rows.get(i)));
            chat.setCurrentAccount(currentAccount);
            presentFragment(chat);
        });
        return fragmentView=list;
    }
    public void onResume(){
        super.onResume();
        ChatCopy.worker.execute(()->{
            var result=new ArrayList<Bundle>();
            try(var c=Memo.store().db.rawQuery("SELECT peer,title,stamp,state,mode,protected FROM chat_copies WHERE account=? ORDER BY stamp DESC",new String[]{""+owner})){
                while(c.moveToNext()) {
                    var b=new Bundle();
                    long peer=c.getLong(0);
                    b.putLong("copy_peer",peer);b.putLong("copy_owner",owner);
                    b.putString("title",c.getString(1));b.putLong("stamp",c.getLong(2));
                    String state=c.getString(3);b.putString("state",state);b.putString("mode",c.getString(4));b.putBoolean("protected",c.getInt(5)!=0);
                    var scan=new CopyScan(Memo.store().db,Memo.directory(),owner,peer);
                    String preview="";
                    try(var last=scan.db.rawQuery("SELECT payload FROM chat_copy_items WHERE "+scan.where+" ORDER BY stamp DESC,mid DESC LIMIT 1",scan.args)){
                        if(last.moveToFirst()){
                            var body=new JSONObject(last.getString(0));
                            preview=body.optString("text");
                            if(preview.isEmpty())preview=body.optString("filename",body.optString("media"));
                        }
                    }
                    if(!state.equals("ready"))preview=getString(state.equals("running")?R.string.NormaCopyProgress:R.string.NormaCopyPartial)+" · "+preview;
                    b.putString("preview",ChatLock.closed(currentAccount,CopyHistory.localId(peer))?ChatLock.label():preview);result.add(b);
                }
                AndroidUtilities.runOnUIThread(()->{
                    if(owner!=Memo.account(currentAccount)||list==null)return;
                    rows.clear();rows.addAll(result);list.getAdapter().notifyDataSetChanged();
                    actionBar.setSubtitle(rows.isEmpty()?getString(R.string.NormaCopyEmpty):null);
                });
            } catch(Exception e){ChatCopy.toast(R.string.NormaCopyPartial);}
        });
    }
}
