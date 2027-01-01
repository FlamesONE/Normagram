package org.telegram.memo;
import org.telegram.tlgen.*;

import android.text.*;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.*;
import static org.telegram.messenger.LocaleController.*;

public final class ChatList {
    static final Integer[] WAITS={0,1,6,12,24,48,72,168};
    static final String[] SWIPES={"off","pin","read","archive","mute","delete"};
    private static final int[] ACTIONS={-1,SwipeGestureSettingsView.SWIPE_GESTURE_PIN,SwipeGestureSettingsView.SWIPE_GESTURE_READ,
            SwipeGestureSettingsView.SWIPE_GESTURE_ARCHIVE,SwipeGestureSettingsView.SWIPE_GESTURE_MUTE,SwipeGestureSettingsView.SWIPE_GESTURE_DELETE};

    public static int swipe(int slot,float shift) {
        return shift>0?ACTIONS[Math.max(0,java.util.Arrays.asList(SWIPES).indexOf(MemoPrefs.data().optString("swipe_right")))]:SharedConfig.getChatSwipeAction(slot);
    }

    public static boolean swipesRight(int slot,long dialog) {
        int action=swipe(slot,1);
        boolean service=dialog==UserConfig.getInstance(slot).getClientUserId() || dialog==777000;
        return action>=0 && !DialogObject.isFolderDialogId(dialog) && !ChatObject.isCommunity(slot,dialog)
                && !(service && action==SwipeGestureSettingsView.SWIPE_GESTURE_ARCHIVE);
    }

    static String duration(int seconds) {
        int hours=seconds/3600;
        return hours<48?formatString(R.string.NormaHoursShort,hours):formatString(R.string.NormaDaysShort,hours/24);
    }

    static boolean waits(TLGen_User user,TLRPC.Message last,int now,int hours) {
        return hours>0 && user!=null && !user.bot && !user.self && !UserObject.isService(user.id) && last!=null && !last.out
                && last.id>0 && last.action==null && now-last.date>=hours*3600;
    }

    public static CharSequence waiting(int slot,TLGen_User user,MessageObject last,CharSequence text) {
        if (user==null || last==null || !waits(user,last.messageOwner,Memo.now(slot),MemoPrefs.data().optInt("unanswered_hours"))) return text;
        var label=new SpannableStringBuilder(formatString(R.string.NormaWaiting,duration(Memo.now(slot)-last.messageOwner.date)));
        label.setSpan(new ForegroundColorSpanThemable(Theme.key_windowBackgroundWhiteBlueText,null),0,label.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label.append(" · ").append(text==null?"":text);
    }

    static int unread(int slot) {
        int count=0;
        for (var dialog:MessagesController.getInstance(slot).getAllDialogs())
            if (!DialogObject.isFolderDialogId(dialog.id) && dialog.unread_count>0) count++;
        return count;
    }

    private ChatList() {}
}
