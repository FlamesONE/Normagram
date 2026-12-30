package org.telegram.memo;

import android.content.*;
import android.os.Bundle;
import androidx.core.content.pm.*;
import androidx.core.graphics.drawable.IconCompat;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.*;

import static org.telegram.messenger.LocaleController.getString;

/** Launcher icon shortcuts: ghost mode, saved messages, deleted messages. */
public final class IconLinks {
    private static final String ACTION = "norma_shortcut";

    public static void ids(java.util.List<String> to) {
        for (String id : new String[]{"ghost", "saved", "deleted"}) to.add("norma_" + id);
    }

    public static void push(Context context) {
        push(context, "ghost", R.string.NormaGhost, R.drawable.norma_ghost, 1);
        push(context, "saved", R.string.SavedMessages, R.drawable.msg_saved, 2);
        push(context, "deleted", R.string.NormaArchive, R.drawable.msg_delete, 3);
    }

    private static void push(Context context, String id, int label, int icon, int rank) {
        ShortcutManagerCompat.pushDynamicShortcut(context, new ShortcutInfoCompat.Builder(context, "norma_" + id)
                .setShortLabel(getString(label)).setLongLabel(getString(label))
                .setIcon(IconCompat.createWithResource(context, icon)).setRank(rank)
                .setIntent(new Intent(context, LaunchActivity.class).setAction(ACTION).putExtra("target", id)
                        .putExtra("hash", SharedConfig.directShareHash)).build());
    }

    /** The hash keeps other apps from switching ghost mode through the exported activity. */
    public static boolean open(LaunchActivity host, Intent intent, int slot) {
        if (!ACTION.equals(intent.getAction())) return false;
        String target = intent.getStringExtra("target"), hash = intent.getStringExtra("hash");
        intent.setAction(null);
        if (target == null || hash == null || !hash.equals(SharedConfig.directShareHash) || Memo.account(slot) == 0) return false;
        BaseFragment screen = switch (target) {
            case "saved" -> {
                var args = new Bundle();
                args.putLong("user_id", Memo.account(slot));
                yield new ChatActivity(args);
            }
            case "deleted" -> new ArchiveScreen(0);
            default -> null;
        };
        if (screen != null) host.presentFragment(screen);
        else if (target.equals("ghost")) Ghost.toggle(slot, host);
        else return false;
        return true;
    }
}
