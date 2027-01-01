package org.telegram.memo;
import org.telegram.tlgen.*;

import android.content.Context;
import android.widget.Toast;
import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_stories;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.telegram.messenger.LocaleController.getString;

public final class Ghost {
    public static final int EXCEPTIONS = 85003;

    public static boolean hideRead(int slot, long peer) {
        return hidden(slot,peer,"read");
    }

    static String rule(int slot,long peer,String key) {
        JSONObject all=MemoPrefs.data().optJSONObject("exclusions");
        JSONObject entry=all==null || all.length()==0?null:all.optJSONObject(HistoryOptions.key(slot,peer));
        if (entry==null) entry=MemoPrefs.child(MemoPrefs.ghost(Memo.account(slot)),"exclusions").optJSONObject(Long.toString(peer));
        return entry==null?"default":entry.optString(key,"default");
    }

    private static boolean hidden(int slot,long peer,String key) {
        JSONObject mode=MemoPrefs.ghost(Memo.account(slot));
        return switch(rule(slot,peer,key)) {
            case "always" -> false;
            case "never" -> true;
            default -> mode.optBoolean("enabled") && mode.optBoolean("hide_"+key,true);
        };
    }

    public static boolean status(int slot) {
        return enabled(slot) && MemoPrefs.data().optBoolean("show_ghost_status",MemoPrefs.ghost(Memo.account(slot)).optBoolean("show_ghost_status"));
    }

    public static void exceptions(int slot, long peer, Context context) {
        long uid = Memo.account(slot);
        String id = HistoryOptions.key(slot,peer);
        String[] options = {getString(R.string.NormaAutoRule), getString(R.string.NormaNever), getString(R.string.NormaAlways)};
        String[] keys = {"read", "typing"};
        String[] values = {"default", "never", "always"};
        String[] labels = {getString(R.string.NormaReceipts), getString(R.string.NormaComposing)};
        for (int i = 0; i < labels.length; i++)
            labels[i] += " · " + options[Math.max(0, java.util.Arrays.asList(values).indexOf(rule(slot,peer,keys[i])))];
        new org.telegram.ui.ActionBar.AlertDialog.Builder(context).setTitle(getString(R.string.NormaChatExceptions))
            .setItems(labels, (dialog, i) -> new org.telegram.ui.ActionBar.AlertDialog.Builder(context).setTitle(labels[i])
                .setItems(options, (picker, index) -> {
                    try {
                        if (uid!=Memo.account(slot)) return;
                        JSONObject root=new JSONObject(MemoPrefs.data().toString());
                        JSONObject copy=MemoPrefs.child(root,"exclusions");
                        JSONObject next=new JSONObject();
                        for (String k:keys) next.put(k,rule(slot,peer,k));
                        next.put(keys[i],values[index]);
                        MemoPrefs.save(root.put("exclusions",copy.put(id,next)));
                        exceptions(slot, peer, context);
                    } catch (org.json.JSONException e) { FileLog.e(e); }
                }).show()).show();
    }

    public static void all(int slot, Context context) {
        new org.telegram.ui.ActionBar.AlertDialog.Builder(context).setTitle(getString(R.string.NormaReadAll))
            .setItems(new String[]{getString(R.string.NormaLocalRead), getString(R.string.NormaServerRead)}, (dialog, i) -> {
                if (i == 0) MessagesStorage.getInstance(slot).readAllDialogs(-1, 1);
                else new org.telegram.ui.ActionBar.AlertDialog.Builder(context).setTitle(org.telegram.messenger.LocaleController.formatPluralString("NormaReadChats",ChatList.unread(slot)))
                    .setMessage(getString(R.string.NormaAllConfirm)).setNegativeButton(getString(R.string.Cancel), null)
                    .setPositiveButton(getString(R.string.NormaReadAll), (d, which) -> MessagesStorage.getInstance(slot).readAllDialogs(-1, 2)).show();
            }).show();
    }

    private static final java.util.Map<TLObject,Long> contentPeers =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static void content(TLMethod_messages_readMessageContents request,long peer) {
        contentPeers.put(request,peer);
    }

    private static long peer(TLObject request) {
        if (request instanceof TLMethod_messages_readMessageContents) return contentPeers.getOrDefault(request,0L);
        if (request instanceof TLMethod_messages_getMessagesViews r) return DialogObject.getPeerDialogId(r.peer);
        if (request instanceof TLMethod_messages_readHistory r) return DialogObject.getPeerDialogId(r.peer);
        if (request instanceof TLMethod_messages_readDiscussion r) return DialogObject.getPeerDialogId(r.peer);
        if (request instanceof TLMethod_messages_readMentions r) return DialogObject.getPeerDialogId(r.peer);
        if (request instanceof TLMethod_messages_readReactions r) return DialogObject.getPeerDialogId(r.peer);
        if (request instanceof TLMethod_messages_readPollVotes r) return DialogObject.getPeerDialogId(r.peer);
        if (request instanceof TLMethod_channels_readHistory r) return -r.channel.channel_id;
        if (request instanceof TLMethod_channels_readMessageContents r) return -r.channel.channel_id;
        return 0;
    }

    public static final int TOGGLE = 85001, READ = 85002;
    private static final Set<Long> pending = ConcurrentHashMap.newKeySet();
    private static final Set<TLObject> manual = ConcurrentHashMap.newKeySet();

    public static boolean hideRead(int slot) {
        JSONObject mode = MemoPrefs.ghost(Memo.account(slot));
        return mode.optBoolean("enabled") && mode.optBoolean("hide_read", true);
    }

    public static TLObject local(int slot, TLObject request) {
        if (request instanceof TLMethod_stories_readStories || request instanceof TLMethod_stories_incrementStoryViews) {
            if (Boolean.FALSE.equals(StoryPrivacy.decision(request))) return null;
            if (request instanceof TLMethod_stories_readStories) return new Vector<>(null);
            return new org.telegram.tgnet.TLEnumObject<>(TLGen_Bool.boolTrue);
        }
        if (manual.remove(request)) return null;
        JSONObject mode = MemoPrefs.ghost(Memo.account(slot));
        if (request instanceof TLMethod_messages_setTyping typing &&
                hidden(slot, DialogObject.getPeerDialogId(typing.peer), "typing")) return new org.telegram.tgnet.TLEnumObject<>(TLGen_Bool.boolTrue);
        boolean enabled = mode.optBoolean("enabled");
        if (!enabled && !mode.has("exclusions") && !MemoPrefs.data().has("exclusions")) return null;
        if (enabled && request instanceof TLMethod_account_updateStatus status && !status.offline) {
            if (mode.optBoolean("hide_online", true)) return new org.telegram.tgnet.TLEnumObject<>(TLGen_Bool.boolTrue);
            afterAction(slot);
        }
        if (enabled && mode.optBoolean("hide_typing", true) && request instanceof TLMethod_messages_setEncryptedTyping)
            return new org.telegram.tgnet.TLEnumObject<>(TLGen_Bool.boolTrue);
        if (!(request instanceof TLMethod_messages_getMessagesViews || request instanceof TLMethod_messages_readSavedHistory ||
              request instanceof TLMethod_messages_readHistory || request instanceof TLMethod_messages_readMessageContents ||
              request instanceof TLMethod_messages_readMentions || request instanceof TLMethod_messages_readReactions ||
              request instanceof TLMethod_messages_readPollVotes || request instanceof TLMethod_channels_readHistory ||
              request instanceof TLMethod_channels_readMessageContents || request instanceof TLMethod_messages_readDiscussion ||
              request instanceof TLMethod_messages_readEncryptedHistory)) return null;
        if (hideRead(slot,peer(request))) {
            if (request instanceof TLMethod_messages_getMessagesViews views) views.increment = false;
            if (request instanceof TLMethod_messages_readSavedHistory) return new org.telegram.tgnet.TLEnumObject<>(TLGen_Bool.boolTrue);
            if (request instanceof TLMethod_messages_readHistory || request instanceof TLMethod_messages_readMessageContents)
                return new TLGen_messages_AffectedMessages();
            if (request instanceof TLMethod_messages_readMentions || request instanceof TLMethod_messages_readReactions
                    || request instanceof TLMethod_messages_readPollVotes) return new TLGen_messages_AffectedHistory();
            if (request instanceof TLMethod_channels_readHistory || request instanceof TLMethod_channels_readMessageContents
                    || request instanceof TLMethod_messages_readDiscussion || request instanceof TLMethod_messages_readEncryptedHistory)
                return new org.telegram.tgnet.TLEnumObject<>(TLGen_Bool.boolTrue);
        }
        return null;
    }

    static void afterAction(int slot) {
        long uid = Memo.account(slot);
        JSONObject mode = MemoPrefs.ghost(uid);
        if (!mode.optBoolean("enabled") || !mode.optBoolean("offline_after_online") || !pending.add(uid)) return;
        AndroidUtilities.runOnUIThread(() -> {
            pending.remove(uid);
            JSONObject current = MemoPrefs.ghost(uid);
            if (uid != Memo.account(slot) || !current.optBoolean("enabled") || !current.optBoolean("offline_after_online")) return;
            TLMethod_account_updateStatus request = new TLMethod_account_updateStatus();
            request.offline = true;
            ConnectionsManager.getInstance(slot).sendRequest(request, null);
        }, 300);
    }

    public static boolean enabled(int slot) {
        return MemoPrefs.ghost(Memo.account(slot)).optBoolean("enabled");
    }

    public static void toggle(int slot, Context context) {
        long uid = Memo.account(slot);
        boolean enable = !MemoPrefs.ghost(uid).optBoolean("enabled");
        GhostSession.set(uid,enable,0);
        Toast.makeText(context,GhostSession.summary(uid),Toast.LENGTH_LONG).show();
        if (enable && MemoPrefs.ghost(uid).optBoolean("read_after_reply",true)) warn(context,uid);
    }

    static void warn(Context context,long uid) {
        var prefs=context.getSharedPreferences("memo",0);
        String key="warned_read_"+uid;
        if (prefs.getBoolean(key,false)) return;
        prefs.edit().putBoolean(key,true).apply();
        Toast.makeText(context,getString(R.string.NormaReadWarning),Toast.LENGTH_LONG).show();
    }

    public static void sent(int slot,TLObject request) {
        if (request instanceof TLMethod_account_updateStatus r && !r.offline) GhostSession.record(slot,0,R.string.NormaSentStatus);
        if (request instanceof TLMethod_messages_readHistory || request instanceof TLMethod_channels_readHistory ||
                request instanceof TLMethod_messages_readDiscussion) GhostSession.record(slot,peer(request),R.string.NormaSentRead);
        if (request instanceof TLMethod_stories_readStories r) GhostSession.record(slot,DialogObject.getPeerDialogId(r.peer),R.string.NormaSentView);
        if (request instanceof TLMethod_stories_incrementStoryViews r) GhostSession.record(slot,DialogObject.getPeerDialogId(r.peer),R.string.NormaSentView);
    }

    static void listen(MessageObject obj){
        int slot=obj.currentAccount;
        if(obj.getId()<=0 || obj.memoDeleted || obj.memoCopy || obj.isSecretMedia())return;
        TLMethod<?> request;
        if(obj.messageOwner.peer_id.channel_id!=0){
            var r=new TLMethod_channels_readMessageContents();
            r.channel=MessagesController.getInstance(slot).getInputChannel(obj.messageOwner.peer_id.channel_id);
            if(r.channel==null)return;
            r.id.add(obj.getId());request=r;
        }else{
            var r=new TLMethod_messages_readMessageContents();r.id.add(obj.getId());request=r;
        }
        manual.add(request);
        ConnectionsManager.getInstance(slot).sendRequest(request,(response,error)->{
            if(error==null)AndroidUtilities.runOnUIThread(()->obj.setContentIsRead());
        });
    }

    public static void read(int slot, long dialog, long topic, int max) {
        if (max <= 0 || DialogObject.isEncryptedDialog(dialog)) return;
        MessagesController controller = MessagesController.getInstance(slot);
        TLGen_InputPeer peer = controller.getInputPeer(dialog);
        TLMethod<?> request;
        if (topic > 1) {
            var r = new TLMethod_messages_readDiscussion();
            r.peer = peer;
            r.msg_id = (int) topic;
            r.read_max_id = max;
            request = r;
        } else if (peer instanceof TLGen_InputPeer_inputPeerChannel) {
            var r = new TLMethod_channels_readHistory();
            r.channel = MessagesController.getInputChannel(peer);
            r.max_id = max;
            request = r;
        } else {
            var r = new TLMethod_messages_readHistory();
            r.peer = peer;
            r.max_id = max;
            request = r;
        }
        manual.add(request);
        ConnectionsManager.getInstance(slot).sendRequest(request, (response, error) -> {
            if (response instanceof TLGen_messages_AffectedMessages result)
                controller.processNewDifferenceParams(-1, result.pts, -1, result.pts_count);
        });
    }
}
