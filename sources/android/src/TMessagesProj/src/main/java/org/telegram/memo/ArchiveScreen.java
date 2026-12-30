package org.telegram.memo;

import android.content.Context;
import android.content.Intent;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import org.telegram.messenger.*;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import java.util.*;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

public class ArchiveScreen extends BaseFragment {
    static final int[] TYPES={0,R.string.NormaLogText,R.string.NormaLogPhoto,R.string.NormaLogVideo,R.string.NormaLogAudio,R.string.NormaLogFile};
    private static final int[] PERIODS={0,R.string.NormaLogToday,R.string.NormaLogYesterday,R.string.NormaLogWeek,R.string.NormaLogMonth};
    private final List<ArchiveQuery.Row> rows=new ArrayList<>();
    private final Map<MemoStore.Key,ArchiveQuery.Row> selected=new LinkedHashMap<>();
    private final List<Object> display=new ArrayList<>();
    private final ArchiveFiles files=new ArchiveFiles(this);

    private long owner,dialog,author;
    private int type,period,offset;
    private boolean edits,sent,busy,more,choosing;
    private String term="";
    private CancellationSignal task;
    private LinearLayout chips,actions,tabs;
    private ListView list;
    private TextView sticky,state,full;
    private EditText search;
    private final Runnable reload=()->load(true);

    ArchiveScreen(long peer,String search) {dialog=peer;term=search;}
    public ArchiveScreen(long peer) { dialog=peer; }
    long dialog() {return dialog;}

    private TextView text(String value,int size,int color) {
        TextView view=new TextView(getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(Theme.getColor(color));
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView button(LinearLayout group,String label,boolean primary,Runnable click) {
        var v=text(label,15,primary?Theme.key_windowBackgroundWhiteBlueText:Theme.key_windowBackgroundWhiteGrayText);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(48));
        v.setMinWidth(dp(48));
        v.setPadding(dp(12),dp(4),dp(12),dp(4));
        if (group==chips) {
            v.setMaxWidth(dp(210));
            v.setMaxLines(2);
            v.setEllipsize(TextUtils.TruncateAt.END);
            v.setBackground(Theme.createRoundRectDrawable(dp(20),Theme.getColor(primary?Theme.key_windowBackgroundWhiteBlueText:Theme.key_windowBackgroundGray)));
            if (primary) v.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            var lp=new LinearLayout.LayoutParams(-2,-2);
            lp.setMargins(dp(6),0,0,0);
            group.addView(v,lp);
        } else {
            if (primary) v.setTypeface(AndroidUtilities.bold());
            v.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector),2));
            group.addView(v,new LinearLayout.LayoutParams(0,-2,1));
        }
        v.setOnClickListener(x->click.run());
        return v;
    }

    @Override public View createView(Context context) {
        owner=Memo.account(currentAccount);
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(getString(R.string.NormaArchive));
        actionBar.createMenu().addItem(1,R.drawable.ic_ab_other);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){
            @Override public void onItemClick(int id) {
                if (id==-1) finishFragment(); else menu();
            }
        });
        LinearLayout root=new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fragmentView=root;
        search=new EditText(context);
        search.setSingleLine();
        search.setBackground(Theme.createRoundRectDrawable(dp(14),Theme.getColor(Theme.key_windowBackgroundGray)));
        var icon=context.getDrawable(R.drawable.msg_search).mutate();
        icon.setTint(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        search.setCompoundDrawablesWithIntrinsicBounds(icon,null,null,null);
        search.setCompoundDrawablePadding(dp(8));
        search.setPadding(dp(18),dp(8),dp(18),dp(8));
        search.setMinHeight(dp(48));
        search.setHint(getString(R.string.Search));
        search.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        search.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        search.setText(term);
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void afterTextChanged(android.text.Editable e){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                term=s.toString().trim();
                cancel();
                AndroidUtilities.runOnUIThread(reload,220);
            }
        });
        var field=new LinearLayout.LayoutParams(-1,-2);
        field.setMargins(dp(14),dp(10),dp(14),dp(10));
        root.addView(search,field);
        var strip=new HorizontalScrollView(context);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFillViewport(true);
        strip.addView(chips=new LinearLayout(context));
        chips.setPadding(dp(8),0,dp(14),0);
        chips.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(strip,-1,-2);
        root.addView(tabs=new LinearLayout(context),-1,-2);
        full=text(getString(R.string.NormaLogFull)+" · "+getString(R.string.NormaLogRaise),15,Theme.key_windowBackgroundWhiteBlueText);
        full.setGravity(Gravity.CENTER);
        full.setMinHeight(dp(48));
        full.setVisibility(View.GONE);
        full.setOnClickListener(v->presentFragment(MemoPanel.history()));
        root.addView(full,-1,-2);
        sticky=dateLabel("");
        root.addView(sticky,-1,-2);
        state=text("",16,Theme.key_windowBackgroundWhiteGrayText);
        state.setGravity(Gravity.CENTER);
        state.setPadding(dp(32),dp(24),dp(32),dp(24));
        root.addView(state,new LinearLayout.LayoutParams(-1,0,1));
        list=new ListView(context);
        list.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener(){
            public void onScrollStateChanged(AbsListView v,int s){}
            public void onScroll(AbsListView v,int first,int visible,int total) {
                if (first<display.size()) {
                    Object item=display.get(first);
                    sticky.setText(item instanceof String day?day:day((ArchiveQuery.Row)item));
                }
                if (total>0 && visible>0 && first+visible>=total-3 && more && !busy) load(false);
            }
        });
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(actions=new LinearLayout(context),-1,-2);
        load(true);
        return root;
    }

    @Override public void onResume() {
        super.onResume();
        if (list!=null && !busy && selected.isEmpty() && Memo.account(currentAccount)==owner) load(true);
    }

    private TextView dateLabel(String value) {
        var v=text(value,14,Theme.key_windowBackgroundWhiteGrayText);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0,dp(6),0,dp(6));
        v.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        return v;
    }

    private String day(ArchiveQuery.Row row) {
        long time=row.time(sent)*1000;
        if (time==0) return getString(R.string.NormaUnknownTime);
        if (android.text.format.DateUtils.isToday(time)) return getString(R.string.NormaLogToday);
        Calendar yesterday=Calendar.getInstance();
        yesterday.add(Calendar.DATE,-1);
        Calendar then=Calendar.getInstance();
        then.setTimeInMillis(time);
        if (then.get(Calendar.YEAR)==yesterday.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR)==yesterday.get(Calendar.DAY_OF_YEAR))
            return getString(R.string.NormaLogYesterday);
        return LocaleController.formatDateChat(time/1000);
    }

    String name(long peer) {
        if (peer==0) return "—";
        var obj=getMessagesController().getUserOrChat(peer);
        String title=obj==null?null:DialogObject.getDialogTitle(obj);
        return TextUtils.isEmpty(title)?Long.toString(peer):title;
    }

    private final BaseAdapter adapter=new BaseAdapter(){
        public int getCount(){return display.size();}
        public Object getItem(int i){return display.get(i);}
        public long getItemId(int i){return i;}
        public boolean isEnabled(int i){return getItem(i) instanceof ArchiveQuery.Row;}
        public boolean areAllItemsEnabled(){return false;}
        public View getView(int i,View reuse,ViewGroup parent) {
            if (getItem(i) instanceof String day) return dateLabel(day);
            ArchiveQuery.Row row=(ArchiveQuery.Row)getItem(i);
            LinearLayout line=new LinearLayout(getContext());
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setOnClickListener(v->{
                if (choosing || !selected.isEmpty()) toggle(row); else open(row);
            });
            line.setOnLongClickListener(v->select(row));
            line.setPadding(dp(14),dp(12),dp(14),dp(12));
            var image=new BackupImageView(getContext());
            var avatar=new AvatarDrawable();
            long id=row.author()==0?row.key().dialog():row.author();
            var peer=getMessagesController().getUserOrChat(id);
            if (peer==null) avatar.setInfo(id,name(id),null); else avatar.setInfo(currentAccount,peer);
            image.getImageReceiver().setCurrentAccount(currentAccount);
            image.setRoundRadius(dp(24));
            if (peer==null) image.setImageDrawable(avatar); else image.setForUserOrChat(peer,avatar);
            var click=(View.OnClickListener)v->{
                if (choosing || !selected.isEmpty()) toggle(row); else ArchivePeers.profile(ArchiveScreen.this,id);
            };
            image.setContentDescription(name(id));
            image.setOnClickListener(click);
            image.setOnLongClickListener(v->select(row));
            image.setFocusable(false);
            line.addView(image,dp(48),dp(48));
            LinearLayout body=new LinearLayout(getContext());
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(12),0,dp(8),0);
            String title=name(row.key().dialog());
            boolean group=row.key().dialog()<0 && row.author()!=0 && row.author()!=row.key().dialog();
            if (group) title=name(row.author());
            var author=text(title,16,Theme.key_windowBackgroundWhiteBlackText);
            author.setTypeface(AndroidUtilities.bold());
            author.setOnClickListener(click);
            author.setOnLongClickListener(v->select(row));
            author.setFocusable(false);
            author.setSingleLine();
            author.setEllipsize(TextUtils.TruncateAt.END);
            body.addView(author);
            if (group) {
                var chat=text(name(row.key().dialog()),14,Theme.key_windowBackgroundWhiteBlueText);
                chat.setSingleLine();
                chat.setEllipsize(TextUtils.TruncateAt.END);
                body.addView(chat);
            }
            var preview=text(preview(row),15,Theme.key_windowBackgroundWhiteGrayText);
            preview.setMaxLines(2);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            body.addView(preview);
            line.addView(body,new LinearLayout.LayoutParams(0,-2,1));
            if (!edits && !row.media().isEmpty()) ArchiveThumbnail.bind(row,preview,line);
            boolean chosen=selected.containsKey(row.key());
            String time=row.event()==0?"—":ChatOptions.time((int)row.event());
            if (row.found()) time=LocaleController.formatString(R.string.NormaLogFound,time);
            var clock=text(chosen?"✓":time,13,chosen?Theme.key_windowBackgroundWhiteBlueText:Theme.key_windowBackgroundWhiteGrayText);
            clock.setMaxWidth(dp(100));
            line.addView(clock);
            if (chosen) line.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
            return line;
        }
    };

    static String preview(ArchiveQuery.Row row) {
        return !row.text().isEmpty()?row.text():!row.media().isEmpty()?row.media():getString(R.string.NormaAttachment);
    }

    private void open(ArchiveQuery.Row row) {
        long peer=row.key().dialog();
        if (getMessagesController().getUserOrChat(peer)==null || HistoryOptions.on(currentAccount,peer,"hidden")) {
            showDialog(new AlertDialog.Builder(getContext()).setTitle(name(peer)).setMessage(preview(row))
                    .setPositiveButton(getString(R.string.OK),null).create());
            return;
        }
        ArchiveJump.open(this,row);
    }

    private boolean select(ArchiveQuery.Row row) {
        selected.put(row.key(),row);
        choosing=false;
        refreshSelection();
        return true;
    }

    private void toggle(ArchiveQuery.Row row) {
        choosing=false;
        if (selected.remove(row.key())==null) selected.put(row.key(),row);
        refreshSelection();
    }

    private void refreshSelection() {
        actions.removeAllViews();
        actions.setVisibility(selected.isEmpty()?View.GONE:View.VISIBLE);
        actionBar.setTitle(selected.isEmpty()?getString(R.string.NormaArchive):Integer.toString(selected.size()));
        if (!selected.isEmpty()) {
            var choice=new ArrayList<>(selected.values());
            if (choice.stream().noneMatch(this::restricted)) {
                button(actions,getString(R.string.Copy),true,()->{
                    ArrayList<String> texts=new ArrayList<>();
                    for (var row:choice) texts.add(preview(row));
                    AndroidUtilities.addToClipboard(TextUtils.join("\n",texts));
                    selected.clear();
                    refreshSelection();
                });
                button(actions,getString(R.string.NormaLogExport),true,()->files.choose(choice));
            } else {
                button(actions,getString(R.string.NormaLogExport),true,()->toast(R.string.NormaProtectedArchive));
            }
            button(actions,getString(R.string.NormaLogRemove),true,()->{
                selected.clear();
                ArchiveUndo.hide(this,choice.stream().map(ArchiveQuery.Row::key).collect(java.util.stream.Collectors.toList()),reload);
                load(true);
            });
        }
        adapter.notifyDataSetChanged();
    }

    boolean restricted(ArchiveQuery.Row row) {
        if (row.protectedContent() || DialogObject.isEncryptedDialog(row.key().dialog())) return true;
        if (row.key().dialog()>0) return false;
        var chat=getMessagesController().getChat(-row.key().dialog());
        return chat==null || chat.min || chat.noforwards;
    }

    private void controls() {
        tabs.removeAllViews();
        button(tabs,getString(R.string.NormaLogDeleted),!edits,()->{edits=false;load(true);});
        button(tabs,getString(R.string.NormaLogChanges),edits,()->{edits=true;load(true);});
        chips.removeAllViews();
        button(chips,dialog==0?getString(R.string.NormaLogChat):name(dialog)+" ×",dialog!=0,()->{
            if (dialog!=0) {dialog=0;load(true);} else peers(false);
        });
        button(chips,author==0?getString(R.string.NormaLogAuthor):name(author)+" ×",author!=0,()->{
            if (author!=0) {author=0;load(true);} else peers(true);
        });
        button(chips,type==0?getString(R.string.NormaLogType):getString(TYPES[type])+" ×",type!=0,()->{
            if (type!=0) {type=0;load(true);} else choose(TYPES,i->type=i);
        });
        button(chips,period==0?getString(R.string.NormaLogPeriod):getString(PERIODS[period])+" ×",period!=0,()->{
            if (period!=0) {period=0;load(true);} else choose(PERIODS,i->period=i);
        });
    }

    private void choose(int[] values,java.util.function.IntConsumer callback) {
        String[] labels=new String[values.length-1];
        for (int i=1;i<values.length;i++) labels[i-1]=getString(values[i]);
        showDialog(new AlertDialog.Builder(getContext()).setItems(labels,(d,i)->{callback.accept(i+1);load(true);}).create());
    }

    private void peers(boolean people) {
        var token=task;
        var q=new ArchiveQuery(owner,edits,false,people?dialog:0,0,0,0,0,"");
        getMessagesStorage().getStorageQueue().postRunnable(()->{
            try {
                var ids=Memo.read(db->db.peers(q,people,token),null);
                AndroidUtilities.runOnUIThread(()->{
                    if (token.isCanceled() || owner!=Memo.account(currentAccount)) return;
                    if (ids==null || ids.isEmpty()) {toast(ids==null?R.string.NormaFailed:R.string.NormaLogNothing);return;}
                    String[] labels=ids.stream().map(this::name).toArray(String[]::new);
                    showDialog(new AlertDialog.Builder(getContext()).setItems(labels,(d,i)->{
                        if (people) author=ids.get(i); else dialog=ids.get(i);
                        load(true);
                    }).create());
                });
            } catch (OperationCanceledException ignored) {}
        });
    }

    private ArchiveQuery query() {
        Calendar c=Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY,0); c.set(Calendar.MINUTE,0); c.set(Calendar.SECOND,0); c.set(Calendar.MILLISECOND,0);
        long end=period==2?c.getTimeInMillis()/1000:0;
        c.add(Calendar.DATE,period==2?-1:period==3?-6:period==4?-29:0);
        return new ArchiveQuery(owner,edits,sent,dialog,author,type,period==0?0:c.getTimeInMillis()/1000,end,term);
    }

    void load(boolean reset) {
        cancel();
        if (owner!=Memo.account(currentAccount) || getParentActivity()==null) return;
        if (reset) {
            choosing=false; offset=0; rows.clear(); display.clear(); selected.clear(); more=false;
            refreshSelection(); controls();
            status(getString(R.string.Loading)+" · "+getString(R.string.Cancel),()->{cancel();status(getString(R.string.Retry),reload);});
        }
        busy=true;
        var token=task=new CancellationSignal();
        var q=query();
        int start=offset;
        getMessagesStorage().getStorageQueue().postRunnable(()->{
            try {
                var page=Memo.read(db->db.list(q,start,ArchiveQuery.LIMIT+1,token),null);
                if (page!=null) {
                    var peers=new ArchivePeers();
                    for (var row:page) {peers.add(row.author());peers.add(row.key().dialog());}
                    peers.load(currentAccount,owner);
                }
                boolean filled=MemoMedia.full();
                AndroidUtilities.runOnUIThread(()->{
                    if (token.isCanceled() || owner!=Memo.account(currentAccount) || getParentActivity()==null) return;
                    busy=false;
                    full.setVisibility(filled?View.VISIBLE:View.GONE);
                    if (page==null) {status(getString(R.string.NormaFailed)+" · "+getString(R.string.Retry),reload);return;}
                    more=page.size()>ArchiveQuery.LIMIT;
                    offset+=Math.min(page.size(),ArchiveQuery.LIMIT);
                    for (var row:page.subList(0,Math.min(page.size(),ArchiveQuery.LIMIT))) {
                        if (ArchiveUndo.pending(row.key())) continue;
                        if (!rows.isEmpty() && !day(row).equals(day(rows.get(rows.size()-1)))) display.add(day(row));
                        rows.add(row); display.add(row);
                    }
                    if (rows.isEmpty() && more) {load(false);return;}
                    if (rows.isEmpty()) {
                        boolean filtered=!term.isEmpty() || author!=0 || dialog!=0 || type!=0 || period!=0;
                        if (filtered) status(getString(R.string.NormaLogNothing)+"\n\n"+getString(R.string.NormaLogReset),this::reset);
                        else status(getString(edits?R.string.NormaLogEmptyChanges:R.string.NormaLogEmpty),null);
                        return;
                    }
                    state.setVisibility(View.GONE);
                    sticky.setVisibility(View.VISIBLE);
                    list.setVisibility(View.VISIBLE);
                    if (reset) { sticky.setText(day(rows.get(0)));list.setSelection(0); }
                    adapter.notifyDataSetChanged();
                });
            } catch (OperationCanceledException ignored) {}
        });
    }

    private void status(String label,Runnable click) {
        list.setVisibility(View.GONE);sticky.setVisibility(View.GONE);
        state.setVisibility(View.VISIBLE);
        int reset=label.indexOf(getString(R.string.NormaLogReset));
        var text=new android.text.SpannableString(label);
        if (reset>0) text.setSpan(new android.text.style.ForegroundColorSpan(
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)),0,reset,0);
        state.setText(text);
        state.setTextColor(Theme.getColor(click==null?Theme.key_windowBackgroundWhiteGrayText:Theme.key_windowBackgroundWhiteBlueText));
        state.setOnClickListener(click==null?null:v->click.run());
    }

    private void reset() {
        dialog=author=0; period=type=0;search.setText("");load(true);
    }

    private void menu() {
        List<String> labels=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        labels.add((sent?"":"✓  ")+getString(edits?R.string.NormaLogEdited:R.string.NormaLogEvent));
        actions.add(()->{sent=false;load(true);});
        labels.add((sent?"✓  ":"")+getString(R.string.NormaLogSent));
        actions.add(()->{sent=true;load(true);});
        if (!rows.isEmpty()) {
            labels.add(getString(R.string.NormaLogChoose));
            actions.add(()->{choosing=true;actionBar.setTitle(getString(R.string.NormaLogChoose));});
        }
        labels.add(getString(R.string.NormaCopySaved));actions.add(()->presentFragment(new SavedDialogs()));
        labels.add(getString(R.string.NormaLogSpace));actions.add(()->files.scan(owner,dialog,false));
        if (dialog!=0) {
            labels.add(getString(R.string.NormaLogExport));actions.add(()->files.scan(owner,dialog,true));
            labels.add(getString(R.string.NormaLogSettings));actions.add(()->HistoryOptions.options(this,dialog));
        }
        showDialog(new AlertDialog.Builder(getContext()).setItems(labels.toArray(new String[0]),(d,i)->actions.get(i).run()).create());
    }

    void toast(int label) {Toast.makeText(getContext(),getString(label),Toast.LENGTH_SHORT).show();}
    @Override public void onActivityResultFragment(int code,int result,Intent data) { files.result(code,result,data); }
    private void cancel() {
        AndroidUtilities.cancelRunOnUIThread(reload);
        if (task!=null) task.cancel();
        busy=false;
    }
    @Override public void onFragmentDestroy() {cancel();files.cancel();super.onFragmentDestroy();}
}
