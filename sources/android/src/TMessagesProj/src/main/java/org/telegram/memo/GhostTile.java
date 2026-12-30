package org.telegram.memo;

import android.service.quicksettings.*;
import android.content.ComponentName;
import org.telegram.messenger.*;

@android.annotation.TargetApi(24)
public final class GhostTile extends TileService {
    static void refresh() {
        var app=ApplicationLoader.applicationContext;
        requestListeningState(app,new ComponentName(app,GhostTile.class));
    }
    @Override public void onStartListening() {
        super.onStartListening();
        ApplicationLoader.postInitApplication();
        Tile tile=getQsTile();
        if (tile==null) return;
        int slot=UserConfig.selectedAccount;
        tile.setState(Memo.account(slot)==0?Tile.STATE_UNAVAILABLE:Ghost.enabled(slot)?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
        tile.updateTile();
    }
    @Override public void onClick() {
        super.onClick();
        int slot=UserConfig.selectedAccount;
        if (Memo.account(slot)!=0) Ghost.toggle(slot,this);
        onStartListening();
    }
}
