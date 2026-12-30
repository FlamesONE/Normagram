package org.telegram.memo;

import android.content.ComponentName;
import android.service.quicksettings.*;
import org.telegram.messenger.ApplicationLoader;

@android.annotation.TargetApi(24)
public final class StreamTile extends TileService {
    static void refresh() {
        var app = ApplicationLoader.applicationContext;
        requestListeningState(app, new ComponentName(app, StreamTile.class));
    }
    @Override public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(StreamMode.on() ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
    @Override public void onClick() {
        super.onClick();
        StreamMode.set(!StreamMode.on());
        onStartListening();
    }
}
