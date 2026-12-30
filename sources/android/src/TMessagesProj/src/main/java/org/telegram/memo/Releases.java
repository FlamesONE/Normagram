package org.telegram.memo;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.LaunchActivity;

import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public final class Releases {
    public static final String VERSION = "1.0.0";
    private static final String REPO = "FlamesONE/Normagram";
    private static final String LAST = "normagram_release_check";
    private static final long DAY = 86400000L;

    static boolean newer(String tag) {
        if (!tag.matches("v[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")) return false;
        String[] here = VERSION.split("\\.");
        String[] there = tag.substring(1).split("\\.");
        for (int i = 0; i < 3; i++) {
            int delta = Integer.parseInt(there[i]) - Integer.parseInt(here[i]);
            if (delta != 0) return delta > 0;
        }
        return false;
    }

    static void open(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://github.com/" + REPO + "/releases/latest")));
        } catch (android.content.ActivityNotFoundException ignored) {}
    }

    public static void check(LaunchActivity activity) {
        var prefs = MessagesController.getGlobalMainSettings();
        long now = System.currentTimeMillis();
        long age = now - prefs.getLong(LAST, 0);
        if (age >= 0 && age < DAY) return;
        prefs.edit().putLong(LAST, now).apply();
        Utilities.externalNetworkQueue.postRunnable(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setRequestProperty("User-Agent", "Normagram-Android/" + VERSION);
                if (connection.getResponseCode() != 200) return;
                var data = new ByteArrayOutputStream();
                try (var in = connection.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    for (int n; (n = in.read(buffer)) != -1;) {
                        if (data.size() + n > 131072) return;
                        data.write(buffer, 0, n);
                    }
                }
                String tag = new JSONObject(data.toString("UTF-8")).optString("tag_name");
                if (!newer(tag)) return;
                AndroidUtilities.runOnUIThread(() -> {
                    var fragment = LaunchActivity.getLastFragment();
                    if (fragment == null || fragment.getParentActivity() != activity || !activity.hasWindowFocus()) return;
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.chats_infotip,
                            LocaleController.getString(R.string.NormaAvailable) + " " + tag,
                            LocaleController.getString(R.string.NormaReleases), () -> open(activity)).show();
                });
            } catch (Exception ignored) {
                // Offline or rate limited. Never interrupt chats or retry in a loop.
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }
}
