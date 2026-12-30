package org.telegram.memo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.widget.*;
import org.telegram.messenger.BuildVars;
import org.telegram.ui.LaunchActivity;
import java.io.*;
import java.util.Locale;

public final class Setup extends Activity {
    private static File file(Context c) { return new File(c.getNoBackupFilesDir(), "normagram-api"); }

    public static void load(Context context) {
        // A public update replaces the APK and its embedded credentials.
        // Keep any previously configured pair, including on a Friends install.
        if (BuildVars.APP_ID > 0) {
            File target = file(context);
            if (!target.exists() && BuildVars.APP_HASH.matches("[a-fA-F0-9]{32}")) {
                File pending = null;
                try {
                    pending = File.createTempFile("normagram-api-", ".tmp", target.getParentFile());
                    try (var out = new DataOutputStream(new FileOutputStream(pending))) {
                        out.writeInt(BuildVars.APP_ID);
                        out.writeUTF(BuildVars.APP_HASH);
                    }
                    if (!target.exists() && !pending.renameTo(target)) {
                        throw new IOException("Cannot commit API settings");
                    }
                } catch (IOException e) {
                    android.util.Log.w("Normagram", "Cannot persist API settings for updates");
                } finally {
                    if (pending != null) pending.delete();
                }
            }
            return;
        }
        if (!file(context).exists()) return;
        try (var in = new DataInputStream(new FileInputStream(file(context)))) {
            int id = in.readInt();
            String hash = in.readUTF();
            if (id > 0 && hash.matches("[a-fA-F0-9]{32}")) {
                BuildVars.APP_ID = id;
                BuildVars.APP_HASH = hash;
            }
        } catch (IOException ignored) {}
    }

    private void enter() {
        startActivity(new Intent(this, LaunchActivity.class).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (BuildVars.APP_ID > 0) { enter(); return; }
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        boolean ru = Locale.getDefault().getLanguage().equals("ru");
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(24 * getResources().getDisplayMetrics().density);
        list.setPadding(pad, pad*2, pad, pad);
        scroll.addView(list);
        TextView title = new TextView(this);
        title.setText("Normagram   " + Releases.VERSION);
        title.setTextSize(26);
        list.addView(title);
        TextView info = new TextView(this);
        info.setTextSize(16);
        info.setText(ru ? "Введите свои API ID и API hash из API development tools. Они сохраняются в закрытой папке приложения. Не вводите пароль или код входа."
                : "Enter your own API ID and API hash from API development tools. They stay in private app storage. Do not enter a password or login code.");
        info.setPadding(0,pad,0,pad);
        list.addView(info);
        Button web = new Button(this);
        web.setText("my.telegram.org/apps");
        web.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))); }
            catch (android.content.ActivityNotFoundException ignored) {}
        });
        list.addView(web);
        EditText id = new EditText(this), hash = new EditText(this);
        id.setHint("API ID");
        id.setInputType(InputType.TYPE_CLASS_NUMBER);
        hash.setHint("API hash");
        hash.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        hash.setSaveEnabled(false);
        list.addView(id);
        list.addView(hash);
        Button save = new Button(this);
        save.setText(ru ? "Продолжить" : "Continue");
        list.addView(save);
        save.setOnClickListener(v -> {
            String value = hash.getText().toString().trim();
            int number;
            try { number = Integer.parseInt(id.getText().toString().trim()); }
            catch (NumberFormatException e) { number = 0; }
            if (number <= 0) { id.setError("API ID"); return; }
            if (!value.matches("[a-fA-F0-9]{32}")) { hash.setError("API hash"); return; }
            try (var out = new DataOutputStream(new FileOutputStream(file(this)))) {
                out.writeInt(number);
                out.writeUTF(value);
            } catch (IOException e) { info.setText(ru ? "Ошибка сохранения" : "Cannot save"); return; }
            load(this);
            if (BuildVars.APP_ID > 0) enter();
        });
        Button updates = new Button(this);
        updates.setVisibility(android.view.View.GONE);
        Releases.observe(updates, () -> {
            String tag = Releases.available(this);
            updates.setVisibility(android.view.View.VISIBLE);
            updates.setText(tag.isEmpty() ? getString(org.telegram.messenger.R.string.NormaCheckUpdate) : (ru ? "Обновить до " : "Update to ") + tag);
        });
        updates.setOnClickListener(v -> Releases.manual(this));
        list.addView(updates);
        setContentView(scroll);
        Releases.check(this);
    }
}
