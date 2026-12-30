package org.telegram.memo;

import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ChatActivity;
import java.util.*;

public final class PostComments {
    private static final int PAGE = 40;
    static String title() {
        return LocaleController.getString(R.string.NormaSavedComments);
    }

    public static void capture(int slot, TLRPC.Chat channel, int post, long group, long root, List<MessageObject> messages) {
        long owner = Memo.account(slot);
        if (owner == 0 || channel == null || post <= 0 || group >= 0 || root <= 0 || messages.isEmpty()
                || !Memo.settings().saveDeleted() || HistoryOptions.on(slot, -channel.id, "disabled")
                || HistoryOptions.on(slot, group, "disabled")) return;
        var rows = new ArrayList<Object[]>();
        var controller = MessagesController.getInstance(slot);
        for (var obj : messages) {
            if (obj == null || obj.messageOwner == null) continue;
            var m = obj.messageOwner;
            if (obj.getDialogId() != group || obj.getId() <= 0 || m.reply_to == null || m.action != null
                    || m.ttl > 0 || m.ttl_period > 0 || MessageObject.isSecretMedia(m) || obj.memoDeleted) continue;
            var reply = m.reply_to;
            if ((reply.reply_to_top_id != 0 ? reply.reply_to_top_id : reply.reply_to_msg_id) != root) continue;
            long from = MessageObject.getFromChatId(m);
            var user = from > 0 ? controller.getUser(from) : null;
            var chat = from < 0 ? controller.getChat(-from) : null;
            if (user != null && user.bot && !Memo.settings().saveBots()) continue;
            String name = user != null ? UserObject.getUserName(user) : chat != null ? chat.title : Long.toString(from);
            String text = m.message == null ? "" : m.message;
            String media = MemoMedia.describe(m);
            if (!media.isEmpty()) text += "\n" + media;
            if (!text.isEmpty()) rows.add(new Object[]{owner, -channel.id, post, group, m.id, m.date, name, text, m.edit_date});
        }
        if (rows.isEmpty()) return;
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(() -> {
            if (Memo.account(slot) != owner) return;
            Memo.read(store -> {
                var db = store.db;
                db.beginTransaction();
                try {
                    for (var row : rows) db.execSQL("INSERT OR REPLACE INTO post_comments SELECT ?1,?2,?3,?4,?5,?6,?7,?8,?9 WHERE NOT EXISTS (SELECT 1 FROM post_comments WHERE account=?1 AND dialog=?2 AND mid=?3 AND discussion=?4 AND cid=?5 AND edited>?9)", row);
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
                return true;
            }, false);
        });
    }

    static boolean has(MemoStore store, MemoStore.Key post) {
        try (var c = store.db.rawQuery("SELECT 1 FROM post_comments WHERE account=? AND dialog=? AND mid=? LIMIT 1", post.args())) {
            return c.moveToFirst();
        }
    }

    public static void open(ChatActivity host, MessageObject obj) {
        show(host, new MemoStore.Key(Memo.account(host.getCurrentAccount()), obj.getDialogId(), obj.getId()), 0);
    }

    private static void show(ChatActivity host, MemoStore.Key post, int offset) {
        int slot = host.getCurrentAccount();
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(() -> {
            var lines = new ArrayList<String>();
            Memo.read(store -> {
                try (var c = store.db.rawQuery("SELECT stamp,author,body FROM post_comments WHERE account=? AND dialog=? AND mid=? ORDER BY stamp,cid,discussion LIMIT 41 OFFSET " + offset, post.args())) {
                    var fmt = java.text.DateFormat.getDateTimeInstance(3, 3);
                    while (c.moveToNext()) lines.add(c.getString(1) + " · " + fmt.format(new Date(c.getLong(0)*1000L)) + "\n" + c.getString(2));
                }
                return true;
            }, false);
            AndroidUtilities.runOnUIThread(() -> {
                if (host.getParentActivity() == null || Memo.account(slot) != post.account()) return;
                var dialog = new AlertDialog.Builder(host.getContext()).setTitle(title())
                        .setMessage(lines.isEmpty() ? LocaleController.getString(R.string.MemoUnavailable) :
                                android.text.TextUtils.join("\n\n", lines.subList(0, Math.min(PAGE, lines.size()))))
                        .setPositiveButton(LocaleController.getString(R.string.OK), null);
                if (lines.size() > PAGE) dialog.setNegativeButton("→", (d,i) -> show(host,post,offset+PAGE));
                if (offset > 0) dialog.setNeutralButton("←", (d,i) -> show(host,post,offset-PAGE));
                host.showDialog(dialog.create());
            });
        });
    }
}
