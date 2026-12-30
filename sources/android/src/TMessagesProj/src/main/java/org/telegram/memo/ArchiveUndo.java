package org.telegram.memo;

import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

final class ArchiveUndo {
    private static final Set<MemoStore.Key> hidden=ConcurrentHashMap.newKeySet();
    static boolean pending(MemoStore.Key key) { return hidden.contains(key); }

    static void hide(BaseFragment host,List<MemoStore.Key> keys,Runnable refresh) {
        hidden.addAll(keys);
        int slot=host.getCurrentAccount();
        long owner=Memo.account(slot);
        Runnable reload=()->{
            hidden.removeAll(keys);
            if (host.getParentActivity()!=null && owner==Memo.account(slot)) refresh.run();
        };
        var undo=BulletinFactory.of(host).createUndoBulletin(LocaleController.getString(R.string.NormaLogRemoved),reload,()->
            MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(()->{
                boolean done=Memo.read(db->{
                    for (var key:keys) {
                        db.remove(key);
                        ViewedMedia.remove(key);
                        MemoMedia.remove(key);
                        MemoMedia.removeVersions(key);
                    }
                    return true;
                },false);
                hidden.removeAll(keys);
                if (!done) AndroidUtilities.runOnUIThread(reload);
            }));
        undo.getLayout().setCustomBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(16),
                Theme.getColor(Theme.key_undo_background)|0xff000000));
        undo.setDuration(5000).show();
    }
}
