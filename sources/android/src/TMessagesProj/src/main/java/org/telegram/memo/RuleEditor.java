package org.telegram.memo;
import org.telegram.tlgen.*;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import org.json.*;
import org.telegram.messenger.*;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Cells.*;
import org.telegram.ui.*;
import org.telegram.ui.Components.*;
import java.util.*;
import java.util.function.LongConsumer;
import static org.telegram.messenger.LocaleController.*;

public final class RuleEditor extends BaseFragment {
    public static final int DETAILS = 85004;
    private static final int CHATS=10, PAGE=20, EXAMPLES=3;

    private record Sample(long dialog,long peer,String text) {}
    private final JSONObject rule;
    private final Runnable saved;
    private final long id;
    private final List<Long> except;
    private long peer;
    private boolean regex,more,ready;
    private EditTextCell field;
    private TextCheckCell enabled,insensitive,inverse,expression;
    private TextInfoPrivacyCell state,preview;
    private TextSettingsCell scope;
    private LinearLayout exceptions,extra;
    private ActionBarMenuItem done;
    private List<Sample> samples=List.of();
    private int turn;

    private RuleEditor(JSONObject rule,Runnable saved) {
        this.rule=rule;
        this.saved=saved;
        id=rule.optLong("id",System.currentTimeMillis());
        peer=rule.optLong("peer");
        except=Rules.exceptions(id);
        regex=Rules.phrase(rule.optString("pattern"))==null;
        more=regex || rule.optBoolean("reversed");
    }

    static void edit(BaseFragment host,JSONObject existing,Runnable refresh) {
        host.presentFragment(new RuleEditor(existing==null?new JSONObject():existing,refresh));
    }

    public static void phrase(CharSequence text) {
        if (!(LaunchActivity.getSafeLastFragment() instanceof ChatActivity chat) || text==null) return;
        String value=text.toString().trim();
        if (value.isEmpty()) return;
        try {
            long scope=FilterRules.peer(chat.getDialogId(),ChatObject.isChannel(chat.getCurrentChat()));
            edit(chat,new JSONObject().put("peer",scope).put("ignore_case",true).put("pattern",Rules.quote(value.substring(0,Math.min(value.length(),256)))),
                    ()->AndroidUtilities.runOnUIThread(()->MessageTools.refresh(chat),400));
        } catch (JSONException e) {FileLog.e(e);}
    }

    static String name(int slot,long peer) {
        String title=DialogObject.getName(slot,CopyHistory.localId(peer));
        return android.text.TextUtils.isEmpty(title)?Long.toString(peer):title;
    }

    private TextCheckCell check(LinearLayout group,int label,boolean value) {
        var cell=new RowIcons.Check(getContext());
        cell.setIcon(label == R.string.NormaCase ? R.drawable.msg_text_outlined :
                label == R.string.NormaRegex ? R.drawable.menu_hashtag :
                label == R.string.NormaInverse ? R.drawable.msg_retry : R.drawable.msg_text_check);
        cell.setTextAndCheck(getString(label),value,true);
        cell.setBackground(Theme.getSelectorDrawable(true));
        cell.setOnClickListener(v->{cell.setChecked(!cell.isChecked());update();});
        group.addView(cell,-1,-2);
        return cell;
    }

    private TextSettingsCell row(LinearLayout group,int label,String value,Runnable click) {
        var cell=new RowIcons.Value(getContext());
        cell.setIcon(label == R.string.NormaRuleChat ? R.drawable.msg_discussion :
                label == R.string.NormaRuleMore ? R.drawable.msg_customize :
                label == R.string.NormaRuleAddExcept ? R.drawable.msg_add : R.drawable.msg_block);
        cell.setTextAndValue(getString(label),value,true);
        cell.setBackground(Theme.getSelectorDrawable(true));
        cell.setOnClickListener(v->click.run());
        group.addView(cell,-1,-2);
        return cell;
    }

    private void header(LinearLayout group,int label) {
        var header=new HeaderCell(getContext());
        header.setText(getString(label));
        header.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        group.addView(header,-1,-2);
    }

    private TextInfoPrivacyCell info(LinearLayout group) {
        var cell=new TextInfoPrivacyCell(getContext());
        group.addView(cell,-1,-2);
        return cell;
    }

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(getString(rule.has("id")?R.string.NormaEditRule:R.string.NormaAddRule));
        done=actionBar.createMenu().addItemWithWidth(1,R.drawable.ic_ab_done,AndroidUtilities.dp(56));
        done.setContentDescription(getString(R.string.Save));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){
            @Override public void onItemClick(int item) {if (item==-1) finishFragment(); else if (ready) save();}
        });
        var scroll=new ScrollView(context);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray));
        var body=new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0,0,0,AndroidUtilities.dp(48));
        scroll.addView(body);
        header(body,R.string.NormaPhrase);
        field=new EditTextCell(context,getString(R.string.NormaPhraseHint),true) {
            @Override protected void onTextChanged(CharSequence text) {if (preview!=null) update();}
        };
        field.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        field.setText(regex?rule.optString("pattern"):Rules.phrase(rule.optString("pattern")));
        body.addView(field,-1,-2);
        state=info(body);
        header(body,R.string.NormaRulePlace);
        scope=row(body,R.string.NormaRuleChat,"",()->{
            if (peer!=0) {peer=0;load();update();} else pick(chosen->{peer=chosen;load();update();});
        });
        exceptions=new LinearLayout(context);
        exceptions.setOrientation(LinearLayout.VERTICAL);
        body.addView(exceptions,-1,-2);
        info(body);
        insensitive=check(body,R.string.NormaCase,rule.optBoolean("ignore_case",true));
        enabled=check(body,R.string.NormaRuleOn,rule.optBoolean("enabled",true));
        row(body,R.string.NormaRuleMore,null,()->{more=!more;extra.setVisibility(more?View.VISIBLE:View.GONE);});
        extra=new LinearLayout(context);
        extra.setOrientation(LinearLayout.VERTICAL);
        extra.setVisibility(more?View.VISIBLE:View.GONE);
        expression=check(extra,R.string.NormaRegex,regex);
        expression.setOnClickListener(v->expression(!regex));
        inverse=check(extra,R.string.NormaInverse,rule.optBoolean("reversed"));
        body.addView(extra,-1,-2);
        preview=info(body);
        load();
        update();
        return fragmentView=scroll;
    }

    private void expression(boolean on) {
        String text=field.getText().toString(), plain=on?null:Rules.phrase(text);
        regex=on;
        expression.setChecked(on);
        field.setText(on?Rules.quote(text):plain==null?text:plain);
        update();
    }

    private void pick(LongConsumer chosen) {pick(this,chosen);}

    private static void pick(BaseFragment host,LongConsumer chosen) {
        var args=new Bundle();
        args.putBoolean("onlySelect",true);
        args.putBoolean("checkCanWrite",false);
        var chats=new DialogsActivity(args);
        chats.setDelegate((screen,dids,message,param,notify,date,repeat,topics)->{
            if (!dids.isEmpty()) {
                long did=dids.get(0).dialogId;
                chosen.accept(FilterRules.peer(did,ChatObject.isChannel(host.getMessagesController().getChat(-did))));
            }
            screen.finishFragment();
            return true;
        });
        host.presentFragment(chats);
    }

    private String pattern() {
        String text=field.getText().toString();
        return regex?text:Rules.quote(text.trim());
    }

    private void update() {
        scope.setTextAndValue(getString(R.string.NormaRuleChat),peer==0?getString(R.string.NormaRuleAll):name(currentAccount,peer)+"  ×",true);
        exceptions.removeAllViews();
        if (peer==0) {
            for (long item:new ArrayList<>(except)) row(exceptions,R.string.NormaRuleExcept,name(currentAccount,item)+"  ×",()->{except.remove(item);update();});
            row(exceptions,R.string.NormaRuleAddExcept,null,()->pick(chosen->{if (!except.contains(chosen)) except.add(chosen);update();}));
        }
        String pattern=pattern();
        var problem=pattern.isEmpty()?null:Rules.check(pattern);
        ready=problem==null && !pattern.isEmpty();
        done.setEnabled(ready);
        done.setAlpha(ready?1f:.4f);
        state.setText(problem!=null?formatString(problem.label(),problem.at()):getString(regex?R.string.NormaRegexHint:R.string.NormaPhraseInfo));
        state.setTextColorByKey(problem!=null?Theme.key_text_RedRegular:Theme.key_windowBackgroundWhiteGrayText4);
        count(ready?pattern:null);
    }

    void reload() {
        turn++;
        samples=List.of();
        preview.setText(null);
        load();
    }

    private void load() {
        int slot=currentAccount;
        long owner=Memo.account(slot);
        var dialogs=new ArrayList<Long>();
        if (peer!=0) dialogs.add(CopyHistory.localId(peer));
        else for (var dialog:getMessagesController().getAllDialogs()) {
            if (dialogs.size()==CHATS) break;
            if (!DialogObject.isFolderDialogId(dialog.id) && !DialogObject.isEncryptedDialog(dialog.id)) dialogs.add(dialog.id);
        }
        dialogs.removeIf(did->ChatLock.closed(slot,did));
        int limit=peer==0?PAGE:PAGE*CHATS;
        getMessagesStorage().getStorageQueue().postRunnable(()->{
            var found=new ArrayList<Sample>();
            for (long did:dialogs) {
                org.telegram.SQLite.SQLiteCursor rows=null;
                try {
                    rows=MessagesStorage.getInstance(slot).getDatabase().queryFinalized("SELECT data FROM messages_v2 WHERE uid="+did+" AND mid>0 ORDER BY date DESC LIMIT "+limit);
                    while (rows.next()) {
                        var message=MemoSnapshot.decode(rows.byteArrayValue(0),owner);
                        if (message.action==null) found.add(new Sample(did,FilterRules.peer(did,message.peer_id instanceof TLGen_Peer_peerChannel),message.message==null?"":message.message));
                    }
                } catch (Exception e) {FileLog.e(e);}
                finally {if (rows!=null) rows.dispose();}
            }
            AndroidUtilities.runOnUIThread(()->{
                if (owner!=Memo.account(slot) || getParentActivity()==null) return;
                found.removeIf(item->ChatLock.closed(slot,item.dialog));
                samples=found;
                update();
            });
        });
    }

    private void count(String pattern) {
        int current=++turn;
        if (pattern==null || samples.isEmpty()) {preview.setText(null);return;}
        var data=samples;
        var skipped=peer==0?new HashSet<>(except):Set.<Long>of();
        boolean fold=insensitive.isChecked(), reversed=inverse.isChecked();
        Utilities.globalQueue.postRunnable(()->{
            var matcher=FilterRules.compile(pattern,fold);
            int hits=0;
            var lines=new StringBuilder();
            for (var item:data) {
                if (skipped.contains(item.peer) || matcher.matcher(item.text).find()==reversed) continue;
                if (++hits<=EXAMPLES) lines.append("\n").append(name(currentAccount,item.peer)).append(": ")
                        .append(item.text.isEmpty()?getString(R.string.NormaAttachment):shorten(item.text));
            }
            String text=formatString(R.string.NormaRuleSample,hits,data.size())+(hits*2>data.size()?". "+getString(R.string.NormaRuleTooMany):"")+lines;
            boolean many=hits*2>data.size();
            AndroidUtilities.runOnUIThread(()->{
                if (current!=turn || getParentActivity()==null) return;
                preview.setText(text);
                preview.setTextColorByKey(many?Theme.key_text_RedRegular:Theme.key_windowBackgroundWhiteGrayText4);
            });
        });
    }

    private static String shorten(String text) {
        String line=text.replace('\n',' ');
        return line.length()>80?line.substring(0,80)+"…":line;
    }

    private void save() {
        try {
            Rules.save(id,new JSONObject().put("id",id).put("pattern",pattern()).put("enabled",enabled.isChecked())
                    .put("ignore_case",insensitive.isChecked()).put("reversed",inverse.isChecked()).put("peer",peer),peer==0?except:List.of());
            finishFragment();
            saved.run();
        } catch (JSONException e) {FileLog.e(e);}
    }

    private static void apply(JSONObject patch,Runnable refresh) {
        try {SettingsTransfer.apply(patch);refresh.run();}
        catch (JSONException e) {FileLog.e(e);}
    }

    private static void undo(BaseFragment host,int text,JSONObject before,Runnable refresh) {
        BulletinFactory.of(host).createUndoBulletin(getString(text),()->apply(before,refresh),null).show();
    }

    static void options(BaseFragment host,View cell,JSONObject rule,Runnable refresh) {
        long id=rule.optLong("id");
        boolean on=rule.optBoolean("enabled",true);
        ItemOptions.makeOptions(host,cell)
                .add(on?R.drawable.msg_mute:R.drawable.msg_unmute,getString(on?R.string.NormaRulePause:R.string.NormaRuleResume),()->{
                    try {Rules.save(id,new JSONObject(rule.toString()).put("enabled",!on),Rules.exceptions(id));refresh.run();}
                    catch (JSONException e) {FileLog.e(e);}
                })
                .add(R.drawable.msg_edit,getString(R.string.Edit),()->edit(host,rule,refresh))
                .addIf(rule.optLong("peer")==0,R.drawable.msg_removefolder,getString(R.string.NormaRuleAddExcept),()->{
                    pick(host,chosen->{
                        var peers=Rules.exceptions(id);
                        if (!peers.contains(chosen)) peers.add(chosen);
                        try {Rules.save(id,rule,peers);refresh.run();}
                        catch (JSONException e) {FileLog.e(e);}
                    });
                })
                .add(R.drawable.msg_delete,getString(R.string.Delete),true,()->{
                    try {
                        var before=Rules.snapshot();
                        Rules.save(id,null,List.of());
                        refresh.run();
                        undo(host,R.string.NormaRuleRemoved,before,refresh);
                    } catch (JSONException e) {FileLog.e(e);}
                }).show();
    }

    static void bans(BaseFragment host,Runnable refresh) {
        var hidden=Rules.array("shadow_ban");
        if (hidden.length()==0) {
            host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaHidden)).setMessage(getString(R.string.NormaBansEmpty))
                    .setPositiveButton(getString(R.string.OK),null).create());
            return;
        }
        String[] names=new String[hidden.length()];
        for (int i=0;i<names.length;i++) names[i]=name(host.getCurrentAccount(),hidden.optLong(i));
        host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaBansTitle)).setItems(names,(d,i)->{
            try {
                var before=new JSONObject().put("shadow_ban",new JSONArray(hidden.toString()));
                apply(new JSONObject().put("shadow_ban",Rules.without(hidden,hidden.optLong(i))),refresh);
                undo(host,R.string.NormaBanRemoved,before,refresh);
            } catch (JSONException e) {FileLog.e(e);}
        }).setNegativeButton(getString(R.string.Cancel),null).create());
    }

    static void toggleBan(BaseFragment host,MessageObject message) {
        long author=MemoFilter.author(message);
        if (author==0) return;
        var old=Rules.array("shadow_ban");
        var next=Rules.without(old,author);
        if (next.length()==old.length()) next.put(author);
        try {SettingsTransfer.apply(new JSONObject().put("shadow_ban",next));}
        catch (JSONException e) {FileLog.e(e);}
    }

    public static void details(BaseFragment host,MessageObject message) {
        long author=MemoFilter.author(message);
        var hidden=Rules.array("shadow_ban");
        boolean banned=Rules.without(hidden,author).length()!=hidden.length();
        var dialog=MessageInfo.details(host,message,null);
        if (author!=0 && author!=Memo.account(host.getCurrentAccount()))
            dialog.setNeutralButton(getString(banned?R.string.NormaUnban:R.string.NormaBan),(d,i)->toggleBan(host,message));
        host.showDialog(dialog.create());
    }
}
