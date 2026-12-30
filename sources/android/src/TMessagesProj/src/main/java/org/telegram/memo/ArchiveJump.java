package org.telegram.memo;

import org.telegram.messenger.*;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.ActionBar.BaseFragment;

public final class ArchiveJump {
    public static void locate(ChatActivity host,int target,java.util.function.Supplier<MessageObject> get,Runnable show) {
        AndroidUtilities.runOnUIThread(new Runnable(){
            int tries=0;
            public void run(){
                if (host.getParentActivity()==null) return;
                if (get.get()!=null) show.run();
                else if (++tries<20) AndroidUtilities.runOnUIThread(this,150);
                else host.showDialog(new org.telegram.ui.ActionBar.AlertDialog.Builder(host.getContext())
                        .setMessage(host.getArguments().getString("memo_copy"))
                        .setPositiveButton(LocaleController.getString(R.string.OK),null).create());
            }
        },350);
    }

    public static void open(BaseFragment host,MessageObject obj) {
        var key=new MemoStore.Key(Memo.account(host.getCurrentAccount()),obj.getDialogId(),obj.getId());
        open(host,new ArchiveQuery.Row(key,obj.messageOwner.date,0,obj.getSenderId(),obj.messageOwner.message,"",false,true));
    }

    static void open(BaseFragment host, ArchiveQuery.Row row) {
        var key=row.key();
        var storage=host.getMessagesStorage();
        storage.getStorageQueue().postRunnable(()->{
            int anchor=0;
            try {
                Integer id=storage.getDatabase().executeInt("SELECT mid FROM messages_v2 WHERE uid="+key.dialog()+
                        " AND mid>0 AND send_state=0 ORDER BY abs(mid-"+key.id()+") LIMIT 1");
                if (id!=null && (id!=key.id() || Memo.read(db->db.deletion(key),null)==null)) anchor=id;
            } catch(Exception e) {FileLog.e(e);}
            String fallback=ArchiveScreen.preview(row);
            if (row.text().isEmpty() && row.media().isEmpty()) {
                var saved=Memo.page(key.account(),key.dialog(),0,key.id(),key.id());
                if (!saved.isEmpty()) fallback=android.text.TextUtils.isEmpty(saved.get(0).text())?saved.get(0).media():saved.get(0).text();
            }
            String body=fallback;
            int live=anchor;
            AndroidUtilities.runOnUIThread(()->{
                if (host.getParentActivity()==null || Memo.account(host.getCurrentAccount())!=key.account()) return;
                var chat=ChatActivity.of(key.dialog(),live);
                chat.getArguments().putInt("memo_jump",key.id());
                chat.getArguments().putString("memo_copy",body);
                host.presentFragment(chat);
            });
        });
    }
}
