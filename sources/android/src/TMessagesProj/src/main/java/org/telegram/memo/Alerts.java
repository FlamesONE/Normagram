package org.telegram.memo;
import org.telegram.tlgen.*;

import android.app.*;
import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import androidx.core.app.NotificationCompat;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.*;
import java.util.*;
import static org.telegram.messenger.LocaleController.*;

public final class Alerts {
    private static final int DELETED=1, EDITED=2, KEPT=3, ONLINE=4, BEACON=5;
    private static final int DELAY=750;
    private static final int WORDS=1024;

    private record Batch(int slot,long owner,long dialog,int kind) {}
    private static final class Pending {
        final Set<Integer> ids=new HashSet<>();
        final Set<Long> authors=new HashSet<>();
        int last;
        String body;
    }
    private static final Map<Batch,Pending> pending=new HashMap<>();

    static void changed(int slot,MemoStore.Key key,long author,String body,boolean edit) {
        if (HistoryOptions.on(slot,key.dialog(),edit?"notify_edited":"notify_deleted"))
            queue(slot,key.dialog(),key.id(),author,body,edit?EDITED:DELETED);
    }

    public static void removed(int slot,MessageObject message) {
        long dialog=message.getDialogId();
        if (ChatOptions.on("keep_deleted_notification") && !message.isReactionPush && !message.isStoryPush && !message.isOauthPush && !HistoryOptions.on(slot,dialog,"notify_deleted"))
            queue(slot,dialog,message.getId(),message.getSenderId(),message.messageOwner.message,KEPT);
    }

    public static void online(int slot,TLGen_User user,TLGen_UserStatus status) {
        if (!(status instanceof TLGen_UserStatus_userStatusOnline) || user.self || !user.contact || !HistoryOptions.on(slot,user.id,"notify_online")) return;
        int now=Memo.now(slot);
        if (status.expires<=now || user.status!=null && user.status.expires>now) return;
        queue(slot,user.id,0,0,null,ONLINE);
    }

    static String beacon(String text,String words) {
        String body=SearchText.fold(text);
        for (String item:words.split(",")) {
            String word=SearchText.fold(item.trim());
            for (int at=word.isEmpty()?-1:body.indexOf(word);at>=0;at=body.indexOf(word,at+1))
                if (edge(body,at-1) && edge(body,at+word.length())) return item.trim();
        }
        return null;
    }

    private static boolean edge(String text,int at) {
        return at<0 || at>=text.length() || !Character.isLetterOrDigit(text.charAt(at)) && text.charAt(at)!='_';
    }

    static String words(String value) {
        String text=value.trim();
        return text.length()>WORDS?text.substring(0,WORDS):text;
    }

    public static void incoming(int slot,MessageObject message,boolean audible) {
        String words=MemoPrefs.data().optString("beacon_words");
        long dialog=message.getDialogId(), author=message.getSenderId();
        if (words.isEmpty() || dialog>=0 || message.isOut() || message.isReactionPush || message.isStoryReactionPush
                || message.messageOwner.action!=null || beacon(message.messageOwner.message,words)==null) return;
        var chat=MessagesController.getInstance(slot).getChat(-dialog);
        if (ChatObject.isChannelAndNotMegaGroup(chat) || MessagesController.getInstance(slot).blockePeers.indexOfKey(author)>=0) return;
        if (audible?message.messageOwner.silent:ChatOptions.on("beacon_muted"))
            queue(slot,dialog,message.getId(),author,message.messageOwner.message,BEACON);
    }

    private static void queue(int slot,long dialog,int id,long author,String body,int kind) {
        var key=new Batch(slot,Memo.account(slot),dialog,kind);
        synchronized (pending) {
            var item=pending.get(key);
            boolean first=item==null;
            if (first) pending.put(key,item=new Pending());
            if (!item.ids.add(id)) return;
            item.authors.add(author);
            item.last=Math.max(item.last,id);
            item.body=body;
            if (first) AndroidUtilities.runOnUIThread(()->post(key),DELAY);
        }
    }

    private static void post(Batch key) {
        Pending item;
        synchronized (pending) {item=pending.remove(key);}
        if (item==null || key.owner==0 || key.owner!=Memo.account(key.slot) || visible(key)) return;
        try {
            var context=ApplicationLoader.applicationContext;
            var manager=(NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean loud=key.kind==ONLINE || key.kind==BEACON;
            String channel=loud?"normagram_alerts":"normagram_history";
            if (Build.VERSION.SDK_INT>=26) manager.createNotificationChannel(new NotificationChannel(channel,
                    getString(loud?R.string.NormaAlerts:R.string.NormaHistory),loud?NotificationManager.IMPORTANCE_DEFAULT:NotificationManager.IMPORTANCE_LOW));
            boolean secret=AndroidUtilities.needShowPasscode() || SharedConfig.isWaitingForPasscodeEnter;
            String text=text(key.slot,key.dialog,key.kind,item.ids.size(),item.authors.size()==1?item.authors.iterator().next():0,item.body,
                    !secret && preview(key.slot,key.dialog));
            manager.notify(key.owner+"/"+key.dialog,key.kind,new NotificationCompat.Builder(context,channel)
                    .setSmallIcon(Look.badge())
                    .setContentTitle(secret?getString(R.string.AppName):DialogObject.getName(key.slot,key.dialog))
                    .setSubText(key.kind==BEACON?getString(R.string.NormaAlertBeacon):null)
                    .setContentText(text).setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(Notes.open(context,key.slot,new MemoStore.Key(key.owner,key.dialog,item.last)))
                    .setAutoCancel(true).setOnlyAlertOnce(!loud).setLocalOnly(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build());
        } catch (SecurityException e) {FileLog.e(e);}
    }

    private static boolean visible(Batch key) {
        return !ApplicationLoader.mainInterfacePaused && LaunchActivity.getSafeLastFragment() instanceof ChatActivity chat
                && chat.getCurrentAccount()==key.slot && chat.getDialogId()==key.dialog;
    }

    private static boolean preview(int slot,long dialog) {
        if (ChatLock.locked(slot,dialog)) return false;
        var options=AccountInstance.getInstance(slot).getNotificationsSettings();
        String kind=dialog>0?"EnablePreviewAll":ChatObject.isChannelAndNotMegaGroup(MessagesController.getInstance(slot).getChat(-dialog))?"EnablePreviewChannel":"EnablePreviewGroup";
        return options.getBoolean("content_preview_"+dialog,true) && options.getBoolean(kind,true);
    }

    static String text(int slot,long dialog,int kind,int count,long author,String body,boolean preview) {
        if (kind==ONLINE) return getString(R.string.NormaAlertOnline);
        String name=preview && author!=0 && author!=dialog?DialogObject.getName(slot,author):"";
        String prefix=TextUtils.isEmpty(name)?"":name+": ";
        if (kind==BEACON) return preview && !TextUtils.isEmpty(body)?prefix+body:getString(R.string.NormaAlertBeacon);
        String head=prefix+(count>1?formatPluralString(kind==EDITED?"NormaAlertEdits":"NormaAlertDeletes",count):
                getString(kind==EDITED?R.string.NormaAlertEdited:R.string.NormaAlertDeleted));
        if (!preview || count>1 || TextUtils.isEmpty(body)) return head;
        return head+"\n"+(kind==EDITED?formatString(R.string.NormaAlertWas,body):body);
    }

    private Alerts() {}
}
