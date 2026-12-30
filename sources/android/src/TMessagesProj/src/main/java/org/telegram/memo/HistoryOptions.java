package org.telegram.memo;

import org.json.JSONObject;
import org.json.JSONException;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;

import static org.telegram.messenger.LocaleController.getString;

public final class HistoryOptions {
    private static final String[] keys={"hidden","disabled","notify_deleted","notify_edited","notify_online"};
    private static final int[] labels={R.string.NormaLogHide,R.string.NormaLogDisable,R.string.NormaLogNotifyDelete,R.string.NormaLogNotifyEdit,R.string.NormaNotifyOnline};

    static String key(int slot,long peer) {
        long id=peer;
        if (peer<0) {
            var chat=MessagesController.getInstance(slot).getChat(-peer);
            id=(ChatObject.isChannel(chat)?562949953421312L:281474976710656L)-peer;
        }
        return Memo.account(slot)+"/"+id;
    }

    static boolean on(int slot,long peer,String field) {
        var chats=MemoPrefs.data().optJSONObject("history_chats");
        if (chats==null) return false;
        var options=chats.optJSONObject(key(slot,peer));
        return options!=null && options.optBoolean(field);
    }

    public static void options(BaseFragment host,long peer) {
        int slot=host.getCurrentAccount();
        String id=key(slot,peer);
        var user=peer>0?MessagesController.getInstance(slot).getUser(peer):null;
        String[] items=new String[user!=null && user.contact?keys.length:keys.length-1];
        for (int i=0;i<items.length;i++) items[i]=(on(slot,peer,keys[i])?"✓  ":"")+getString(labels[i]);
        host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaLogSettings))
                .setItems(items,(dialog,i)->{
                    if (!id.equals(key(slot,peer))) return;
                    try {
                        var root=new JSONObject(MemoPrefs.data().toString());
                        var chats=MemoPrefs.child(root,"history_chats");
                        var entry=MemoPrefs.child(chats,id);
                        boolean enabled=!entry.optBoolean(keys[i]);
                        MemoPrefs.save(root.put("history_chats",chats.put(id,entry.put(keys[i],enabled))));
                        if (enabled && i==1) android.widget.Toast.makeText(host.getContext(),getString(R.string.NormaLogExplain),1).show();
                        if (i==0 && host instanceof ChatActivity) host.presentFragment(new ChatActivity(new android.os.Bundle(host.getArguments())),true);
                    } catch (JSONException e) { FileLog.e(e); }
                }).create());
    }
}
