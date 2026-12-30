package org.telegram.memo;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.messenger.MediaController;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.PhotoViewer;
import org.telegram.ui.Cells.ChatActionCell;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import java.io.*;
import java.util.*;
import static org.telegram.messenger.AndroidUtilities.*;
import static org.telegram.messenger.LocaleController.getString;

public final class CopyMode implements ChatMessageCell.ChatMessageCellDelegate {
    final ChatActivity host;
    final long owner,peer;
    final Bundle args;
    final String title;
    final boolean restricted;
    SizeNotifierFrameLayout wallpaper;
    org.telegram.ui.Components.ChatAvatarContainer avatar;
    RecyclerListView list;
    GridLayoutManagerFixed layout;
    final ArrayList<MessageObject> rows=new ArrayList<>();
    final Map<Long,MessageObject.GroupedMessages> groups=new HashMap<>();
    String term="";
    final Runnable search=()->{if(valid())reset(Long.MAX_VALUE);};
    long until=Long.MAX_VALUE;
    int generation,limit=60;
    boolean loading,older,newer,closed;
    int target;
    public CopyMode(ChatActivity host,Bundle args){
        this.host=host;this.args=args;owner=args.getLong("copy_owner");peer=args.getLong("copy_peer");
        title=args.getString("title");restricted=args.getBoolean("protected");
    }
    public boolean valid(){return !closed && Memo.account(host.getCurrentAccount())==owner && ChatCopy.eligible(peer);}
    CopyScan scan(){var s=new CopyScan(Memo.store().db,Memo.directory(),owner,peer);s.restricted=restricted;return s;}
    public void resume(){if(wallpaper!=null)wallpaper.onResume();}
    public void pause(){if(wallpaper!=null)wallpaper.onPause();}
    public void destroy(){closed=true;generation++;cancelRunOnUIThread(search);if(avatar!=null)avatar.onDestroy();}
    public View create(Context context){
        var bar=host.getActionBar();
        avatar=new org.telegram.ui.Components.ChatAvatarContainer(context,host,false){
            @Override public int getVisualWidth(){return AndroidUtilities.displaySize.x;}
        };
        avatar.setGlassMode();avatar.allowDrawStories=false;avatar.setTitle(title);
        var placeholder=new org.telegram.ui.Components.AvatarDrawable();placeholder.setInfo(peer,title,null);
        avatar.avatarImageView.setImageDrawable(placeholder);
        SavedDialogs.avatar(host.getCurrentAccount(),peer,title,avatar.avatarImageView.getImageReceiver());
        avatar.setSubtitle(getString(R.string.NormaSavedCopy));
        avatar.setOnClickListener(null);avatar.setClickable(false);avatar.avatarImageView.setOnClickListener(v->details(false));
        bar.addView(avatar,0,org.telegram.ui.Components.LayoutHelper.createFrame(-2,-1,Gravity.TOP|Gravity.LEFT,52,0,104,0));
        bar.setChatAvatarContainer(avatar);avatar.setActionBar(bar);
        var menu=bar.createMenu();menu.bringToFront();bar.setForcedMenuWidth(dp(88));
        menu.addItem(20,R.drawable.msg_search).setIsSearchField(true).setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener(){
            public void onSearchExpand(){
                avatar.setVisibility(View.INVISIBLE);
                bar.setSearchFactor(1);bar.setForcedMenuWidth(0);
            }
            public void onSearchCollapse(){
                bar.setSearchFactor(0);bar.setForcedMenuWidth(dp(88));
                avatar.setVisibility(View.VISIBLE);
                cancelRunOnUIThread(search);term="";reset(Long.MAX_VALUE);
            }
            public void onTextChanged(EditText text){term=text.getText().toString().trim().toLowerCase(Locale.ROOT);cancelRunOnUIThread(search);runOnUIThread(search,250);}
        }).setSearchFieldHint(getString(R.string.Search));
        var more=menu.addItem(21,R.drawable.ic_ab_other);
        more.addSubItem(1,R.drawable.msg_calendar,getString(R.string.NormaCopyJump));
        more.addSubItem(2,R.drawable.msg_info,getString(R.string.NormaCopyDetail));
        if(!restricted){
            more.addSubItem(3,R.drawable.msg_download,getString(R.string.NormaCopyHtml));
            more.addSubItem(4,R.drawable.msg_share,getString(R.string.NormaCopyJson));
        }
        if(!args.getString("state").equals("ready"))more.addSubItem(5,R.drawable.msg_retry,getString(ChatCopy.jobs.containsKey(ChatCopy.key(owner,peer))?R.string.NormaCopyStop:R.string.NormaCopyResume));
        more.addSubItem(6,R.drawable.msg_delete,getString(R.string.NormaCopyRemove));
        bar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){public void onItemClick(int id){action(id);}});
        var root=new FrameLayout(context);
        wallpaper=new SizeNotifierFrameLayout(context){
            protected boolean isActionBarVisible(){return false;}
        };
        wallpaper.setOccupyStatusBar(false);
        wallpaper.setBackgroundImage(Theme.getCachedWallpaper(),Theme.isWallpaperMotion());
        root.addView(wallpaper,-1,-1);
        list=new RecyclerListView(context);
        wallpaper.addView(list,new FrameLayout.LayoutParams(-1,-1));
        layout=new GridLayoutManagerFixed(context,1000,RecyclerView.VERTICAL,true){
            public boolean shouldLayoutChildFromOpositeSide(View child){
                return child instanceof ChatMessageCell cell && !cell.getMessageObject().isOutOwner();
            }
            protected boolean hasSiblingChild(int index){
                if(index<0 || index>=rows.size())return false;
                var item=rows.get(index);var group=groups.get(item.getGroupId());
                if(group==null)return false;
                var p=group.getPosition(item);
                if(p==null || p.minX==p.maxX || p.minY!=p.maxY || p.minY==0)return false;
                for(var other:group.posArray)if(other!=p && other.minY<=p.minY && other.maxY>=p.minY)return true;
                return false;
            }
        };
        layout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup(){
            public int getSpanSize(int i){
                if(i>=rows.size())return 1000;
                var m=rows.get(i);var g=groups.get(m.getGroupId());
                return g==null || g.getPosition(m)==null?1000:g.getPosition(m).spanSize;
            }
        });
        list.setLayoutManager(layout);list.setAdapter(adapter);
        list.setOnItemLongClickListener((view,index)->{
            if(!(view instanceof ChatMessageCell cell))return false;
            didLongPress(cell,0,0);return true;
        });
        list.setPadding(0,ActionBar.getCurrentActionBarHeight()+AndroidUtilities.statusBarHeight+dp(8),0,dp(60));list.setClipToPadding(true);
        list.addOnScrollListener(new RecyclerView.OnScrollListener(){
            public void onScrolled(RecyclerView v,int dx,int dy){
                if(loading || dy==0)return;
                if(older && dy<0 && layout.findLastVisibleItemPosition()>=rows.size()-8){limit+=60;load(false);}
                if(newer && !rows.isEmpty() && dy>0 && layout.findFirstVisibleItemPosition()<5){
                    target=rows.get(0).getId();until=Long.MAX_VALUE;limit=60;load(false);
                }
            }
        });
        var bottom=new TextView(context);bottom.setGravity(Gravity.CENTER);bottom.setTextSize(15);
        bottom.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText));
        bottom.setBackground(Theme.createRoundRectDrawable(dp(23),Theme.getColor(Theme.key_chat_messagePanelBackground)));
        bottom.setText(getString(R.string.NormaCopyDate)+" "+new java.text.SimpleDateFormat("d MMMM",LocaleController.getInstance().getCurrentLocale()).format(new Date(args.getLong("stamp")*1000)));
        root.addView(bottom,org.telegram.ui.Components.LayoutHelper.createFrame(-1,46,Gravity.BOTTOM,10,0,10,6));
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int nav=android.os.Build.VERSION.SDK_INT>=30?insets.getInsets(WindowInsets.Type.navigationBars()).bottom:insets.getStableInsetBottom();
            var params=(FrameLayout.LayoutParams)bottom.getLayoutParams();
            bottom.setTranslationY(0);params.bottomMargin=dp(6)+nav;bottom.setLayoutParams(params);
            list.setPadding(0,list.getPaddingTop(),0,dp(60)+nav);return insets;
        });
        bottom.setTranslationY(-AndroidUtilities.navigationBarHeight);
        list.setPadding(0,list.getPaddingTop(),0,dp(60)+AndroidUtilities.navigationBarHeight);
        reset(Long.MAX_VALUE);
        return root;
    }
    final RecyclerListView.SelectionAdapter adapter=new RecyclerListView.SelectionAdapter(){
        public int getItemCount(){return rows.size();}
        public boolean isEnabled(RecyclerView.ViewHolder h){return false;}
        public int getItemViewType(int i){var m=rows.get(i);return m.isDateObject || m.messageOwner.action!=null?1:0;}
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
            var ctx=parent.getContext();
            if(type==1)return new RecyclerListView.Holder(new ChatActionCell(ctx));
            var cell=new ChatMessageCell(ctx,host.getCurrentAccount());
            cell.setDelegate(CopyMode.this);cell.isChat=peer<0;
            return new RecyclerListView.Holder(cell);
        }
        public void onBindViewHolder(RecyclerView.ViewHolder h,int i){
            var m=rows.get(i);
            if(h.itemView instanceof ChatActionCell action){
                if(m.isDateObject)action.setCustomDate(m.messageOwner.date,false,false);else action.setMessageObject(m);
            }else {
                var cell=(ChatMessageCell)h.itemView;
                cell.setMessageObject(m,groups.get(m.getGroupId()),near(i,i-1),near(i,i+1),false);
            }
        }
    };
    boolean near(int i,int j){
        if(j<0 || j>=rows.size() || adapter.getItemViewType(j)!=0)return false;
        var a=rows.get(i);var b=rows.get(j);
        return a.getFromChatId()==b.getFromChatId() && Math.abs(a.messageOwner.date-b.messageOwner.date)<300;
    }
    void reset(long time){limit=60;until=time;target=0;load(true);}
    void load(boolean reset){
        int token=++generation,max=limit,anchor=target,slot=host.getCurrentAccount();long end=until;
        String query=term;loading=true;
        ChatCopy.worker.execute(()->{
            try{
                var s=scan();var data=new ArrayList<MessageObject>();
                int before=0;
                if(anchor>0)try(var c=s.db.rawQuery("SELECT count(*) FROM chat_copy_items WHERE "+s.where+" AND mid>"+anchor,s.args)){if(c.moveToFirst())before=Math.max(0,c.getInt(0)-30);}
                try(var c=s.db.rawQuery("SELECT mid,stamp,payload FROM chat_copy_items WHERE "+s.where+" AND stamp<="+end+" ORDER BY stamp DESC,mid DESC LIMIT -1 OFFSET "+before,s.args)){
                    while(data.size()<=max && c.moveToNext()) {
                        if(token!=generation || !valid())return;
                        var b=new JSONObject(c.getString(2));
                        if(!query.isEmpty() && !(b.optString("text")+" "+b.optString("name")+" "+b.optString("filename")).toLowerCase(Locale.ROOT).contains(query))continue;
                        var m=CopyMessages.restore(s,slot,c.getInt(0),c.getInt(1),b,false);data.add(m);
                    }
                }
                boolean hasNewer=before>0 || end!=Long.MAX_VALUE;
                runOnUIThread(()->{
                    if(token!=generation || !valid())return;
                    older=data.size()>max;if(older)data.remove(max);
                    int keep=0,offset=0;
                    if(!reset){
                        int index=layout.findFirstVisibleItemPosition();
                        if(index>=0 && index<rows.size() && rows.get(index).isDateObject)index++;
                        View child=layout.findViewByPosition(index);
                        if(child!=null && index>=0 && index<rows.size()){
                            keep=rows.get(index).getId();
                            offset=list.getHeight()-list.getPaddingBottom()-layout.getDecoratedBottom(child);
                        }
                    }
                    newer=hasNewer;rows.clear();groups.clear();
                    int focus=0;
                    for(int i=0;i<data.size();i++){
                        var m=data.get(i);if(m.getId()==(reset?anchor:keep))focus=rows.size();
                        rows.add(m);
                        if(m.getGroupId()!=0)groups.computeIfAbsent(m.getGroupId(),id->{var g=new MessageObject.GroupedMessages();g.groupId=id;return g;}).messages.add(0,m);
                        if(i+1==data.size() || !Objects.equals(m.dateKey,data.get(i+1).dateKey)){
                            var date=new org.telegram.tgnet.TLRPC.TL_message();date.date=m.messageOwner.date;date.message="";
                            var marker=new MessageObject(slot,date,false,false);marker.isDateObject=true;rows.add(marker);
                        }
                    }
                    groups.values().removeIf(g->g.messages.size()<2);groups.values().forEach(MessageObject.GroupedMessages::calculate);
                    adapter.notifyDataSetChanged();if(reset || keep!=0)layout.scrollToPositionWithOffset(focus,offset);loading=false;
                });
            }catch(Exception e){android.util.Log.w("Normagram","Copy read "+e.getClass().getSimpleName());runOnUIThread(()->loading=false);ChatCopy.toast(R.string.NormaCopyPartial);}
        });
    }
    public boolean canPerformActions(){return true;}
    public void didLongPress(ChatMessageCell cell,float x,float y){
        if(restricted || !valid()) return;
        var m=cell.getMessageObject();
        if(m.messageOwner.noforwards || m.isSecretMedia())return;
        var menu=org.telegram.ui.Components.ItemOptions.makeOptions(host,cell);
        boolean text=!android.text.TextUtils.isEmpty(m.messageOwner.message);
        if(text)menu.add(R.drawable.msg_copy,getString(R.string.Copy),()->AndroidUtilities.addToClipboard(m.messageOwner.message));
        File file=new File(m.messageOwner.attachPath);
        if(!text && !m.attachPathExists)return;
        menu.add(R.drawable.msg_forward,getString(R.string.NormaLogForward),
                ()->ArchivedActions.forward(host,m,new MemoStore.Key(owner,CopyHistory.localId(peer),m.getId()),file));
        if(m.attachPathExists){
            if(m.isPhoto() || m.isVideo() || m.isRoundVideo()){
                menu.add(R.drawable.msg_download,getString(R.string.SaveToGallery),()->MediaController.saveFile(
                        file.getAbsolutePath(),host.getContext(),m.isPhoto()?0:1,file.getName(),m.isPhoto()?"image/jpeg":"video/mp4"));
            }else menu.add(R.drawable.msg_download,getString(R.string.NormaEditSave),
                    ()->EditSheet.saveFile(host,file,MemoMedia.filename(m.messageOwner)));
        }
        menu.show();
    }
    public void didPressReplyMessage(ChatMessageCell cell,int id,float x,float y,boolean longpress){target=id;until=Long.MAX_VALUE;load(true);}
    public boolean needPlayMessage(ChatMessageCell cell,MessageObject obj,boolean muted){
        return valid() && obj.attachPathExists && MediaController.getInstance().playMessage(obj,muted);
    }
    public void didPressImage(ChatMessageCell cell,float x,float y,boolean full){
        var m=cell.getMessageObject();if(!m.attachPathExists || !valid())return;
        if(m.isVoice() || m.isRoundVideo()){needPlayMessage(cell,m,false);return;}
        var viewer=PhotoViewer.getInstance();viewer.setParentActivity(host.getParentActivity());
        var photos=new ArrayList<MessageObject>();
        for(var obj:rows)if(obj.attachPathExists && (obj.isPhoto() || obj.isVideo() || obj==m))photos.add(0,obj);
        viewer.openPhoto(photos,photos.indexOf(m),0,0,0,new PhotoViewer.EmptyPhotoViewerProvider());
    }
    void action(int id){
        if(id==-1){host.finishFragment();return;}
        if(!valid())return;
        if(id==1){
            var c=Calendar.getInstance();
            new DatePickerDialog(host.getContext(),(v,y,m,d)->{c.set(y,m,d,23,59,59);reset(c.getTimeInMillis()/1000);},
                    c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH)).show();
        } else if(id==2 || id==6)details(id==6);
        else if((id==3 || id==4) && !restricted)host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .setType(id==3?"application/zip":"application/json").putExtra(Intent.EXTRA_TITLE,id==3?"Normagram.zip":"Normagram.json"),id+9750);
        else if(id==5){
            var job=ChatCopy.jobs.get(ChatCopy.key(owner,peer));
            if(job!=null)job.stopped=true;else ChatCopy.start(host.getCurrentAccount(),owner,peer,title,args.getString("mode"),restricted,null);
        }
    }
    void details(boolean remove){
        ChatCopy.worker.execute(()->{
            var s=scan();long bytes=s.scalar("coalesce(sum(length(cast(payload as blob))),0)");
            var files=s.folder.listFiles();if(files!=null)for(File f:files)bytes+=f.length();
            String size=formatFileSize(bytes);
            if("ru".equals(LocaleController.getInstance().getCurrentLocale().getLanguage()))
                size=size.replace(" KB"," КБ").replace(" MB"," МБ").replace(" GB"," ГБ").replace(" B"," Б");
            String detail=LocaleController.formatPluralString("messages",s.scalar("count(*)"))+" · "+size;
            runOnUIThread(()->{
                if(!valid())return;
                var b=new AlertDialog.Builder(host.getContext()).setTitle(getString(remove?R.string.NormaCopyRemove:R.string.NormaCopyDetail))
                        .setMessage(title+"\n"+detail).setNegativeButton(getString(remove?R.string.Cancel:R.string.OK),null);
                if(remove)b.setPositiveButton(getString(R.string.Delete),(d,i)->remove());
                host.showDialog(b.create());
            });
        });
    }
    void remove(){
        ChatCopy.worker.execute(()->{
            String key=ChatCopy.key(owner,peer);
            if(!valid() || !ChatCopy.reserved.add(key))return;
            try{
                if(ChatCopy.jobs.containsKey(key))return;
                var s=scan();s.db.beginTransaction();
                try{
                    for(String table:new String[]{"chat_copy_items","chat_copies"})s.db.delete(table,s.where,s.args);
                    s.db.setTransactionSuccessful();
                }finally{s.db.endTransaction();}
                File[] files=s.folder.listFiles();if(files!=null)for(File f:files)f.delete();
                s.folder.delete();runOnUIThread(host::finishFragment);
            }finally{ChatCopy.reserved.remove(key);}
        });
    }
    public void result(int code,int result,Intent data){
        if((code!=9753 && code!=9754) || result!=Activity.RESULT_OK || data==null || data.getData()==null || restricted)return;
        ChatCopy.worker.execute(()->{
            var s=scan();
            try(var check=s.db.rawQuery("SELECT protected FROM chat_copies WHERE "+s.where,s.args)){
                if(!valid() || !check.moveToFirst() || check.getInt(0)!=0)return;
                CopyExport.write(s,title,ChatCopy.app.getContentResolver().openOutputStream(data.getData(),"wt"),code==9753);
                ChatCopy.toast(R.string.NormaDone);
            }catch(Exception e){ChatCopy.toast(R.string.NormaCopyPartial);}
        });
    }
}
