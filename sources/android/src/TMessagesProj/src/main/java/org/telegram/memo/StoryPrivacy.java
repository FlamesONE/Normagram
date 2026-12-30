package org.telegram.memo;

import android.content.Context;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLObject;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Cells.CheckBoxCell;

import java.util.function.Consumer;

import static org.telegram.messenger.LocaleController.getString;

public final class StoryPrivacy {
    private static final java.util.Map<TLObject,Boolean> views =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static <T extends TLObject> T view(T request, boolean hidden) {
        views.put(request, hidden);
        return request;
    }

    static Boolean decision(TLObject request) {
        return views.get(request);
    }

    public static void choose(int slot, Context context, long peer, Consumer<Boolean> open, Runnable cancel) {
        long uid = Memo.account(slot);
        String mode = StoryMode.decide(MemoPrefs.ghost(uid), peer == uid);
        if (!mode.equals("ask")) {
            open.accept(mode.equals("incognito"));
            return;
        }
        CheckBoxCell remember = new CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT);
        remember.setText(getString(R.string.NormaRemember), "", false, false);
        remember.setOnClickListener(v -> remember.setChecked(!remember.isChecked(), true));
        Consumer<Boolean> select = hidden -> {
            if (uid != Memo.account(slot)) {cancel.run();return;}
            if (remember.isChecked()) MemoPrefs.setGhost(uid, StoryMode.KEY, hidden ? "incognito" : "open");
            open.accept(hidden);
        };
        new AlertDialog.Builder(context).setTitle(getString(R.string.NormaStory))
                .setMessage(getString(R.string.NormaIncognitoInfo)).setView(remember)
                .setPositiveButton(getString(R.string.NormaIncognito), (d, i) -> select.accept(true))
                .setNegativeButton(getString(R.string.NormaOpen), (d, i) -> select.accept(false))
                .setOnCancelListener(d -> cancel.run()).show();
    }
}
