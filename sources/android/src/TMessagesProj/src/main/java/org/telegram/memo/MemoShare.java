package org.telegram.memo;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public final class MemoShare {
    public static void json(Activity activity, String name, String json) {
        if (activity == null) return;
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File dir = new File(ApplicationLoader.getFilesDirFixed(), "cache");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("Cannot create share directory");
                File file = new File(dir, name + ".json");
                try (FileOutputStream output = new FileOutputStream(file)) {
                    output.write(json.getBytes(StandardCharsets.UTF_8));
                }
                Uri uri = FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file);
                Intent intent = new Intent(Intent.ACTION_SEND).setType("application/json")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.setClipData(ClipData.newUri(activity.getContentResolver(), name, uri));
                AndroidUtilities.runOnUIThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) activity.startActivity(Intent.createChooser(intent, null));
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> Toast.makeText(activity, LocaleController.getString(R.string.ErrorOccurred), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private MemoShare() {}
}
