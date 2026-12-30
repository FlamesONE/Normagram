package org.telegram.memo;

import android.app.Activity;
import android.content.*;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import org.telegram.messenger.*;
import org.telegram.messenger.R;
import org.telegram.ui.*;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.ActionBar.AlertDialog;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

public final class ChatLock {
    private static final int METHODS=BiometricManager.Authenticators.BIOMETRIC_WEAK|BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    private static final Set<String> opened=ConcurrentHashMap.newKeySet();
    private static volatile Set<String> locks;
    private static Activity asking;
    private static boolean left;
    private static View cover;
    private static final List<View> veiled=new ArrayList<>();

    static SharedPreferences local() {return ApplicationLoader.applicationContext.getSharedPreferences("memo_local",0);}

    private static String key(int slot,long dialog) {return "lock/"+Memo.account(slot)+"/"+dialog;}

    private static Set<String> locks() {
        var all=locks;
        if (all==null) {
            all=ConcurrentHashMap.newKeySet();
            for (String name:local().getAll().keySet()) if (name.startsWith("lock/")) all.add(name);
            locks=all;
        }
        return all;
    }

    public static boolean locked(int slot,long dialog) {
        return dialog!=0 && !locks().isEmpty() && locks().contains(key(slot,dialog));
    }

    public static boolean closed(int slot,long dialog) {
        return locked(slot,dialog) && !opened.contains(key(slot,dialog));
    }

    public static boolean closed(MessageObject message) {
        return message!=null && closed(message.currentAccount,message.getDialogId());
    }

    public static String label() {return getString(R.string.NormaLockClosed);}

    public static String action(int slot,long dialog) {
        return getString(locked(slot,dialog)?R.string.NormaLockRemove:R.string.NormaLockChat);
    }

    static String except(long owner) {
        var ids=new ArrayList<String>();
        String prefix="lock/"+owner+"/";
        for (String name:locks()) if (name.startsWith(prefix) && !opened.contains(name)) ids.add(name.substring(prefix.length()));
        return ids.isEmpty()?"":"dialog NOT IN ("+TextUtils.join(",",ids)+")";
    }

    static void set(int slot,long dialog,boolean lock) {
        String name=key(slot,dialog);
        if (lock) {
            opened.add(name);
            locks().add(name);
            local().edit().putBoolean(name,true).apply();
        } else {
            locks().remove(name);
            local().edit().remove(name).apply();
        }
    }

    static void relock() {opened.clear();}

    static void reread() {locks=null;}

    static long dialog(BaseFragment screen) {
        if (screen instanceof ArchiveScreen archive) return archive.dialog();
        Bundle args=screen==null || screen instanceof DialogsActivity?null:screen.getArguments();
        if (args==null) return 0;
        if (args.containsKey("copy_peer")) return CopyHistory.localId(args.getLong("copy_peer"));
        if (args.getInt("enc_id")!=0) return DialogObject.makeEncryptedDialogId(args.getInt("enc_id"));
        if (args.getLong("dialog_id")!=0) return args.getLong("dialog_id");
        long user=args.getLong("user_id"), chat=args.getLong("chat_id");
        if (screen instanceof ProfileActivity && user==Memo.account(screen.getCurrentAccount()) && !args.getBoolean("saved")) return 0;
        return user!=0?user:-chat;
    }

    private static boolean closed(BaseFragment screen) {
        return screen!=null && closed(screen.getCurrentAccount(),dialog(screen));
    }

    public static boolean gate(BaseFragment screen,Runnable open) {
        if (!closed(screen)) return false;
        ask(screen.getCurrentAccount(),dialog(screen),open);
        return true;
    }

    private static boolean ready(Context context) {
        return BiometricManager.from(context).canAuthenticate(METHODS)==BiometricManager.BIOMETRIC_SUCCESS;
    }

    private static void setup(Context context) {
        new AlertDialog.Builder(context).setTitle(getString(R.string.NormaLockSetup)).setMessage(getString(R.string.NormaLockSetupHint))
                .setNegativeButton(getString(R.string.Cancel),null)
                .setPositiveButton(getString(R.string.NormaLockSettings),(d,i)->context.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS))).show();
    }

    private static void ask(int slot,long dialog,Runnable open) {
        var activity=LaunchActivity.instance;
        if (activity==null || asking==activity || activity.getSupportFragmentManager().isStateSaved()) return;
        String name=key(slot,dialog);
        prompt(activity,DialogObject.getName(slot,dialog),()->{
            opened.add(name);
            open.run();
            refresh(slot);
        });
    }

    /** Actions that expose every chat need the same confirmation as a locked one. */
    static void owner(Runnable open) {
        var activity=LaunchActivity.instance;
        if (locks().isEmpty()) open.run();
        else if (activity!=null && asking!=activity && !activity.getSupportFragmentManager().isStateSaved()) prompt(activity,"Normagram",open);
    }

    private static void prompt(LaunchActivity activity,String subtitle,Runnable open) {
        if (!ready(activity)) {setup(activity);return;}
        asking=activity;
        left=false;
        new BiometricPrompt(activity,ContextCompat.getMainExecutor(activity),new BiometricPrompt.AuthenticationCallback(){
            @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                asking=null;
                open.run();
            }
            @Override public void onAuthenticationError(int code,@NonNull CharSequence text) {
                asking=null;
                if (left) close(activity);
            }
        }).authenticate(new BiometricPrompt.PromptInfo.Builder().setTitle(getString(R.string.NormaLockOpen))
                .setSubtitle(subtitle).setAllowedAuthenticators(METHODS).setConfirmationRequired(false).build());
    }

    private static void refresh(int slot) {
        NotificationCenter.getInstance(slot).postNotificationName(NotificationCenter.dialogsNeedReload);
    }

    private static void published(int slot,long dialog) {
        refresh(slot);
        NotificationsController.getInstance(slot).showNotifications();
        var storage=MessagesStorage.getInstance(slot);
        storage.getStorageQueue().postRunnable(()->storage.updateWidgets(dialog));
    }

    public static void toggle(BaseFragment host,long dialog,Runnable changed) {
        int slot=host.getCurrentAccount();
        if (locked(slot,dialog)) {
            ask(slot,dialog,()->{set(slot,dialog,false);changed.run();published(slot,dialog);});
            return;
        }
        if (!ready(host.getContext())) {setup(host.getContext());return;}
        host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaLockChat)).setMessage(getString(R.string.NormaLockExplain))
                .setNegativeButton(getString(R.string.Cancel),null).setPositiveButton(getString(R.string.NormaLockAction),(d,i)->{
                    set(slot,dialog,true);
                    changed.run();
                    published(slot,dialog);
                }).create());
    }

    public static void stop(LaunchActivity activity) {
        if (asking==activity) {left=true;return;}
        if (!locks().isEmpty()) close(activity);
    }

    private static List<INavigationLayout> layouts(LaunchActivity activity) {
        var all=new ArrayList<INavigationLayout>();
        for (var layout:new INavigationLayout[]{activity.getActionBarLayout(),activity.getRightActionBarLayout(),activity.getLayersActionBarLayout()})
            if (layout!=null && !all.contains(layout)) all.add(layout);
        return all;
    }

    private static void close(LaunchActivity activity) {
        boolean had=!opened.isEmpty();
        opened.clear();
        settle(activity);
        if (had) for (var layout:layouts(activity)) for (var screen:new ArrayList<>(layout.getFragmentStack())) forget(screen);
        if (had) for (int slot=0;slot<UserConfig.MAX_ACCOUNT_COUNT;slot++) if (Memo.account(slot)!=0) refresh(slot);
    }

    /** Results loaded while a chat was open must not outlive it. */
    private static void forget(BaseFragment screen) {
        if (screen instanceof MainTabsActivity tabs) screen=tabs.getDialogsActivity();
        if (screen instanceof DialogsActivity chats) chats.closeSearching();
        else if (screen instanceof ArchiveScreen archive) archive.load(true);
        else if (screen instanceof RuleEditor editor) editor.reload();
        else if (screen!=null && screen.getActionBar()!=null && screen.getActionBar().isSearchFieldVisible()) screen.getActionBar().closeSearchField();
    }

    private static BaseFragment settle(LaunchActivity activity) {
        BaseFragment hidden=null;
        for (var layout:layouts(activity)) {
            var stack=new ArrayList<>(layout.getFragmentStack());
            for (int i=0;i<stack.size();i++) {
                if (!closed(stack.get(i))) continue;
                if (i==stack.size()-1) hidden=stack.get(i);
                else layout.removeFragmentFromStack(stack.get(i),true);
            }
            if (hidden!=null) layout.dismissDialogs();
        }
        if (hidden!=null && PhotoViewer.hasInstance() && PhotoViewer.getInstance().isVisible()) PhotoViewer.getInstance().closePhoto(false,false);
        cover(activity,hidden);
        return hidden;
    }

    public static boolean resume(LaunchActivity activity) {
        if (asking!=null && asking!=activity) asking=null;
        if (locks().isEmpty()) return false;
        var hidden=settle(activity);
        if (hidden==null) return false;
        activity.getWindow().getDecorView().post(()->unlock(activity));
        return true;
    }

    private static void unlock(LaunchActivity activity) {
        var hidden=cover==null?null:settle(activity);
        if (hidden!=null) ask(hidden.getCurrentAccount(),dialog(hidden),()->reveal(activity));
    }

    private static void reveal(LaunchActivity activity) {
        if (settle(activity)==null) for (var layout:layouts(activity)) layout.onResume();
    }

    public static boolean back(LaunchActivity activity,boolean invoked) {
        if (cover==null) return false;
        if (invoked) leave(activity);
        return true;
    }

    private static void leave(LaunchActivity activity) {
        for (var layout:layouts(activity)) {
            var stack=layout.getFragmentStack();
            if (stack.isEmpty() || !closed(stack.get(stack.size()-1))) continue;
            if (stack.size()==1) {activity.finish();return;}
            layout.removeFragmentFromStack(stack.get(stack.size()-1),true);
        }
        reveal(activity);
    }

    private static void cover(LaunchActivity activity,BaseFragment hidden) {
        ViewGroup root=activity.findViewById(android.R.id.content);
        if (cover!=null && (hidden==null || cover.getParent()!=root)) {
            if (cover.getParent() instanceof ViewGroup parent) {
                parent.removeView(cover);
            }
            for (var view:veiled) view.setVisibility(View.VISIBLE);
            veiled.clear();
            cover=null;
        }
        if (hidden==null || cover!=null) return;
        AndroidUtilities.hideKeyboard(root);
        var box=new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClickable(true);
        box.setPadding(dp(32),0,dp(32),0);
        box.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        var icon=new ImageView(activity);
        icon.setImageResource(R.drawable.msg_secret);
        icon.setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon));
        box.addView(icon,dp(48),dp(48));
        var title=line(activity,DialogObject.getName(hidden.getCurrentAccount(),dialog(hidden)),20,Theme.key_windowBackgroundWhiteBlackText);
        title.setTypeface(AndroidUtilities.bold());
        title.setPadding(0,dp(16),0,dp(4));
        box.addView(title);
        box.addView(line(activity,label(),16,Theme.key_windowBackgroundWhiteGrayText));
        var open=line(activity,getString(R.string.NormaLockOpen),16,Theme.key_featuredStickers_buttonText);
        open.setTypeface(AndroidUtilities.bold());
        open.setBackground(Theme.AdaptiveRipple.filledRectByKey(Theme.key_featuredStickers_addButton,8));
        open.setOnClickListener(v->unlock(activity));
        var wide=new LinearLayout.LayoutParams(dp(240),dp(48));
        wide.topMargin=dp(28);
        box.addView(open,wide);
        var exit=line(activity,getString(R.string.NormaLockLeave),16,Theme.key_windowBackgroundWhiteBlueText);
        exit.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector),Theme.RIPPLE_MASK_ALL));
        exit.setOnClickListener(v->leave(activity));
        box.addView(exit,dp(240),dp(48));
        for (int i=0;i<root.getChildCount();i++) {
            var view=root.getChildAt(i);
            if (view.getVisibility()!=View.VISIBLE) continue;
            veiled.add(view);
            view.setVisibility(View.INVISIBLE);
        }
        root.addView(cover=box,new FrameLayout.LayoutParams(-1,-1));
    }

    private static TextView line(Context context,CharSequence value,int size,int color) {
        var view=new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(Theme.getColor(color));
        return view;
    }

    private ChatLock() {}
}
