package org.telegram.memo;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public final class Releases {
    public static final String VERSION = "1.2.1";
    private static final String REPO = "FlamesONE/Normagram";
    private static final String LAST = "normagram_release_check";
    private static final String AVAILABLE = "available_android_release";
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

    private static final String APK = "Normagram-Android-arm64.apk";
    private static final String PUBLIC = "app.normagram.client";
    private static boolean checking;
    private static volatile boolean requested;
    private static volatile int progress = -1;

    static String progressText() {
        int percent = progress;
        if (percent < 0) return "";
        boolean ru = java.util.Locale.getDefault().getLanguage().equals("ru");
        if (percent == 100) return ru ? "Проверяю подпись…" : "Verifying signature…";
        return (ru ? "Загрузка" : "Downloading") + " · " + percent + "%";
    }

    static String available(android.content.Context context) {
        String tag = context.getSharedPreferences("releases", 0).getString(AVAILABLE, "");
        return newer(tag) ? tag : "";
    }

    // Keep an open settings screen in sync without holding a reference after detach.
    static void observe(android.view.View view, Runnable refresh) {
        var prefs = view.getContext().getSharedPreferences("releases", 0);
        view.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            final android.content.SharedPreferences.OnSharedPreferenceChangeListener listener =
                    (store, key) -> { if (AVAILABLE.equals(key)) refresh.run(); };
            public void onViewAttachedToWindow(android.view.View v) {
                prefs.registerOnSharedPreferenceChangeListener(listener);
                refresh.run();
            }
            public void onViewDetachedFromWindow(android.view.View v) {
                prefs.unregisterOnSharedPreferenceChangeListener(listener);
            }
        });
    }

    public static void manual(Activity activity) {
        if (activity == null) return;
        if (checking) {
            requested = true;
            String status = progressText();
            if (status.isEmpty()) feedback(activity, "Идёт проверка обновлений…", "Checking for updates…");
            else feedback(activity, status, status);
            return;
        }
        activity.getSharedPreferences("releases",0).edit().remove(LAST).apply();
        feedback(activity, "Проверяю обновления…", "Checking for updates…");
        check(activity, true);
    }

    public static void check(Activity activity) {
        check(activity, false);
    }

    private static void feedback(Activity activity, String ru, String en) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) {
                String text = java.util.Locale.getDefault().getLanguage().equals("ru") ? ru : en;
                android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    private static void check(Activity activity, boolean manual) {
        var prefs = activity.getSharedPreferences("releases", 0);
        long now = System.currentTimeMillis();
        long age = now - prefs.getLong(LAST, 0);
        if (checking || (age >= 0 && age < DAY)) return;
        checking = true;
        requested = manual;
        prefs.edit().putLong(LAST, now).apply();
        new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            try {
                JSONObject release = metadata();
                String tag = release.getString("tag_name");
                if (!newer(tag) || release.optBoolean("prerelease") || release.optBoolean("draft")) {
                    prefs.edit().remove(AVAILABLE).apply();
                    if (requested) feedback(activity, "Установлена последняя версия Normagram " + VERSION, "Normagram " + VERSION + " is up to date");
                    return;
                }
                if (!PUBLIC.equals(activity.getPackageName())) {
                    show(activity, tag, null);
                    return;
                }
                var assets = release.getJSONArray("assets");
                for (int i=0; i<assets.length(); i++) {
                    var asset = assets.getJSONObject(i);
                    if (!APK.equals(asset.optString("name"))) continue;
                    if (asset.optLong("size") <= 0 || !asset.optString("digest").matches("sha256:[a-f0-9]{64}")) continue;
                    prefs.edit().putString(AVAILABLE, tag).apply();
                    var network = (android.net.ConnectivityManager) activity.getSystemService(Activity.CONNECTIVITY_SERVICE);
                    if (network.isActiveNetworkMetered()) {
                        prefs.edit().putLong(LAST, now - DAY + 3600000L).apply();
                        show(activity, tag, null);
                        return;
                    }
                    if (requested) feedback(activity, "Загружаю Normagram " + tag, "Downloading Normagram " + tag);
                    var file = download(activity, tag, asset);
                    if (file != null) show(activity, tag, file);
                    return;
                }
                prefs.edit().remove(AVAILABLE).apply();
            } catch (Exception ignored) {
                if (requested) feedback(activity, "Не удалось проверить или загрузить обновление. Повторите позже.", "Could not check or download the update. Try again later.");
                prefs.edit().putLong(LAST, now - DAY + 3600000L).apply();
            } finally {
                activity.runOnUiThread(() -> { progress = -1; checking = false; });
            }
        }, "NormagramUpdate").start();
    }

    private static HttpURLConnection connect(String url) throws Exception {
        var connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("User-Agent", "Normagram-Android/" + VERSION);
        return connection;
    }

    private static JSONObject metadata() throws Exception {
        var c = connect("https://api.github.com/repos/" + REPO + "/releases/latest");
        try {
            if (c.getResponseCode() != 200) throw new java.io.IOException();
            var data = new ByteArrayOutputStream();
            try (var in = c.getInputStream()) {
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) != -1;) {
                    if (data.size() + n > 131072) throw new java.io.IOException();
                    data.write(buffer, 0, n);
                }
            }
            return new JSONObject(data.toString("UTF-8"));
        } finally { c.disconnect(); }
    }

    private static java.io.File download(Activity activity, String tag, JSONObject asset) throws Exception {
        long size = asset.getLong("size");
        if (size <= 0 || size > 256L*1024*1024) throw new java.io.IOException();
        var file = new java.io.File(activity.getCacheDir(), "update.apk");
        boolean valid = false;
        try {
            progress = 0;
            String expected = asset.getString("digest");
            if (file.length() != size || !verified(file, expected)) {
                if (file.exists() && !file.delete()) throw new java.io.IOException();
                for (int attempt = 0; attempt < 3; attempt++) {
                    try {
                        transfer(tag, file, size);
                        break;
                    } catch (java.io.IOException failure) {
                        if (attempt == 2) throw failure;
                        Thread.sleep(1000L << attempt);
                    }
                }
                if (file.length() != size || !verified(file, expected)) throw new java.io.IOException();
            }
            var pm = activity.getPackageManager();
            int flags = android.content.pm.PackageManager.GET_SIGNATURES;
            var installed = pm.getPackageInfo(PUBLIC, flags);
            var next = pm.getPackageArchiveInfo(file.getPath(), flags);
            if (next == null || !PUBLIC.equals(next.packageName) || next.versionCode <= installed.versionCode
                    || next.signatures == null || next.signatures.length != 1
                    || !java.util.Arrays.equals(next.signatures,installed.signatures)) throw new java.io.IOException();
            valid = true;
            return file;
        } finally {
            if (!valid) file.delete();
        }
    }

    private static boolean verified(java.io.File file, String expected) throws Exception {
        progress = 100;
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        try (var in = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return expected.equals(String.format(java.util.Locale.ROOT, "sha256:%064x", new java.math.BigInteger(1, digest.digest())));
    }

    private static void transfer(String tag, java.io.File file, long size) throws Exception {
        long offset = file.length();
        if (offset == size) return;
        progress = (int) (100L * offset / size);
        var c = connect("https://github.com/" + REPO + "/releases/download/" + tag + "/" + APK);
        try {
            if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
            int status = c.getResponseCode();
            if (status == 302 || status == 301 || status == 307) {
                var target = new URL(c.getHeaderField("Location"));
                if (!"https".equals(target.getProtocol()) || !target.getHost().endsWith(".githubusercontent.com")) throw new java.io.IOException();
                c.disconnect();
                c = connect(target.toString());
                c.setReadTimeout(60000);
                if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
                status = c.getResponseCode();
            }
            if (status == 200) offset = 0;
            else if (status != 206 || !("bytes " + offset + "-" + (size - 1) + "/" + size).equals(c.getHeaderField("Content-Range"))) {
                throw new java.io.IOException();
            }
            try (var in = c.getInputStream(); var out = new java.io.FileOutputStream(file, offset > 0)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) != -1;) {
                    if (offset + n > size) throw new java.io.IOException();
                    out.write(buffer, 0, n);
                    offset += n;
                    progress = (int) (100L * offset / size);
                }
            }
            if (offset != size) throw new java.io.IOException();
        } finally {
            c.disconnect();
        }
    }

    private static void show(Activity a, String tag, java.io.File apk) {
        a.runOnUiThread(() -> {
            if (a.isFinishing() || a.isDestroyed() || !a.hasWindowFocus()) {
                a.getSharedPreferences("releases",0).edit().remove(LAST).apply();
                return;
            }
            boolean ru = java.util.Locale.getDefault().getLanguage().equals("ru");
            String title = (ru ? "Доступно обновление Normagram " : "Normagram update available ") + tag;
            if (apk != null && android.os.Build.VERSION.SDK_INT >= 31 && a.getPackageManager().canRequestPackageInstalls()) {
                android.widget.Toast.makeText(a,title,android.widget.Toast.LENGTH_LONG).show();
                install(a,apk);
                return;
            }
            new android.app.AlertDialog.Builder(a).setTitle(title)
                    .setMessage(apk == null ? (ru ? "Открыть страницу релиза?" : "Open release page?")
                            : (ru ? "Обновление загружено и подпись проверена." : "Downloaded and signature verified."))
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(ru ? "Обновить" : "Update",(d,i) -> {
                        if (apk == null) open(a);
                        else if (android.os.Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
                            a.getSharedPreferences("releases",0).edit().remove(LAST).apply();
                            a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+PUBLIC)));
                        } else install(a,apk);
                    }).show();
        });
    }

    private static void install(Activity a, java.io.File apk) {
        new Thread(() -> {
            var installer = a.getPackageManager().getPackageInstaller();
            var params = new android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(PUBLIC);
            if (android.os.Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int id = -1;
            try {
                id = installer.createSession(params);
                try (var session = installer.openSession(id)) {
                    try (var out = session.openWrite("base.apk",0,apk.length()); var in = new java.io.FileInputStream(apk)) {
                        byte[] buffer = new byte[65536];
                        for (int n; (n=in.read(buffer)) != -1;) out.write(buffer,0,n);
                        session.fsync(out);
                    }
                    var result = android.app.PendingIntent.getBroadcast(a,id,new Intent(a,Result.class),
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_MUTABLE);
                    session.commit(result.getIntentSender());
                }
            } catch (Exception e) {
                if (id >= 0) installer.abandonSession(id);
                a.runOnUiThread(() -> open(a));
            }
        },"NormagramInstall").start();
    }

    public static final class Result extends android.content.BroadcastReceiver {
        @Override public void onReceive(android.content.Context context, Intent intent) {
            int status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,1);
            if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else {
                new java.io.File(context.getCacheDir(),"update.apk").delete();
                if (status != android.content.pm.PackageInstaller.STATUS_SUCCESS)
                    android.widget.Toast.makeText(context,"Normagram: update cancelled or blocked",android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }
}
