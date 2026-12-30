package org.telegram.memo;

import android.app.Activity;
import android.app.Application;
import android.os.*;
import android.view.*;
import android.view.inspector.WindowInspector;
import org.telegram.messenger.*;

import java.util.*;

/** Keeps every window of the app out of screenshots, recordings and screen sharing. */
public final class StreamMode {
    private static final int FLAG = WindowManager.LayoutParams.FLAG_SECURE;
    private static final Set<View> covered = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<Activity> open = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Runnable sweep = StreamMode::sweep;
    private static int visible;
    private static Boolean on;

    public static boolean on() {
        if (on == null) on = ChatLock.local().getBoolean("stream_mode", false);
        return on;
    }

    static void set(boolean value) {
        on = value;
        ChatLock.local().edit().putBoolean("stream_mode", value).apply();
        for (Activity activity : open) FlagSecureReason.refresh(activity.getWindow());
        if (!value) for (View root : new ArrayList<>(covered)) uncover(root);
        sweep();
        if (Build.VERSION.SDK_INT >= 24) StreamTile.refresh();
    }

    public static void start(Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle state) {
                open.add(activity);
                if (on()) FlagSecureReason.refresh(activity.getWindow());
            }
            @Override public void onActivityStarted(Activity activity) {
                visible++;
                sweep();
            }
            @Override public void onActivityStopped(Activity activity) { visible--; }
            @Override public void onActivityDestroyed(Activity activity) { open.remove(activity); }
            @Override public void onActivityResumed(Activity activity) {}
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
        });
    }

    public static void cover(View view) {
        if (view == null || !on()) return;
        View root = view.getRootView();
        if (!(root.getLayoutParams() instanceof WindowManager.LayoutParams params) || (params.flags & FLAG) != 0) return;
        params.flags |= FLAG;
        if (update(root, params)) covered.add(root);
    }

    private static void uncover(View root) {
        covered.remove(root);
        if (FlagSecureReason.owns(root) || !(root.getLayoutParams() instanceof WindowManager.LayoutParams params)) return;
        for (Activity activity : open)
            if (activity.getWindow().peekDecorView() == root) return;
        params.flags &= ~FLAG;
        update(root, params);
    }

    private static boolean update(View root, WindowManager.LayoutParams params) {
        if (!root.isAttachedToWindow()) return false;
        try {
            ((WindowManager) root.getContext().getSystemService(android.content.Context.WINDOW_SERVICE)).updateViewLayout(root, params);
            return true;
        } catch (IllegalArgumentException e) {
            FileLog.e(e);
            return false;
        }
    }

    // Several screens clear the flag on their own, so it is checked again while the app is visible.
    private static void sweep() {
        AndroidUtilities.cancelRunOnUIThread(sweep);
        if (!on() || visible <= 0) return;
        covered.removeIf(root -> !root.isAttachedToWindow());
        if (Build.VERSION.SDK_INT >= 29) for (View root : WindowInspector.getGlobalWindowViews()) cover(root);
        else for (Activity activity : open) FlagSecureReason.refresh(activity.getWindow());
        AndroidUtilities.runOnUIThread(sweep, 300);
    }
}
