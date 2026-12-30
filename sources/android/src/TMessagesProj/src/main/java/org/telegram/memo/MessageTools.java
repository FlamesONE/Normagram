package org.telegram.memo;

import android.content.Context;
import android.os.Bundle;
import android.widget.Toast;
import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.AlertsCreator;
import java.util.*;
import static org.telegram.messenger.LocaleController.getString;

public final class MessageTools {
    public static final int FIRST = 85100, MORE = FIRST+10, LAST=FIRST+16;
    static final int[] titles = {R.string.NormaToolReact,R.string.NormaToolViews,R.string.NormaToolHide,
            R.string.NormaToolAuthor,R.string.NormaMessageTools,R.string.NormaToolRepeat,R.string.NormaAddRule,
            R.string.NormaToolShot,R.string.NormaToolTranslate, R.string.NormaReadUntil,R.string.NormaToolMore,
            R.string.NormaNote,R.string.NormaRemind,R.string.NormaBan,R.string.NormaDeleteMine,R.string.NormaListen,R.string.NormaSelectPart};
    static int icon(int id){
        return switch(id){
            case 0 -> R.drawable.msg_reactions;
            case 1 -> R.drawable.msg_views;
            case 9 -> R.drawable.msg_markread;
            case 2 -> R.drawable.msg_stories_myhide;
            case 7 -> R.drawable.msg_camera;
            case 8 -> R.drawable.msg_translate;
            case 13 -> R.drawable.msg_block;
            case 5 -> R.drawable.msg_forward;
            case 6,11 -> R.drawable.msg_edit;
            case 12 -> R.drawable.msg_calendar;
            case 14 -> R.drawable.msg_delete;
            case 15 -> R.drawable.msg_markread;
            case 16 -> R.drawable.msg_copy;
            case 3 -> R.drawable.msg_search;
            case 10 -> R.drawable.ic_ab_other;
            default -> R.drawable.msg_info;
        };
    }
    private static int actionIcon(MessageObject obj,int id){
        return id==2 && manuallyHidden(obj.currentAccount,obj)?R.drawable.msg_views:icon(id);
    }
    private static String title(MessageObject obj,int id){
        return getString(id==2 && manuallyHidden(obj.currentAccount,obj)?R.string.NormaRevealMessage:
                id==8 && InlineTranslate.text(obj)!=null?R.string.NormaOriginal:titles[id]);
    }
    static boolean repeatable(MessageObject obj){
        if(obj.memoDeleted || obj.memoCopy || obj.scheduled || obj.messageOwner.action!=null)return false;
        var controller=MessagesController.getInstance(obj.currentAccount);
        long peer=obj.getDialogId();
        if(peer>0)return !UserObject.isDeleted(controller.getUser(peer)) && controller.blockePeers.indexOfKey(peer)<0;
        var chat=controller.getChat(-peer);
        if(chat==null || ChatObject.isNotInChat(chat) || !ChatObject.canSendMessages(chat))return false;
        if(obj.isPhoto())return ChatObject.canSendPhoto(chat);
        if(obj.isRoundVideo())return ChatObject.canSendRoundVideo(chat);
        if(obj.isVideo())return ChatObject.canSendVideo(chat);
        if(obj.isVoice())return ChatObject.canSendVoice(chat);
        if(obj.isMusic())return ChatObject.canSendMusic(chat);
        if(obj.isSticker())return ChatObject.canSendStickers(chat);
        if(obj.isPoll())return ChatObject.canSendPolls(chat);
        return obj.getDocument()!=null?ChatObject.canSendDocument(chat):ChatObject.canSendPlain(chat);
    }
    static List<Integer> group(MessageObject obj,boolean extra){
        var result=new ArrayList<Integer>();
        boolean more=false;
        for(String item:MenuOrder.current()){
            if(item.equals("msg_more")){more=true;continue;}
            int id=MenuOrder.id(item);
            if(more==extra && !item.startsWith("-") && allowed(obj,id))result.add(id);
        }
        for(int id:new int[]{0,1,2,7,8,15,16}){
            String mode=id>=15?"more":MemoPrefs.data().optString(MemoBackup.MENU[id],"more");
            if(mode.equals(extra?"more":"shown") && allowed(obj,id))result.add(id);
        }
        return result;
    }
    private static boolean allowed(MessageObject obj,int index) {
        var m = obj.messageOwner;
        return switch (index) {
            case 11,12 -> obj.getId()>0 && !obj.memoDeleted && !obj.isEphemeral() && !DialogObject.isEncryptedDialog(obj.getDialogId());
            case 13 -> obj.getSenderId()!=0 && obj.getSenderId()!=Memo.account(obj.currentAccount);
            case 14 -> obj.getDialogId()<0 && ChatObject.isChannelAndNotMegaGroup(MessagesController.getInstance(obj.currentAccount).getChat(-obj.getDialogId()))==false;
            case 15 -> (obj.isVoice() || obj.isRoundVideo()) && !obj.isOut() && !obj.memoDeleted && Ghost.hideRead(obj.currentAccount,obj.getDialogId());
            case 16 -> !m.noforwards && !obj.isSecretMedia() && !MessagesController.getInstance(obj.currentAccount).isPeerNoForwards(obj.getDialogId()) && !android.text.TextUtils.isEmpty(m.message);
            case 0 -> m.reactions != null && !m.reactions.results.isEmpty();
            case 1 -> m.views > 0;
            case 3 -> obj.getSenderId()!=0 && obj.getDialogId()<0;
            case 5,7,8 -> (index!=5 || repeatable(obj)) && obj.getId()>0 && !m.noforwards && !obj.isSecretMedia() && !obj.isEphemeral()
                    && !DialogObject.isEncryptedDialog(obj.getDialogId()) && !MessagesController.getInstance(obj.currentAccount).isPeerNoForwards(obj.getDialogId())
                    && (index != 8 || !android.text.TextUtils.isEmpty(m.message));
            default -> obj.getId()>0;
        };
    }

    static void options(MessageObject obj,ArrayList<Integer> icons,ArrayList<CharSequence> items,ArrayList<Integer> options) {
        if (obj.getId()>0 && !obj.memoDeleted && !obj.scheduled && !DialogObject.isEncryptedDialog(obj.getDialogId()) &&
                Ghost.hideRead(obj.currentAccount,obj.getDialogId())) {
            icons.add(R.drawable.msg_markread);
            items.add(getString(R.string.NormaReadUntil));
            options.add(MORE-1);
        }
        var actions=group(obj,false);
        if(!group(obj,true).isEmpty())actions.add(10);
        for(int id:actions){
            icons.add(actionIcon(obj,id));items.add(title(obj,id));options.add(FIRST+id);
        }
    }

    public static void run(ChatActivity host,MessageObject obj,int option) {
        int slot = host.getCurrentAccount();
        if (option==MORE-1) {
            Ghost.read(slot,obj.getDialogId(),host.isTopic?host.getTopicId():0,obj.getId());
            return;
        }
        int index = option-FIRST;
        Context context = host.getContext();
        var msg = obj.messageOwner;
        if (option == MORE) {
            var cell=host.findMessageCell(obj.getId(),false);
            var popup=org.telegram.ui.Components.ItemOptions.makeOptions(host,cell==null?host.getChatListView():cell);
            for(int id:group(obj,true))popup.add(actionIcon(obj,id),title(obj,id),()->run(host,obj,FIRST+id));
            AndroidUtilities.runOnUIThread(()->{if(host.getParentActivity()!=null)popup.show();},180);
            return;
        }
        if (!allowed(obj,index)) return;
        switch (index) {
            case 0,1 -> {
                StringBuilder body = new StringBuilder();
                if (index == 1) body.append(msg.views);
                else for (var count : msg.reactions.results) {
                    String icon = count.reaction instanceof TLRPC.TL_reactionEmoji emoji ? emoji.emoticon :
                            count.reaction instanceof TLRPC.TL_reactionCustomEmoji custom ? "#"+custom.document_id : "★";
                    body.append(icon).append("  ").append(count.count).append("\n");
                }
                host.showDialog(new AlertDialog.Builder(context).setTitle(getString(titles[index])).setMessage(body.toString())
                        .setPositiveButton(getString(R.string.OK),null).create());
            }
            case 2 -> {
                var prefs = hidden(slot);
                String key = obj.getDialogId()+"_"+obj.getId();
                prefs.edit().putBoolean(key,!prefs.getBoolean(key,false)).putBoolean("show_"+obj.getDialogId(),false).apply();
                refresh(host);
            }
            case 3 -> host.normaAuthor(obj.getSenderId());
            case 4 -> RuleEditor.details(host,obj);
            case 11 -> Notes.edit(host,obj);
            case 12 -> Notes.remind(host,obj);
            case 13 -> RuleEditor.toggleBan(host,obj);
            case 14 -> mine(host);
            case 15 -> Ghost.listen(obj);
            case 16 -> AndroidUtilities.runOnUIThread(()->host.normaSelect(obj),180);
            case 5 -> {
                long owner=Memo.account(slot);
                var preview=new org.telegram.ui.Cells.ChatMessageCell(context,slot);
                preview.setMessageObject(obj,null,false,false,false);
                preview.setBackgroundColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_windowBackgroundGray));
                host.showDialog(new AlertDialog.Builder(context).setTitle(getString(titles[index])).setView(preview)
                    .setNegativeButton(getString(R.string.Cancel),null)
                    .setPositiveButton(getString(R.string.Send),(dialog,which)->AlertsCreator.ensurePaidMessageConfirmation(slot,obj.getDialogId(),1,stars->{
                        if(owner==0 || owner!=Memo.account(slot) || host.getDialogId()!=obj.getDialogId() || !allowed(obj,5)){
                            Toast.makeText(context,getString(R.string.NormaFailed),Toast.LENGTH_SHORT).show();return;
                        }
                        SendMessagesHelper.getInstance(slot).sendMessage(new ArrayList<>(List.of(obj)),obj.getDialogId(),true,false,true,0,host.getThreadMessage(),-1,stars);
                    })).create());
            }
            case 6 -> {
                try {
                    String text = msg.message == null ? "" : msg.message;
                    RuleEditor.edit(host,new JSONObject().put("peer",MemoFilter.peer(obj)).put("pattern",
                            Rules.quote(text.substring(0,Math.min(text.length(),256)))),()->AndroidUtilities.runOnUIThread(()->refresh(host),400));
                } catch (Exception e) { FileLog.e(e); }
            }
            case 7 -> MessageShot.open(host,List.of(obj));
            case 8 -> InlineTranslate.toggle(host,obj);
        }
    }

    private static android.content.SharedPreferences hidden(int slot) {
        return ApplicationLoader.applicationContext.getSharedPreferences("hidden_"+Memo.account(slot),0);
    }

    public static boolean showing(int slot,long peer) { return hidden(slot).getBoolean("show_"+peer,false); }

    static boolean manuallyHidden(int slot,MessageObject obj) {
        return hidden(slot).getBoolean(obj.getDialogId()+"_"+obj.getId(),false);
    }

    public static void toggle(ChatActivity host) {
        int slot = host.getCurrentAccount();
        long peer = host.getDialogId();
        hidden(slot).edit().putBoolean("show_"+peer,!showing(slot,peer)).apply();
        refresh(host);
    }

    static void refresh(ChatActivity host) {
        host.presentFragment(new ChatActivity(new Bundle(host.getArguments())),true);
    }

    public static void mine(ChatActivity host) {
        new Mine(host).start();
    }
}
