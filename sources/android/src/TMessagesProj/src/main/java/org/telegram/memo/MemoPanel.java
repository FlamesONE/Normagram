package org.telegram.memo;
import org.telegram.tlgen.*;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Cells.*;
import org.telegram.ui.RoundCameraCheckActivity;
import org.telegram.ui.RoundVideoSettingsActivity;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.*;
import java.util.List;
import java.util.Locale;

import static org.telegram.messenger.LocaleController.getString;

public final class MemoPanel extends BaseFragment {
    private static final int IMPORT = 844, IMPORT_FILTERS = 845;
    private final int page;
    private boolean active = true;
    private LinearLayout list;
    private ScrollView scroll;
    private String query = "";
    private long uid;
    private int heading,sectionId;
    private String focus="",key="";
    private JSONObject values,defaults;
    private final Map<String,PanelSearch.Entry> changes=new LinkedHashMap<>();
    private final Map<String,PanelSearch.Entry> all=new LinkedHashMap<>();
    private boolean searching;
    private int serial;
    private ChatMessageCell[] bubbles;
    private final VaultPanel vault=new VaultPanel(this,this::redraw);
    public static MemoPanel linked(String name){
        var panel=new MemoPanel();panel.focus=name;return panel;
    }
    private void jump(PanelSearch.Entry entry){
        var target=new MemoPanel(entry.section());target.focus=entry.key();
        presentFragment(target);
    }
    private void bind(View cell,PanelSearch.Entry item){
        if(item.changed())cell.setOnLongClickListener(v->{
            org.telegram.ui.Components.ItemOptions.makeOptions(this,v).add(R.drawable.msg_delete,getString(R.string.NormaDefaultValue),
                    ()->apply(Map.of(item.key(),item.standard()))).show();return true;
        });
        if(item.key().equals(focus)){
            focus="";
            cell.post(()->{scroll.smoothScrollTo(0,Math.max(0,cell.getTop()-AndroidUtilities.dp(80)));
                cell.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhiteBlueText) & 0x00ffffff | 0x33000000);
                cell.postDelayed(()->cell.setBackground(Theme.getSelectorDrawable(true)),1500);});
        }
    }
    private void apply(Map<String,?> patch){
        try{
            JSONObject json=new JSONObject();
            for(var pair:patch.entrySet()){
                String name=pair.getKey();
                if(Arrays.asList(MemoBackup.GHOST).contains(name) && !name.equals("show_ghost_status") || name.equals("silent_mode") || name.equals(StoryMode.KEY))
                    MemoPrefs.setGhost(uid,name,pair.getValue());
                else json.put(name,pair.getValue());
            }
            if(json.has("translucent"))json.put("translucent_explicit",true);
            SettingsTransfer.apply(json);redraw();
        }catch(JSONException ex){error();}
    }
    private void confirm(int title,Map<String,?> patch){
        var undo=new LinkedHashMap<String,Object>();
        StringBuilder body=new StringBuilder();
        for(String name:patch.keySet()){
            var e=all.get(name);if(e==null || String.valueOf(e.value()).equals(String.valueOf(patch.get(name))))continue;
            undo.put(name,e.value());
            body.append(getString(e.label())).append(patch.get(name) instanceof Boolean b?(b?"  ✓":"  −"):"").append("\n");
        }
        if(undo.isEmpty()){Toast.makeText(getContext(),getString(R.string.NormaNoResults),Toast.LENGTH_SHORT).show();return;}
        var delta=new LinkedHashMap<String,Object>();for(String name:undo.keySet())delta.put(name,patch.get(name));
        showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(title)).setMessage(body)
                .setNegativeButton(getString(R.string.Cancel),null).setPositiveButton(getString(R.string.Apply),(d,i)->{
                    apply(delta);
                    AndroidUtilities.runOnUIThread(()->{if(getParentActivity()!=null)showDialog(new AlertDialog.Builder(getContext())
                        .setMessage(getString(R.string.NormaS3Saved)).setPositiveButton(getString(R.string.Done),null)
                        .setNegativeButton(getString(R.string.Undo),(x,y)->apply(undo)).create());},200);
                }).create());
    }
    private void notes(){
        final int turn=++serial;String term=PanelSearch.normal(query);
        Utilities.globalQueue.postRunnable(()->{
            var rows=new ArrayList<ArchiveQuery.Row>();
            Memo.read(store->{
                try(var c=store.db.rawQuery("SELECT dialog,mid,note FROM message_notes WHERE account=? AND note<>'' ORDER BY rowid DESC",new String[]{""+uid})){
                    while(c.moveToNext()){
                        String body=c.getString(2);if(ChatLock.closed(currentAccount,c.getLong(0)) || !PanelSearch.normal(body).contains(term))continue;
                        rows.add(new ArchiveQuery.Row(new MemoStore.Key(uid,c.getLong(0),c.getInt(1)),0,0,0,body,"",false,true));
                    }
                }
                return true;
            },false);
            AndroidUtilities.runOnUIThread(()->{
                if(turn!=serial || getParentActivity()==null || uid!=Memo.account(currentAccount))return;
                if(rows.isEmpty())info(R.string.NormaNoResults);
                for(var row:rows){
                    var cell=new TextDetailSettingsCell(list.getContext());
                    cell.setTextAndValueAndIcon(row.text(),DialogObject.getName(currentAccount,row.key().dialog()),R.drawable.msg_edit,true);
                    add(cell,()->ArchiveJump.open(this,row));
                }
            });
        });
    }


    public static MemoPanel history() { return new MemoPanel(R.string.NormaHistory); }

    public MemoPanel() { this(0); }
    private MemoPanel(int page) {
        this.page = page;
    }

    @Override public void onResume() {
        super.onResume();
        if (list != null && (page==0 || page==R.string.NormaLook || page==R.string.NormaChanged || page==R.string.NormaNotes || page==R.string.NormaTools)) redraw();
    }

    private void category(int label, int description, int icon) {
        TextDetailSettingsCell cell = new TextDetailSettingsCell(list.getContext());
        cell.setTextAndValueAndIcon(getString(label), getString(description), icon, true);
        add(cell, () -> presentFragment(new MemoPanel(label)));
    }

    private void updateButton(String tag) {
        var update = new android.widget.Button(list.getContext());
        update.setAllCaps(false);
        String label = getString(R.string.NormaReleases) + "  ·  Normagram " + tag;
        update.setText(label);
        update.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            final Runnable tick = new Runnable() {
                public void run() {
                    String progress = Releases.progressText();
                    String text = progress.isEmpty() ? label : progress;
                    if (!text.contentEquals(update.getText())) update.setText(text);
                    update.postDelayed(this, 500);
                }
            };
            public void onViewAttachedToWindow(android.view.View v) { tick.run(); }
            public void onViewDetachedFromWindow(android.view.View v) { update.removeCallbacks(tick); }
        });
        update.setTextColor(getThemedColor(Theme.key_featuredStickers_buttonText));
        update.setBackground(Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(12),
                getThemedColor(Theme.key_featuredStickers_addButton),
                getThemedColor(Theme.key_featuredStickers_addButtonPressed)));
        update.setOnClickListener(v -> Releases.manual(getParentActivity()));
        var layout = new android.widget.LinearLayout.LayoutParams(-1, -2);
        int gap = AndroidUtilities.dp(12);
        layout.setMargins(gap, gap, gap, gap);
        list.addView(update, layout);
    }

    private void home() {
        String tag = Releases.available(list.getContext());
        if (!tag.isEmpty()) updateButton(tag);
        var ghost=new NotificationsCheckCell(list.getContext(),21,64,true,getResourceProvider());
        ghost.setTextAndValueAndIconAndCheck(getString(R.string.NormaGhost),getString(R.string.NormaGhostHint),
                R.drawable.norma_ghost,Ghost.enabled(currentAccount),0,false,true);
        ghost.setDrawLine(true);
        ghost.getCheckBox().setOnClickListener(v->{
            Ghost.toggle(currentAccount,getContext());
            ghost.setChecked(Ghost.enabled(currentAccount));
        });
        add(ghost,()->presentFragment(new MemoPanel(R.string.NormaGhost)));
        list.addView(new View(list.getContext()), -1, AndroidUtilities.dp(10));
        category(R.string.NormaHistory, R.string.NormaHistoryHint, R.drawable.msg_delete);
        category(R.string.NormaFilters, R.string.NormaFilterSummary, R.drawable.msg_customize);
        category(R.string.NormaChats, R.string.NormaChatHint, R.drawable.msg_discussion);
        category(R.string.NormaMediaSection,R.string.NormaRoundHint,R.drawable.msg_camera);
        category(R.string.NormaLook,R.string.NormaLookHint,R.drawable.msg_theme);
        category(R.string.NormaTools,R.string.NormaToolsHint,R.drawable.msg_settings);
        row(R.string.NormaChanged,null,()->presentFragment(new MemoPanel(R.string.NormaChanged)));
        row(R.string.NormaPresetTitle,null,()->{
            int[] ids={R.string.NormaPresetStock,R.string.NormaPresetPrivate,R.string.NormaPresetAll};
            showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(R.string.NormaPresetTitle))
                .setItems(Arrays.stream(ids).mapToObj(id->getString(id)).toArray(String[]::new),(dlg,n)->confirm(ids[n],PanelSearch.preset(n))).create());
        });
    }

    @Override public View createView(Context context) {
        uid = Memo.account(currentAccount);
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(page != 0 ? getString(page) : context.getString(R.string.AppName));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        actionBar.createMenu().addItem(1, R.drawable.msg_search).setIsSearchField(true)
                .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    @Override public void onTextChanged(EditText text) {
                        query = text.getText().toString().trim().toLowerCase(Locale.ROOT);
                        redraw();
                    }
                    @Override public void onSearchCollapse() {
                        query = "";
                        redraw();
                    }
                }).setSearchFieldHint(getString(R.string.Search));
        scroll = new ScrollView(context);
        Releases.observe(scroll, this::redraw);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray));
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, AndroidUtilities.dp(48));
        scroll.addView(list);
        fragmentView = scroll;
        redraw();
        return scroll;
    }

    @Override public void onTransitionAnimationEnd(boolean open,boolean back){
        super.onTransitionAnimationEnd(open,back);
        if(open && !back && page==0 && focus.isEmpty() && getParentActivity()!=null){
            var context=getContext();
            var prefs=context.getSharedPreferences("memo",0);
            if(!prefs.getBoolean("introduced",false))scroll.postDelayed(()->{
                if(getParentActivity()==null || isFinishing())return;
                var dialog=showDialog(new AlertDialog.Builder(context).setTitle(getString(R.string.NormaWelcome))
                    .setMessage(getString(R.string.NormaWelcomeHint)).setNegativeButton(getString(R.string.NormaSkipIntro),null)
                    .setPositiveButton(getString(R.string.NormaHistory),(dlg,i)->presentFragment(history())).create());
                if(dialog!=null)prefs.edit().putBoolean("introduced",true).apply();
            },200);
        }
    }

    private void section(int title) {
        heading = title;

    }

    private boolean include(int label) {
        if(sectionId!=0){
            if(key.isEmpty())key="row_"+label;
            boolean ghost=sectionId==R.string.NormaGhost && !key.equals("show_ghost_status") && !key.equals("ghost_per_account");
            var e=new PanelSearch.Entry(sectionId,label,key,(ghost?MemoPrefs.profile(values,uid):values).opt(key),
                    (ghost?defaults.optJSONObject("ghost"):defaults).opt(key),ghost);
            all.put(key,e);
            if(e.changed())changes.put(key,e);
            if(searching){
                if(page==0 && focus.equals(key))scroll.postDelayed(()->{if(getParentActivity()!=null && focus.equals(e.key())){focus="";jump(e);}},500);
                if((page!=R.string.NormaChanged || e.changed()) && e.hit(query) && !(page==0 && query.isEmpty())){
                    var hit=new TextDetailSettingsCell(list.getContext());hit.setTextAndValueAndIcon(getString(label),getString(sectionId),RowIcons.of(key,label),true);
                    boolean state=active;active=true;add(hit,()->jump(e));active=state;bind(hit,e);
                }
                key="";return false;
            }
        }
        if (heading != 0) {
            HeaderCell header = new HeaderCell(list.getContext());
            header.setText(getString(heading));
            if (list.getChildCount() > 0) list.addView(new View(list.getContext()), -1, AndroidUtilities.dp(10));
            add(header, null);
            heading = 0;
        }
        return true;
    }

    private void add(View cell, Runnable click) {
        int white = getThemedColor(Theme.key_windowBackgroundWhite);
        if (click == null) cell.setBackgroundColor(white);
        else {
            cell.setBackground(Theme.getSelectorDrawable(true));
            cell.setOnClickListener(v -> click.run());
            if (!active) {
                cell.setEnabled(false);
                cell.setAlpha(.45f);
            }
        }
        list.addView(cell, -1, -2);
    }

    private void row(int label, CharSequence value, Runnable click) {
        if(key.isEmpty())key=label==R.string.NormaMenuOrder?"message_menu":label==R.string.NormaNotes?"notes":
                label==R.string.NormaMarkStyle?"deleted_mark":label==R.string.NormaLimit?"media_limit_mb":
                label==R.string.NormaSilent?"silent_mode":label==R.string.NormaStoryMode?StoryMode.KEY:
                label==R.string.NormaPeerId?"show_peer_id":label==R.string.RoundVideoSettings?"round_video_quality":"";
        if (!include(label)) return;
        TextSettingsCell cell = new RowIcons.Value(list.getContext());
        cell.setIcon(RowIcons.of(key, label));
        cell.setTextAndValue(getString(label), value, true);
        add(cell, click);
        if(sectionId!=0)bind(cell,all.get(key));
        key="";
    }

    private void info(int id) {
        TextInfoPrivacyCell cell = new TextInfoPrivacyCell(list.getContext());
        cell.setText(getString(id));
        list.addView(cell, -1, -2);
    }

    private void switches(JSONObject source, String[] keys, int... labels) {
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            if (key.equals("show_ghost_status") && keys==MemoBackup.GHOST) continue;
            if (key.equals("show_label") && sectionId==R.string.NormaLook) section(R.string.NormaAppearance);
            if (key.equals("read_after_reply")) section(R.string.NormaGhostActions);
            if((key.equals("show_label") || key.equals("translucent")) && sectionId!=R.string.NormaLook)continue;
            this.key=key;
            if (!include(labels[i])) continue;
            active = switch (key) {
                case "save_media", "save_expired", "show_label", "translucent" -> source.optBoolean("save_deleted", true);
                case "save_bots" -> source.optBoolean("save_deleted", true) || source.optBoolean("save_edits", true);
                case "filters_in_chats", "hide_blocked" -> source.optBoolean("filters_enabled", true);
                case "filter_show" -> source.optBoolean("filters_enabled", true) && source.optBoolean("filters_in_chats", true);
                case "beacon_muted" -> !source.optString("beacon_words").isEmpty();
                case "offline_after_online" -> source.optBoolean("enabled") && !source.optBoolean("hide_online", true);
                case "read_after_reply", "read_after_reaction", "read_after_poll" -> source.optBoolean("enabled") && source.optBoolean("hide_read", true);
                default -> keys != MemoBackup.GHOST || key.equals("enabled") || source.optBoolean("enabled");
            };
            var cell = new RowIcons.Check(list.getContext());
            cell.setIcon(RowIcons.of(key, labels[i]));
            cell.setTextAndCheck(getString(labels[i]), source.optBoolean(key, MemoBackup.defaultOn(key)), true);
            add(cell, () -> {
                boolean value = !cell.isChecked();
                if (key.equals("enabled") && keys==MemoBackup.GHOST) Ghost.toggle(currentAccount,getContext());
                else if (keys == MemoBackup.GHOST) {
                    MemoPrefs.setGhost(uid, key, value);
                    if(value && key.startsWith("read_after_")) Ghost.warn(getContext(),uid);
                }
                else change(key, value);
                cell.setChecked(value);
                redraw();
            });
            bind(cell,all.get(key));this.key="";
            active = true;
        }
    }

    private void choice(JSONObject root, String key, int label, Object[] values, String[] names) {
        int selected = Math.max(0, java.util.Arrays.asList(values).indexOf(root.opt(key)));
        this.key=key;row(label, names[selected], () -> showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(label))
                .setItems(names, (dialog, index) -> { change(key, values[index]); redraw(); }).create()));
    }

    private void change(String key, Object value) {
        try {
            JSONObject patch = new JSONObject().put(key, value);
            if ("translucent".equals(key)) patch.put("translucent_explicit", true);
            SettingsTransfer.apply(patch);
            if ("compact_chats".equals(key) || "original_look".equals(key)) NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        }
        catch (JSONException e) { error(); }
    }

    private void redraw() {
        if (list == null) return;
        list.removeAllViews();
        active = true;
        heading = 0;
        try {
            JSONObject root = SettingsTransfer.export();
            if(page==R.string.NormaNotes){notes();return;}
            sectionId=0;key="";changes.clear();all.clear();values=root;
            defaults=MemoBackup.merge(new JSONObject(),new JSONObject());
            boolean searchAll=searching=page==0 || page==R.string.NormaChanged || !query.isEmpty();
            if(page==0 && query.isEmpty())home();
            if (page == R.string.NormaHistory || searchAll) {
                sectionId=R.string.NormaHistory;
                row(R.string.NormaArchive,null,()->presentFragment(new ArchiveScreen(0)));
                row(R.string.NormaCopySaved,null,()->presentFragment(new SavedDialogs()));
                choice(root,"save_chat_on_delete",R.string.NormaCopySave,new Object[]{"ask","always"},new String[]{getString(R.string.NormaCopyAsk),getString(R.string.NormaCopyAlways)});
                section(R.string.NormaStorageOptions);
                switches(root, MemoBackup.HISTORY, R.string.NormaDeleted, R.string.NormaEdits, R.string.NormaBots,
                        R.string.NormaMedia, R.string.NormaExpired, R.string.NormaLabel, R.string.NormaFade);
                active = true;
                switches(root,MemoBackup.DISPLAY,R.string.NormaLogTime,R.string.NormaLogFold,R.string.NormaLogPreview,R.string.NormaKeepOnce);
                if (!searchAll) info(R.string.NormaKeepOnceHint);
                switches(root, MemoBackup.OBSERVE, R.string.NormaObservedRead, R.string.NormaObservedSeen, R.string.NormaPencil);
            }
            if(page==R.string.NormaLook || searchAll){
                sectionId=R.string.NormaLook;
                switches(root,new String[]{"original_look"},R.string.NormaOriginalLook);
                if (!searchAll) info(R.string.NormaOriginalHint);
                if (!searching) preview(root);
                section(R.string.NormaBubbles);
                if (!AndroidUtilities.isTablet())
                    slider(root,"bubble_width",R.string.NormaBubbleWidth,320,Look.WIDTH,Look.WIDTH,value->Look.percent(value)+"%");
                slider(root,"bubble_radius",R.string.NormaBubbleRadius,1,Look.RADIUS,Look.RADIUS,Integer::toString);
                switches(root,new String[]{"show_label","translucent"},R.string.NormaLabel,R.string.NormaFade);
                if (root.optBoolean("save_deleted") && root.optBoolean("translucent"))
                    slider(root,"deleted_opacity",R.string.NormaOpacity,30,100,Look.OPACITY,value->value+"%");
                String mark = root.optString("deleted_mark");
                String[] marks = {"trash","cross","eye","none"};
                String[] styles = {getString(R.string.NormaTrash), "×", getString(R.string.NormaEyeMark), getString(R.string.NormaNoneMark), getString(R.string.NormaCustomMark)};
                int style = java.util.Arrays.asList(marks).indexOf(mark);
                row(R.string.NormaMarkStyle, style < 0 ? mark : styles[style], () -> showDialog(new AlertDialog.Builder(getContext())
                        .setTitle(getString(R.string.NormaMarkStyle)).setItems(styles, (dialog,index) -> {
                            if (index < marks.length) { change("deleted_mark",marks[index]); redraw(); return; }
                            EditText field = new EditText(getContext());
                            field.setSingleLine(true);
                            field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(16)});
                            field.setHint(getString(R.string.NormaMarkHint));
                            if (style < 0) field.setText(mark);
                            showDialog(new AlertDialog.Builder(getContext()).setTitle(styles[4]).setView(field)
                                    .setPositiveButton(getString(R.string.OK), (a,b) -> {
                                        String value = field.getText().toString().trim();
                                        if (!value.isEmpty()) change("deleted_mark", value);
                                        redraw();
                                    }).create());
                        }).create()));
                if (!searching) marks();
                section(R.string.NormaChatList);
                slider(root,"avatar_radius",R.string.NormaAvatarRadius,1,Look.AVATARS,Look.AVATARS,value->value==Look.AVATARS?getString(R.string.NormaCircle):value*2+"%");
                switches(root,new String[]{"compact_chats"},R.string.NormaCompactChats);
                if (UserConfig.getActivatedAccountsCount() > 1) {
                    int color = Look.accent(uid);
                    row(R.string.NormaAccent, color == 0 ? getString(R.string.NormaNoColor) : Look.dot(color, ""), this::accent);
                }
                section(R.string.AutoNightTheme);
                key = "night_schedule";
                row(R.string.NormaNight, getString(switch (Theme.selectedAutoNightType) {
                    case Theme.AUTO_NIGHT_TYPE_SCHEDULED -> R.string.AutoNightScheduled;
                    case Theme.AUTO_NIGHT_TYPE_AUTOMATIC -> R.string.AutoNightAdaptive;
                    case Theme.AUTO_NIGHT_TYPE_SYSTEM -> R.string.AutoNightSystemDefault;
                    default -> R.string.AutoNightDisabled;
                }), () -> presentFragment(new org.telegram.ui.ThemeActivity(org.telegram.ui.ThemeActivity.THEME_TYPE_NIGHT)));
            }
            if(page==R.string.NormaHistory || searchAll){
                sectionId=R.string.NormaHistory;
                section(R.string.NormaMedia);
                switches(root, MemoBackup.CHAT_MEDIA, R.string.NormaPersonalMedia, R.string.NormaPrivateGroup, R.string.NormaPublicGroup,
                        R.string.NormaPrivateChannel, R.string.NormaPublicChannel);
                Integer[] caps = {0, 5, 20, 50, 100, 500};
                String[] sizesMb = {getString(R.string.NormaUnlimited),"5 MB","20 MB","50 MB","100 MB","500 MB"};
                choice(root,"media_wifi_mb",R.string.NormaWifi,caps,sizesMb);
                choice(root,"media_mobile_mb",R.string.NormaMobile,caps,sizesMb);
                active = root.optBoolean("save_deleted") && root.optBoolean("save_media");
                int limit = root.getInt("media_limit_mb");
                row(R.string.NormaLimit, limit == 0 ? getString(R.string.NormaUnlimited) : AndroidUtilities.formatFileSize(limit * 1048576L), () -> {
                    int[] sizes = {256, 512, 1024, 2048, 4096, 8192, 0};
                    String[] choices = new String[sizes.length];
                    for (int i = 0; i < sizes.length; i++) choices[i] = sizes[i] == 0 ? getString(R.string.NormaUnlimited) : AndroidUtilities.formatFileSize(sizes[i] * 1048576L);
                    showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(R.string.NormaLimit))
                            .setItems(choices, (d, i) -> { change("media_limit_mb", sizes[i]); redraw(); }).create());
                });
                active = true;
                if (!searchAll) info(R.string.NormaPrivacy);
            }
            if (page == R.string.NormaGhost || searchAll) {
                sectionId=R.string.NormaGhost;
                section(R.string.NormaGhost);
                switches(root, new String[]{"ghost_per_account"}, R.string.NormaSeparate);
                switches(MemoPrefs.ghost(uid), MemoBackup.GHOST, R.string.NormaGhost, R.string.NormaReadHide,
                        R.string.NormaViews, R.string.NormaOnline, R.string.NormaTyping, R.string.NormaOffline,
                        R.string.NormaReply, R.string.NormaSchedule, R.string.NormaOnReaction, R.string.NormaOnPoll, R.string.NormaGhostIcon);
                active = true;
                switches(root,new String[]{"show_ghost_status"},R.string.NormaGhostIcon);
                row(R.string.NormaDuration,GhostSession.remaining(uid),()->GhostSession.panel(currentAccount,getContext(),this::redraw));
                String[] policies = {"never", "ghost", "always"};
                String[] descriptions = {getString(R.string.NormaNever), getString(R.string.NormaWhenGhost), getString(R.string.NormaAlways)};
                JSONObject current = MemoPrefs.ghost(uid);
                String policy = current.optString("silent_mode", current.optBoolean("send_silently") ? "ghost" : "never");
                row(R.string.NormaSilent, descriptions[Math.max(0, java.util.Arrays.asList(policies).indexOf(policy))],
                        () -> showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(R.string.NormaSilent))
                                .setItems(descriptions, (dialog, index) -> { MemoPrefs.setGhost(uid, "silent_mode", policies[index]); redraw(); }).create()));
                section(R.string.NormaStoryMode);
                String[] modes = {getString(R.string.NormaAsk), getString(R.string.NormaAlwaysHidden), getString(R.string.NormaAlwaysOpen)};
                JSONObject profile = MemoPrefs.ghost(uid);
                active = !profile.optBoolean("enabled") || !profile.optBoolean("hide_story_views", true);
                int mode = java.util.Arrays.asList(StoryMode.VALUES).indexOf(StoryMode.decide(profile, false));
                row(R.string.NormaStoryMode, modes[mode], () -> showDialog(new AlertDialog.Builder(getContext())
                        .setTitle(getString(R.string.NormaStoryMode)).setItems(modes, (dialog, index) -> {
                            MemoPrefs.setGhost(uid, StoryMode.KEY, StoryMode.VALUES[index]);
                            redraw();
                        }).create()));
                active = true;
                if (!searchAll) info(R.string.NormaLimits);
            }
            if (page == R.string.NormaFilters || searchAll) {
                sectionId=R.string.NormaFilters;
                section(R.string.NormaFilters);
                switches(root, MemoBackup.FILTERS, R.string.NormaFilterEnable, R.string.NormaFilterChats, R.string.NormaBlocked, R.string.NormaFilterShow);
                section(R.string.NormaRulesHeading);
                active = root.optBoolean("filters_enabled");
                row(R.string.NormaAddRule, null, () -> RuleEditor.edit(this, null, this::redraw));
                var rules = root.getJSONArray("filters");
                for (int i = 0; i < rules.length(); i++) {
                    JSONObject rule = rules.optJSONObject(i);
                    if (rule == null) continue;
                    if (!searchAll) {
                        TextSettingsCell cell = new RowIcons.Value(list.getContext());
                        cell.setIcon(R.drawable.msg_text_check);
                        long place = rule.optLong("peer");
                        cell.setTextAndValue(Rules.title(rule), !rule.optBoolean("enabled", true) ? getString(R.string.NormaRulePaused) :
                                place == 0 ? null : RuleEditor.name(currentAccount, place), true);
                        add(cell, () -> RuleEditor.edit(this, rule, this::redraw));
                        cell.setOnLongClickListener(v -> { RuleEditor.options(this, cell, rule, this::redraw); return true; });
                    }
                }
                row(R.string.NormaHidden, Integer.toString(root.getJSONArray("shadow_ban").length()), () -> RuleEditor.bans(this, this::redraw));
                active = true;
                if (!searchAll) info(R.string.NormaRuleHint);
                section(R.string.NormaCopy);
                row(R.string.NormaCopyFilters,null,() -> AndroidUtilities.addToClipboard(filterData(root).toString()));
                row(R.string.NormaPasteFilters,null,() -> {
                    try {
                        var clipboard = (android.content.ClipboardManager)getContext().getSystemService(Context.CLIPBOARD_SERVICE);
                        mergeFilters(new JSONObject(clipboard.getPrimaryClip().getItemAt(0).coerceToText(getContext()).toString()));
                    } catch (Exception e) { error(); }
                });
                row(R.string.NormaExport,null,() -> MemoShare.json(getParentActivity(),"filters",filterData(root).toString()));
                row(R.string.NormaImport,null,() -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),IMPORT_FILTERS));
            }
            if (page == R.string.NormaChats || searchAll) {
                sectionId=R.string.NormaChats;
                section(R.string.NormaChats);
                String[] formats = {"off", "telegram", "bot_api"};
                String[] names = {getString(R.string.NotificationsOff), "Telegram", "Bot API"};
                int format = java.util.Arrays.asList(formats).indexOf(root.optString("show_peer_id"));
                row(R.string.NormaPeerId, names[Math.max(0, format)], () ->
                        showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(R.string.NormaPeerId))
                                .setItems(names, (d, i) -> { change("show_peer_id", formats[i]); redraw(); }).create()));
                switches(root, java.util.Arrays.copyOf(MemoBackup.CHATS, 6), R.string.NormaSeconds, R.string.NormaAds,
                        R.string.NormaStories, R.string.NormaSimilar, R.string.NormaPremium, R.string.NormaAll);
                String[] waits = new String[ChatList.WAITS.length];
                for (int i = 0; i < waits.length; i++) waits[i] = i == 0 ? getString(R.string.NotificationsOff) : ChatList.duration(ChatList.WAITS[i] * 3600);
                choice(root,"unanswered_hours",R.string.NormaUnanswered,ChatList.WAITS,waits);
                choice(root,"swipe_right",R.string.NormaSwipeRight,ChatList.SWIPES,new String[]{getString(R.string.NotificationsOff),
                        getString(R.string.SwipeSettingsPin),getString(R.string.SwipeSettingsRead),getString(R.string.SwipeSettingsArchive),
                        getString(R.string.SwipeSettingsMute),getString(R.string.SwipeSettingsDelete)});
                if (!searchAll) info(R.string.NormaSwipeHint);
                section(R.string.NormaAlerts);
                key="beacon_words";
                String words=root.optString("beacon_words");
                row(R.string.NormaBeacons,words.isEmpty()?getString(R.string.NotificationsOff):words,()->
                        Notes.ask(this,getString(R.string.NormaBeacons),words,value->{change("beacon_words",Alerts.words(value));redraw();}));
                switches(root,new String[]{"beacon_muted","keep_deleted_notification"},R.string.NormaBeaconMuted,R.string.NormaKeepNotice);
                if (!searchAll) info(R.string.NormaBeaconHint);
                section(R.string.NormaToolMore);
                for (int i:new int[]{0,1,2,7,8})
                    choice(root,MemoBackup.MENU[i],MessageTools.titles[i],new String[]{"shown","hidden","more"},
                            new String[]{getString(R.string.NormaShown),getString(R.string.NormaMenuHidden),getString(R.string.NormaToolMore)});
                section(R.string.NormaControls);
                choice(root,"channel_button",R.string.NormaChannelButton,new String[]{"mute","discussion","hide"},
                        new String[]{getString(R.string.NormaSound),getString(R.string.NormaDiscussion),getString(R.string.NormaMenuHidden)});
                switches(root, MemoBackup.INPUT,
                        R.string.NormaInputAttach,
                        R.string.NormaInputBots,
                        R.string.NormaInputEmoji,
                        R.string.NormaInputMic,
                        R.string.NormaInputTimer,
                        R.string.NormaInputGift,
                        R.string.NormaInputAi,
                        R.string.NormaInputPopup,
                        R.string.NormaReactChannel,
                        R.string.NormaReactGroup,
                        R.string.NormaReactPrivate,
                        R.string.NormaFwdCount,
                        R.string.NormaNoSideShare,
                        R.string.NormaNoLinkWarning,
                        R.string.NormaNameLink,
                        R.string.NormaLinkPreview,
                        R.string.NormaZalgo);
            }
            if(page==R.string.NormaMediaSection || searchAll){
                sectionId=R.string.NormaMediaSection;
                switches(root,new String[]{"voice_autoplay","voice_resume","round_light"},R.string.NormaVoiceNext,R.string.NormaVoiceResume,R.string.NormaRoundLight);
                section(R.string.NormaStickerTitle);
                choice(root, "recent_stickers_limit", R.string.NormaRecentLimit, new Integer[]{30, 100, 200, 0},
                        new String[]{"30", "100", "200", getString(R.string.NormaUnlimited)});
                switches(root, MemoBackup.STICKERS, R.string.NormaOnlyAdded, R.string.NormaNoGreeting);
                switches(root,new String[]{"frequent_stickers"},R.string.NormaFrequent);
                section(R.string.NormaConfirm);
                switches(root, java.util.Arrays.copyOfRange(MemoBackup.CHATS, 6, 10),
                        R.string.NormaSticker, R.string.NormaGif, R.string.NormaVoice, R.string.NormaRound);

                section(R.string.RoundVideoSettings);
                row(R.string.RoundVideoSettings, RoundVideoSettingsActivity.presetLabel(), () -> presentFragment(new RoundVideoSettingsActivity()));
                row(R.string.RoundCheck, null, () -> presentFragment(new RoundCameraCheckActivity()));
            }
            if(page==R.string.NormaTools || searchAll){
                sectionId=R.string.NormaTools;
                row(R.string.NormaMenuOrder,null,()->presentFragment(new MenuOrder()));
                row(R.string.NormaNotes,null,()->presentFragment(new MemoPanel(R.string.NormaNotes)));
                section(R.string.NormaStream);
                stream();
                if (!searchAll) info(R.string.NormaStreamHint);
                section(R.string.NormaState);
                key="recording";row(R.string.NormaStateRecord, getString(root.optBoolean("save_deleted") ? R.string.NormaStateOn : R.string.NormaStateOff), () -> presentFragment(history()));
                key="battery";row(R.string.NormaStateBattery, getString(background()), () -> getParentActivity().startActivity(
                        new Intent(background() == R.string.NormaBatterySaver ? android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                                : android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", getContext().getPackageName(), null))));
                key="delivery";row(R.string.NormaDelivery, getString(Push.works() ? R.string.NormaDeliveryGoogle : R.string.NormaDeliveryOwn), () -> presentFragment(new org.telegram.ui.NotificationsSettingsActivity()));
                if (android.os.Build.VERSION.SDK_INT >= 26 && !Push.works()) {
                    key="connection_notice";row(R.string.NormaConnection, getString(R.string.NormaChannel), () -> Push.channelSettings(getParentActivity()));
                }
                String tag = Releases.available(list.getContext());
                if (!tag.isEmpty()) {
                    key="updates";row(R.string.NormaReleases, tag, () -> Releases.manual(getParentActivity()));
                } else {
                    key="updates";row(R.string.NormaCheckUpdate, Releases.VERSION, () -> Releases.manual(getParentActivity()));
                }
                if (!searchAll) info(R.string.NormaStateHint);
                section(R.string.NormaVaultTitle);
                key="vault_save";row(R.string.NormaVaultSave, null, vault::save);
                key="vault_load";row(R.string.NormaVaultLoad, null, vault::load);
                key="vault_weekly";row(R.string.NormaWeekly, vault.weekly(), vault::schedule);
                key="vault_check";row(R.string.NormaVaultCheck, null, vault::check);
                if (!searchAll) info(R.string.NormaVaultHint);
                section(R.string.NormaSettingsFile);
                row(R.string.NormaExport, null, () -> {
                    try { MemoShare.json(getParentActivity(), "normagram", SettingsTransfer.file()); }
                    catch (JSONException e) { error(); }
                });
                row(R.string.NormaImport, null, () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT));
            }
            sectionId=0;heading=0;active=true;
            if(!searching && !changes.isEmpty())row(R.string.NormaResetSection,null,()->{
                var delta=new LinkedHashMap<String,Object>();
                for(var e:changes.values())delta.put(e.key(),e.standard());
                confirm(R.string.NormaResetSection,delta);
            });
            if (list.getChildCount() == 0) info(R.string.NormaNoResults);
        } catch (JSONException e) { error(); }
    }

    private void stream() {
        key = "stream_mode";
        if (!include(R.string.NormaStreamHide)) return;
        var cell = new RowIcons.Check(list.getContext());
        cell.setIcon(RowIcons.of(key, R.string.NormaStreamHide));
        cell.setTextAndCheck(getString(R.string.NormaStreamHide), StreamMode.on(), true);
        add(cell, () -> {
            StreamMode.set(!StreamMode.on());
            cell.setChecked(StreamMode.on());
        });
        bind(cell, all.get(key));
        key = "";
    }

    private int background() {
        var context = ApplicationLoader.applicationContext;
        if (android.os.Build.VERSION.SDK_INT >= 28 && ((android.app.ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).isBackgroundRestricted())
            return R.string.NormaBatteryOff;
        return ((android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(context.getPackageName())
                ? R.string.NormaBatteryFree : R.string.NormaBatterySaver;
    }

    private void slider(JSONObject root, String key, int label, int low, int high, int standard, java.util.function.IntFunction<String> format) {
        this.key = key;
        if (!include(label)) return;
        var cell = new LookSlider(list.getContext(), RowIcons.of(key, label), getString(label), low, high, standard, Math.max(low, Math.min(high, root.optInt(key, standard))), format, (value, done) -> {
            Look.show(key, value);
            refreshPreview();
            if (!done) return;
            change(key, value);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        });
        add(cell, null);
        if (sectionId != 0) bind(cell, all.get(key));
        this.key = "";
    }

    private void accent() {
        int[] names = {R.string.NormaRed, R.string.NormaOrange, R.string.NormaViolet, R.string.NormaGreen, R.string.NormaCyan, R.string.NormaBlue, R.string.NormaPink};
        CharSequence[] items = new CharSequence[names.length + 1];
        for (int i = 0; i < names.length; i++) items[i] = Look.dot(Look.COLORS[i], getString(names[i]));
        items[names.length] = getString(R.string.NormaNoColor);
        showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(R.string.NormaAccent)).setItems(items, (dialog, index) -> {
            String hex = index == names.length ? "" : String.format(Locale.ROOT, "#%06x", Look.COLORS[index] & 0xffffff);
            change("account_accents", new JSONObject(Map.of(Long.toString(uid), hex)));
            redraw();
        }).create());
    }

    private void marks() {
        var line = new LinearLayout(list.getContext());
        int[][] colors = {{0xffffffff, 0xff8a939b}, {0xff212d3b, 0xff8fa0b1}};
        for (int[] pair : colors) {
            var sample = new android.widget.TextView(list.getContext());
            sample.setText(MemoChat.label(ChatOptions.time((int) (System.currentTimeMillis() / 1000)), new MessageObject(currentAccount, new org.telegram.tgnet.TLRPC.TL_message(), false, false)));
            sample.setTextColor(pair[1]);
            sample.setBackgroundColor(pair[0]);
            sample.setGravity(android.view.Gravity.CENTER);
            line.addView(sample, new LinearLayout.LayoutParams(0, AndroidUtilities.dp(40), 1));
        }
        list.addView(line, -1, -2);
    }

    private void refreshPreview() {
        if (bubbles != null) for (var cell : bubbles) {
            cell.getMessageObject().resetLayout();
            cell.requestLayout();
            cell.invalidate();
        }
    }

    private void preview(JSONObject root) {
        var cell = new org.telegram.ui.Cells.ThemePreviewMessagesCell(list.getContext(), parentLayout, 0);
        bubbles = cell.getCells();
        long self = uid == 0 ? 1 : uid;
        for (int i = 0; i < bubbles.length; i++) {
            var msg = new org.telegram.tgnet.TLRPC.TL_message();
            msg.id = i + 1;
            msg.out = i == 1;
            msg.flags = 259;
            msg.dialog_id = 1;
            msg.date = (int) (System.currentTimeMillis() / 1000) - 60 * (2 - i);
            msg.from_id = new TLGen_Peer_peerUser();
            msg.from_id.user_id = self;
            msg.peer_id = new TLGen_Peer_peerUser();
            msg.peer_id.user_id = self;
            msg.message = getString(i == 0 ? R.string.NormaPreviewBubble : R.string.NormaPreviewReply);
            var obj = new MessageObject(currentAccount, msg, true, false);
            obj.eventId = 1;
            if (i == 0) {
                obj.forceAvatar = true;
                obj.memoDeleted = true;
                obj.memoLabel = root.optBoolean("show_label");
                obj.memoTranslucent = root.optBoolean("translucent");
            }
            obj.resetLayout();
            bubbles[i].isChat = i == 0;
            bubbles[i].setMessageObject(obj, null, false, false, false);
        }
        list.addView(cell, -1, -2);
    }
    private void error() {
        if (getParentActivity() != null) Toast.makeText(getParentActivity(), getString(R.string.NormaFailed), Toast.LENGTH_SHORT).show();
    }

    private void mergeFilters(JSONObject incoming) throws JSONException {
        var merged = Rules.merge(MemoPrefs.data(), incoming);
        showDialog(new AlertDialog.Builder(getContext()).setTitle(getString(R.string.NormaImport))
                .setMessage(LocaleController.formatString(R.string.NormaMergeSummary, merged.added(), merged.same(), merged.broken()))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(merged.added() == 0 ? R.string.OK : R.string.Add), (d, i) -> {
                    if (merged.added() == 0) return;
                    try { SettingsTransfer.apply(merged.patch()); redraw(); } catch (JSONException e) { error(); }
                }).create());
    }

    private JSONObject filterData(JSONObject input) {
        JSONObject output = new JSONObject();
        try {
            for (String key : new String[]{"filters","filter_exclusions","shadow_ban"})
                if (input.has(key)) output.put(key,input.getJSONArray(key));
        } catch (JSONException e) { FileLog.e(e); return new JSONObject(); }
        return output;
    }

    @Override public void onActivityResultFragment(int code, int result, Intent data) {
        if (vault.result(code, result, data)) return;
        if (code != IMPORT && code != IMPORT_FILTERS || result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Utilities.globalQueue.postRunnable(() -> {
            try (InputStream in = ApplicationLoader.applicationContext.getContentResolver().openInputStream(data.getData())) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1;) {
                    if (bytes.size() + n > 2097152) throw new java.io.IOException("Settings file too large");
                    bytes.write(buffer, 0, n);
                }
                JSONObject patch = new JSONObject(bytes.toString("UTF-8"));
                AndroidUtilities.runOnUIThread(() -> {
                    if (getParentActivity() == null || uid != Memo.account(currentAccount)) return;
                    try {
                        if (code == IMPORT_FILTERS) { mergeFilters(patch); return; }
                        SettingsTransfer.apply(patch);
                        redraw();
                        Toast.makeText(getParentActivity(), getString(R.string.NormaDone), Toast.LENGTH_SHORT).show();
                    } catch (JSONException e) { error(); }
                });
            } catch (Exception e) { AndroidUtilities.runOnUIThread(this::error); }
        });
    }
}
