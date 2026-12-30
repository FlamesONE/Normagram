package org.telegram.memo;

import android.content.Context;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import java.util.*;
import org.json.*;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Components.RecyclerListView;
import static org.telegram.messenger.LocaleController.getString;

final class MenuOrder extends BaseFragment {
    static final List<String> DEFAULT=Arrays.asList("msg_repeat","msg_more","details","msg_note","msg_remind","msg_author","create","ban","msg_mine");
    private static final List<String> LEGACY=Arrays.asList("details","msg_repeat","msg_note","msg_remind","msg_more","msg_author","create","ban","msg_mine");
    static final int[] IDS={5,10,4,11,12,3,6,13,14};
    static String key(String item){return item.startsWith("-")?item.substring(1):item;}
    static ArrayList<String> read(JSONArray array){
        var result=new ArrayList<String>();var seen=new HashSet<String>();
        if(array!=null)for(int i=0;i<array.length();i++){
            String value=array.optString(i),id=key(value);
            if(DEFAULT.contains(id) && seen.add(id))result.add(id.equals("msg_more")?id:value);
        }
        for(String id:DEFAULT)if(seen.add(id))result.add(id);
        return result;
    }
    static int id(String item){return IDS[DEFAULT.indexOf(key(item))];}
    static ArrayList<String> saved(JSONObject data){
        var order=read(data.optJSONArray("message_menu"));
        return !data.optBoolean("menu_custom") && order.equals(LEGACY)?new ArrayList<>(DEFAULT):order;
    }
    static ArrayList<String> current(){return saved(MemoPrefs.data());}
    final ArrayList<String> items=current();
    TextView preview;
    void refresh(boolean save){
        var out=new StringBuilder();
        for(String item:items){
            if(item.startsWith("-"))continue;
            if(out.length()>0)out.append("  ·  ");
            out.append(getString(MessageTools.titles[id(item)]));
            if(item.equals("msg_more"))break;
        }
        preview.setText(out.toString());
        if(save)try{SettingsTransfer.apply(new JSONObject().put("message_menu",new JSONArray(items)));}
        catch(JSONException e){FileLog.e(e);}
    }
    public View createView(Context context){
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);actionBar.setTitle(getString(R.string.NormaMenuOrder));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){public void onItemClick(int i){if(i==-1)finishFragment();}});
        var root=new LinearLayout(context);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        int p=AndroidUtilities.dp(16);preview=new TextView(context);preview.setPadding(p,p,p,p);preview.setTextSize(16);
        preview.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText));root.addView(preview,-1,-2);refresh(false);
        var hint=new org.telegram.ui.Cells.TextInfoPrivacyCell(context);hint.setText(getString(R.string.NormaMenuHint));root.addView(hint,-1,-2);
        var list=new RecyclerListView(context);list.setLayoutManager(new LinearLayoutManager(context));root.addView(list,-1,-1);
        var adapter=new RecyclerListView.SelectionAdapter(){
            public int getItemCount(){return items.size();}
            public boolean isEnabled(RecyclerView.ViewHolder h){return true;}
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){return new RecyclerListView.Holder(new RowIcons.Check(context));}
            public void onBindViewHolder(RecyclerView.ViewHolder h,int index){
                String name=items.get(index);
                var cell = (RowIcons.Check)h.itemView;
                cell.setIcon(MessageTools.icon(id(name)));
                cell.setTextAndCheck("≡   "+getString(MessageTools.titles[id(name)]),!name.startsWith("-"),true);
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((view,i)->{
            String name=items.get(i);if(name.equals("msg_more"))return;
            items.set(i,name.startsWith("-")?key(name):"-"+name);adapter.notifyItemChanged(i);refresh(true);
        });
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP|ItemTouchHelper.DOWN,0){
            public void onSwiped(RecyclerView.ViewHolder h,int direction){}
            public boolean onMove(RecyclerView v,RecyclerView.ViewHolder from,RecyclerView.ViewHolder to){
                int a=from.getAdapterPosition(),b=to.getAdapterPosition();if(a<0 || b<0)return false;
                items.add(b,items.remove(a));adapter.notifyItemMoved(a,b);refresh(true);return true;
            }
        }).attachToRecyclerView(list);
        return fragmentView=root;
    }
}
