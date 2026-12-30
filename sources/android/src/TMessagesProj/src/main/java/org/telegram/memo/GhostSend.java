package org.telegram.memo;

import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import org.telegram.tgnet.tl.TL_update;

public final class GhostSend {
    private static final int SCHEDULE = 1 << 10;
    private final long peer;
    private final java.util.function.IntConsumer setDate;
    private boolean automatic;
    private String action = "read_after_reply";
    private int actionId;

    private GhostSend(TLRPC.InputPeer target, int id, String key) {
        peer = DialogObject.getPeerDialogId(target);
        setDate = null;
        action = key;
        actionId = id;
    }

    private GhostSend(int slot, JSONObject mode, TLRPC.InputPeer target, int date, boolean eligible,
                      java.util.function.IntConsumer setter) {
        peer = DialogObject.getPeerDialogId(target);
        setDate = setter;
        if (mode.optBoolean("enabled") && eligible && date == 0 && mode.optBoolean("schedule_messages") && peer != 0
                && peer != Memo.account(slot) && !UserObject.isService(peer) && !UserObject.isReplyUser(peer)) {
            MessagesController controller = MessagesController.getInstance(slot);
            if (controller.getSendPaidMessagesStars(peer) > 0) return;
            if (peer > 0 ? UserObject.isBot(controller.getUser(peer)) : ChatObject.isMonoForum(controller.getChat(-peer))) return;
            automatic = true;
            setter.accept(Delivery.date(ConnectionsManager.getInstance(slot).getCurrentTime(), date, true));
        }
    }

    public static GhostSend prepare(int slot, TLObject request) {
        if (request instanceof TLRPC.TL_messages_sendReaction r && !r.reaction.isEmpty())
            return new GhostSend(r.peer, r.msg_id, "read_after_reaction");
        if (request instanceof TLRPC.TL_messages_sendVote r && !r.options.isEmpty())
            return new GhostSend(r.peer, r.msg_id, "read_after_poll");
        if (!(request instanceof TLRPC.TL_messages_sendMessage || request instanceof TLRPC.TL_messages_sendMedia
                || request instanceof TLRPC.TL_messages_sendMultiMedia || request instanceof TLRPC.TL_messages_sendInlineBotResult
                || request instanceof TLRPC.TL_messages_forwardMessages)) return null;
        JSONObject mode = MemoPrefs.ghost(Memo.account(slot));
        String policy = mode.optString("silent_mode", mode.optBoolean("send_silently") ? "ghost" : "never");
        boolean silent = "always".equals(policy) || ("ghost".equals(policy) && mode.optBoolean("enabled"));
        if (!silent && !mode.optBoolean("enabled")) return null;
        if (request instanceof TLRPC.TL_messages_sendMessage r && r.quick_reply_shortcut == null) {
            r.silent |= silent;
            return new GhostSend(slot, mode, r.peer, r.schedule_date, r.allow_paid_stars == 0 && r.suggested_post == null, date -> {
                r.flags = date == 0 ? r.flags & ~SCHEDULE : r.flags | SCHEDULE;
                r.schedule_date = date;
            });
        }
        if (request instanceof TLRPC.TL_messages_sendMedia r && r.quick_reply_shortcut == null) {
            r.silent |= silent;
            return new GhostSend(slot, mode, r.peer, r.schedule_date, r.allow_paid_stars == 0 && r.suggested_post == null && (r.media == null || r.media.ttl_seconds == 0), date -> {
                r.flags = date == 0 ? r.flags & ~SCHEDULE : r.flags | SCHEDULE;
                r.schedule_date = date;
            });
        }
        if (request instanceof TLRPC.TL_messages_sendMultiMedia r && r.quick_reply_shortcut == null) {
            r.silent |= silent;
            return new GhostSend(slot, mode, r.peer, r.schedule_date, r.allow_paid_stars == 0
                    && r.multi_media.stream().noneMatch(part -> part.media != null && part.media.ttl_seconds != 0), date -> {
                r.flags = date == 0 ? r.flags & ~SCHEDULE : r.flags | SCHEDULE;
                r.schedule_date = date;
            });
        }
        if (request instanceof TLRPC.TL_messages_sendInlineBotResult r && r.quick_reply_shortcut == null) {
            r.silent |= silent;
            return new GhostSend(slot, mode, r.peer, r.schedule_date, r.allow_paid_stars == 0, date -> {
                r.flags = date == 0 ? r.flags & ~SCHEDULE : r.flags | SCHEDULE;
                r.schedule_date = date;
            });
        }
        if (request instanceof TLRPC.TL_messages_forwardMessages r && r.quick_reply_shortcut == null) {
            r.silent |= silent;
            return new GhostSend(slot, mode, r.to_peer, r.schedule_date, r.allow_paid_stars == 0 && r.suggested_post == null, date -> {
                r.flags = date == 0 ? r.flags & ~SCHEDULE : r.flags | SCHEDULE;
                r.schedule_date = date;
            });
        }
        return null;
    }

    public boolean retry(TLRPC.TL_error error) {
        if (error == null || !Delivery.retry(automatic, error.text)) return false;
        automatic = false;
        setDate.accept(0);
        notice(R.string.NormaDelayFailed);
        return true;
    }

    private static void notice(int label) {
        AndroidUtilities.runOnUIThread(()->android.widget.Toast.makeText(ApplicationLoader.applicationContext,LocaleController.getString(label),1).show());
    }

    public static boolean delayed(int slot,long peer) {
        JSONObject mode=MemoPrefs.ghost(Memo.account(slot));
        if (!mode.optBoolean("enabled") || !mode.optBoolean("schedule_messages") || peer==0 ||
                peer==Memo.account(slot) || DialogObject.isEncryptedDialog(peer) || UserObject.isService(peer) || UserObject.isReplyUser(peer)) return false;
        var controller=MessagesController.getInstance(slot);
        return controller.getSendPaidMessagesStars(peer)==0 && (peer>0?!UserObject.isBot(controller.getUser(peer)):!ChatObject.isMonoForum(controller.getChat(-peer)));
    }

    public void sent(int slot, TLObject response) {
        if (automatic) notice(R.string.NormaServerDelay);
        if (!(response instanceof TLRPC.Updates updates)) return;
        Ghost.afterAction(slot);
        JSONObject mode = MemoPrefs.ghost(Memo.account(slot));
        if (!mode.optBoolean("enabled") || !mode.optBoolean("hide_read", true) || !mode.optBoolean(action, actionId == 0) || !"default".equals(Ghost.rule(slot,peer,"read"))) return;
        if (actionId > 0) {
            Ghost.read(slot, peer, 0, actionId);
            return;
        }
        int max = response instanceof TLRPC.TL_updateShortSentMessage shortMessage ? shortMessage.id : 0;
        long topic = 0;
        for (TLRPC.Update update : updates.updates) {
            TLRPC.Message message = update instanceof TL_update.TL_updateNewMessage normal ? normal.message
                    : update instanceof TL_update.TL_updateNewChannelMessage channel ? channel.message : null;
            if (message != null && message.out && message.id > max && MessageObject.getDialogId(message) == peer) {
                max = message.id;
                if (peer < 0 && ChatObject.isForum(MessagesController.getInstance(slot).getChat(-peer)))
                    topic = MessageObject.getTopicId(slot, message, true);
            }
        }
        if (max > 0) Ghost.read(slot, peer, topic, max);
    }
}
