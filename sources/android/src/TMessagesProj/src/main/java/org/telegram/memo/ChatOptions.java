package org.telegram.memo;

import android.text.TextUtils;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;

import static org.telegram.messenger.LocaleController.getString;

public final class ChatOptions {
    public static String channelButton() { return MemoPrefs.data().optString("channel_button","mute"); }

    public static boolean on(String key) {
        return MemoPrefs.data().optBoolean(key);
    }

    public static void input(android.view.View... buttons) {
        String[] keys = {"hide_attach","hide_commands","hide_commands","hide_emoji_button","hide_mic","hide_gift","hide_ai"};
        for (int i = 0; i < buttons.length; i++)
            if (buttons[i] != null && on(keys[i]) && buttons[i].getVisibility() != android.view.View.GONE)
                buttons[i].setVisibility(android.view.View.GONE);
    }

    public static boolean hideReactions(MessageObject message) {
        if (message.getDialogId() >= 0) return on("hide_reactions_private");
        var chat = MessagesController.getInstance(message.currentAccount).getChat(-message.getDialogId());
        return on(ChatObject.isChannel(chat) && !chat.megagroup ? "hide_reactions_channels" : "hide_reactions_groups");
    }

    private static final java.util.regex.Pattern excess = java.util.regex.Pattern.compile("[\\p{Mn}\\p{Me}]{4,}");

    public static CharSequence clean(CharSequence text) {
        if (text == null || !on("filter_zalgo")) return text;
        var matcher = excess.matcher(text);
        android.text.SpannableStringBuilder copy = null;
        while (matcher.find()) {
            if (copy == null) copy = new android.text.SpannableStringBuilder(text);
            for (int i = matcher.start()+2; i < matcher.end(); i++) copy.replace(i,i+1,"\u200b");
        }
        return copy == null ? text : copy;
    }

    public static String time(int date) {
        long millis = date * 1000L;
        if (!on("show_seconds")) return LocaleController.getInstance().getFormatterDay().format(millis);
        return LocaleController.getInstance().getFormatterDayWithSeconds().format(millis);
    }

    public static CharSequence title(CharSequence text, int slot, long id) {
        String format = MemoPrefs.data().optString("show_peer_id", "off");
        if (id == 0 || DialogObject.isEncryptedDialog(id) || format.equals("off")) return text;
        long value = format.equals("telegram") ? Math.abs(id) :
                FilterRules.peer(id, id < 0 && ChatObject.isChannel(MessagesController.getInstance(slot).getChat(-id)));
        String suffix = " · " + value;
        return text.toString().endsWith(suffix) ? text : TextUtils.concat(text, suffix);
    }

    public static int firstFolder(ArrayList<MessagesController.DialogFilter> folders) {
        if (on("hide_all_chats_folder") && folders.size() > 1) {
            for (int i = 0; i < folders.size(); i++) {
                if (!folders.get(i).isDefault() && !folders.get(i).locked) return i;
            }
        }
        return -1;
    }

    private static final java.util.Set<String> confirming=new java.util.HashSet<>();

    public static boolean confirm(int slot, SendMessagesHelper.SendMessageParams params, Runnable send) {
        if (params.replyToStoryItem != null && params.replyToStoryItem.memoConfirmReply && params.retryMessageObject == null) {
            long owner = Memo.account(slot);
            AndroidUtilities.runOnUIThread(() -> {
                var host = LaunchActivity.getSafeLastFragment();
                if (host == null || host.getParentActivity() == null || host.getCurrentAccount() != slot) return;
                host.showDialog(new AlertDialog.Builder(host.getParentActivity()).setTitle(getString(R.string.NormaIncognito))
                        .setMessage(getString(R.string.NormaRevealView))
                        .setNegativeButton(getString(R.string.NormaNoSend), null)
                        .setPositiveButton(getString(R.string.Send), (dialog, which) -> {
                            if (owner != Memo.account(slot)) return;
                            params.replyToStoryItem.memoConfirmReply = false;
                            send.run();
                        }).create());
            });
            return true;
        }
        TLRPC.Document doc = params.document;
        if (params.memoConfirmed || params.retryMessageObject != null || doc == null && params.videoEditedInfo == null) return false;
        int question;
        if (params.videoEditedInfo != null && params.videoEditedInfo.roundVideo || MessageObject.isRoundVideoDocument(doc))
            question = on("confirm_round") ? R.string.NormaAskRound : 0;
        else if (MessageObject.isVoiceDocument(doc)) question = on("confirm_voice") ? R.string.NormaAskVoice : 0;
        else if (MessageObject.isStickerDocument(doc) || MessageObject.isVideoStickerDocument(doc) || MessageObject.isAnimatedStickerDocument(doc,true))
            question = on("confirm_sticker") ? R.string.NormaAskSticker : 0;
        else if (MessageObject.isGifDocument(doc)) question = on("confirm_gif") ? R.string.NormaAskGif : 0;
        else return false;
        if (question == 0) return false;
        long owner = Memo.account(slot);
        AndroidUtilities.runOnUIThread(() -> {
            var host = LaunchActivity.getSafeLastFragment();
            if (host == null || host.getParentActivity() == null || host.getCurrentAccount() != slot) return;
            String key=owner+"/"+params.peer+"/"+(doc==null?0:doc.id);
            if(!confirming.add(key)) return;
            var builder=new AlertDialog.Builder(host.getParentActivity()).setTitle(getString(question));
            if(question==R.string.NormaAskSticker) {
                var frame=new android.widget.FrameLayout(host.getParentActivity());
                var cell=new org.telegram.ui.Cells.StickerEmojiCell(host.getParentActivity(),false,null);
                cell.setSticker(doc,"recent",false);
                frame.addView(cell,new android.widget.FrameLayout.LayoutParams(AndroidUtilities.dp(140),AndroidUtilities.dp(140),android.view.Gravity.CENTER));
                builder.setView(frame);
            }
            var confirmation=builder.setOnDismissListener(d->confirming.remove(key))
                    .setNegativeButton(getString(R.string.Cancel), null)
                    .setPositiveButton(getString(R.string.Send), (dialog, which) -> {
                        if (owner != Memo.account(slot) || params.memoConfirmed) return;
                        params.memoConfirmed = true;
                        send.run();
                    }).create();
            if (host.showDialog(confirmation,d->confirming.remove(key))==null) confirming.remove(key);
        });
        return true;
    }

    private ChatOptions() {}
}
