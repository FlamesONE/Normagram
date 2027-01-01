package org.telegram.memo;
import org.telegram.tlgen.*;

import android.content.DialogInterface;
import android.widget.Toast;
import java.util.*;
import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.ActionBar.AlertDialog;
import static org.telegram.messenger.LocaleController.*;

final class Mine {
    final ChatActivity host;
    final long owner,peer;
    final int slot;
    final LinkedHashMap<Integer,TLRPC.Message> rows=new LinkedHashMap<>();
    final MessagesController controller;
    boolean stopped;
    AlertDialog progress;
    int done;

    Mine(ChatActivity host){
        this.host=host;slot=host.getCurrentAccount();owner=Memo.account(slot);
        peer=host.getDialogId();controller=host.getMessagesController();
    }
    boolean valid(){
        var chat=controller.getChat(-peer);
        return !stopped && host.getParentActivity()!=null && peer==host.getDialogId() && owner>0 &&
                owner==Memo.account(slot) && peer<0 && chat!=null && !ChatObject.isNotInChat(chat) &&
                (!ChatObject.isChannel(chat) || chat.megagroup);
    }
    void start(){
        if(!valid())return;
        progress=show(getString(R.string.NormaCountMine));
        count(0);
    }
    AlertDialog show(String text){
        var dlg=new AlertDialog.Builder(host.getContext()).setMessage(text).setNegativeButton(getString(R.string.Stop),(d,i)->stopped=true).create();
        dlg.setOnCancelListener(d->stopped=true);host.showDialog(dlg);return dlg;
    }
    void count(int offset){
        var req=new TLMethod_messages_search();
        req.peer=controller.getInputPeer(peer);req.from_id=new TLGen_InputPeer_inputPeerSelf();req.flags|=1;
        req.saved_reaction=null;req.q="";req.filter=new TLGen_MessagesFilter_inputMessagesFilterEmpty();req.offset_id=offset;req.limit=100;
        host.getConnectionsManager().sendRequest(req,(response,error)->AndroidUtilities.runOnUIThread(()->{
            if(!valid()){progress.dismiss();return;}
            if(!(response instanceof TLGen_messages_Messages result)){finish(true);return;}
            int next=0;
            for(var msg:result.messages){
                if(msg.id>0 && (next==0 || msg.id<next))next=msg.id;
                if(msg.id>0 && msg.action==null && MessageObject.getDialogId(msg)==peer && MessageObject.getFromChatId(msg)==owner)
                    rows.put(msg.id,msg);
            }
            progress.setMessage(getString(R.string.NormaCountMine)+" "+rows.size());
            if(next>0 && (offset==0 || next<offset) && !(result instanceof TLGen_messages_Messages_messages)){count(next);return;}
            progress.dismiss();
            var builder=new AlertDialog.Builder(host.getContext()).setTitle(formatPluralString("NormaMineConfirm",rows.size(),controller.getChat(-peer).title))
                    .setMessage(rows.isEmpty()?getString(R.string.NormaNoResults):getString(R.string.NormaMineWarning))
                    .setNegativeButton(getString(R.string.Cancel),null);
            if(!rows.isEmpty())builder.setPositiveButton(getString(R.string.Delete),(d,i)->{
                progress=show(status());send(new ArrayList<>(rows.keySet()));
            }).makeRed(DialogInterface.BUTTON_POSITIVE);
            host.showDialog(builder.create());
        }));
    }
    String status(){return formatString(R.string.NormaMineStatus,done,rows.size());}
    void finish(boolean failed){
        progress.dismiss();
        if(host.getParentActivity()!=null)Toast.makeText(host.getContext(),(failed?getString(R.string.NormaFailed)+" · ":"")+status(),Toast.LENGTH_LONG).show();
    }
    void send(ArrayList<Integer> ids){
        if(!valid() || done>=ids.size()){finish(!stopped && done<ids.size());return;}
        var batch=new ArrayList<>(ids.subList(done,Math.min(ids.size(),done+100)));
        var chat=controller.getChat(-peer);
        for(int mid:batch)if(!MessageObject.canDeleteMessage(slot,false,rows.get(mid),chat)){finish(true);return;}
        boolean channel=ChatObject.isChannel(chat);
        org.telegram.tgnet.TLMethod<?> request;
        if(channel){
            var r=new TLMethod_channels_deleteMessages();r.channel=controller.getInputChannel(-peer);r.id=batch;request=r;
        }else{
            var r=new TLMethod_messages_deleteMessages();r.id=batch;r.revoke=true;request=r;
        }
        host.getConnectionsManager().sendRequest(request,(response,error)->{
            if(Memo.account(slot)!=owner)return;
            if(response instanceof TLGen_messages_AffectedMessages r){
                if(channel)controller.processNewChannelDifferenceParams(r.pts,r.pts_count,-peer);
                else controller.processNewDifferenceParams(-1,r.pts,-1,r.pts_count);
            }
            AndroidUtilities.runOnUIThread(()->{
                if(Memo.account(slot)!=owner)return;
                if(!(response instanceof TLGen_messages_AffectedMessages)){finish(true);return;}
                controller.deleteMessages(batch,null,null,peer,0,true,0,true);
                done+=batch.size();progress.setMessage(status());send(ids);
            });
        });
    }
}
