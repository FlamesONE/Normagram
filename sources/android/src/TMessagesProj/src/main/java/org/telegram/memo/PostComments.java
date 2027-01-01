package org.telegram.memo;
import org.telegram.tlgen.*;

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

    // Main thread only. Defer until the cell has stayed visible through a scroll.
    private static final LinkedHashMap<MemoStore.Key, Long> recent = new LinkedHashMap<>();
    private static final LinkedHashMap<MemoStore.Key, Runnable> pending = new LinkedHashMap<>();
    private static boolean busy;
    private static long blockedUntil;

    public static void visible(org.telegram.ui.Cells.ChatMessageCell cell, MessageObject obj) {
        if (obj == null || obj.memoDeleted || obj.memoCopy || obj.getId() <= 0) return;
        var m = obj.messageOwner;
        if (!m.post || m.replies == null || !m.replies.comments || m.replies.replies <= 0 || m.replies.channel_id == 0) return;
        int slot = obj.currentAccount;
        var key = new MemoStore.Key(Memo.account(slot), obj.getDialogId(), obj.getId());
        long now = android.os.SystemClock.elapsedRealtime();
        if (key.account() == 0 || now < blockedUntil || now < recent.getOrDefault(key, 0L) || pending.containsKey(key)) return;
        var weak = new java.lang.ref.WeakReference<>(cell);
        if (pending.size() >= 16) pending.remove(pending.keySet().iterator().next());
        pending.put(key, () -> {
            var view = weak.get();
            if (view == null || !view.isShown() || view.getMessageObject() != obj ||
                    !view.getGlobalVisibleRect(new android.graphics.Rect()) || !allowed(slot,key) || obj.memoDeleted) {
                next();
                return;
            }
            var controller = MessagesController.getInstance(slot);
            var channel = controller.getChat(-key.dialog());
            if (channel == null || m.replies == null || HistoryOptions.on(slot,-m.replies.channel_id,"disabled")) {
                next();
                return;
            }
            if (recent.size() >= 512) recent.remove(recent.keySet().iterator().next());
            recent.put(key, android.os.SystemClock.elapsedRealtime() + 300000L);
            var request = new TLMethod_messages_getDiscussionMessage();
            request.peer = controller.getInputPeer(key.dialog());
            request.msg_id = key.id();
            var api = org.telegram.tgnet.ConnectionsManager.getInstance(slot);
            api.sendRequest(request, (response,error) -> AndroidUtilities.runOnUIThread(() -> {
                if (error != null || !(response instanceof TLGen_messages_DiscussionMessage info)
                        || !allowed(slot,key) || info.messages.isEmpty()) { finish(error); return; }
                controller.putUsers(info.users,false);
                controller.putChats(info.chats,false);
                var root = info.messages.get(info.messages.size()-1);
                long group = MessageObject.getDialogId(root);
                if (group >= 0 || root.id <= 0 || m.replies == null || group != -m.replies.channel_id
                        || HistoryOptions.on(slot,group,"disabled")) { next(); return; }
                var replies = new TLMethod_messages_getReplies();
                replies.peer = controller.getInputPeer(group);
                replies.msg_id = root.id;
                replies.limit = 100;
                api.sendRequest(replies, (res,err) -> AndroidUtilities.runOnUIThread(() -> {
                    try {
                        if (err != null || !(res instanceof TLGen_messages_Messages page) || !allowed(slot,key)) return;
                        controller.putUsers(page.users,false);
                        controller.putChats(page.chats,false);
                        captureMessages(slot, channel, key.id(), group, root.id, page.messages);
                    } finally { finish(err); }
                }));
            }));
        });
        if (!busy) next();
    }

    private static boolean allowed(int slot, MemoStore.Key key) {
        return Memo.account(slot) == key.account() && Memo.settings().saveDeleted()
                && !HistoryOptions.on(slot,key.dialog(),"disabled");
    }

    private static void finish(TLRPC.TL_error error) {
        if (error != null && error.text != null && error.text.startsWith("FLOOD_WAIT_")) {
            blockedUntil = android.os.SystemClock.elapsedRealtime() + Math.max(60L, Utilities.parseInt(error.text)) * 1000L;
            pending.clear();
        }
        next();
    }

    private static void next() {
        busy = !pending.isEmpty();
        if (busy) AndroidUtilities.runOnUIThread(() -> {
            if (ApplicationLoader.mainInterfacePaused || pending.isEmpty()) {
                pending.clear();
                busy = false;
                return;
            }
            pending.remove(pending.keySet().iterator().next()).run();
        }, 800);
    }

    public static void capture(int slot, TLGen_Chat channel, int post, long group, long root, List<MessageObject> messages) {
        var raw = new ArrayList<TLRPC.Message>(messages.size());
        for (var obj : messages) {
            if (obj != null && !obj.memoDeleted && obj.messageOwner != null) raw.add(obj.messageOwner);
        }
        captureMessages(slot, channel, post, group, root, raw);
    }

    // Background pages need the wire fields only. Avoid constructing chat cells' MessageObjects.
    private static void captureMessages(int slot, TLGen_Chat channel, int post, long group, long root, List<TLRPC.Message> messages) {
        long owner = Memo.account(slot);
        if (owner == 0 || channel == null || post <= 0 || group >= 0 || root <= 0 || messages.isEmpty()
                || !Memo.settings().saveDeleted() || HistoryOptions.on(slot, -channel.id, "disabled")
                || HistoryOptions.on(slot, group, "disabled")) return;
        var rows = new ArrayList<Object[]>();
        var controller = MessagesController.getInstance(slot);
        for (var m : messages) {
            if (!(m instanceof TLRPC.TL_message) || MessageObject.getDialogId(m) != group || m.id <= 0 || m.reply_to == null || m.action != null
                    || m.ttl > 0 || m.ttl_period > 0 || MessageObject.isSecretMedia(m)) continue;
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
                    for (var row : rows) db.execSQL("INSERT OR REPLACE INTO post_comments SELECT ?1,?2,?3,?4,?5,?6,?7,?8,?9 WHERE NOT EXISTS (SELECT 1 FROM post_comments WHERE account=?1 AND dialog=?2 AND mid=?3 AND discussion=?4 AND cid=?5 AND (edited>?9 OR (edited=?9 AND stamp=?6 AND author=?7 AND body=?8)))", row);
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
