package org.telegram.memo;

import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.Components.ForegroundDetector;
import org.telegram.ui.LauncherIconController;
import org.telegram.ui.ActionBar.Theme;

import static org.telegram.messenger.AndroidUtilities.dp;

public final class Look {
    static final int[] COLORS = {0xffe17076, 0xffeda86c, 0xffa695e7, 0xff7bc862, 0xff6ec9cb, 0xff65aadd, 0xffee7aae};
    static final int WIDTH = 430, RADIUS = 17, AVATARS = 50, OPACITY = 62;
    private static int width = WIDTH, avatars = AVATARS, opacity = OPACITY;
    private static boolean compact, ready;
    private static JSONObject accents = new JSONObject();

    static void load(JSONObject root) {
        width = root.optInt("bubble_width", WIDTH);
        avatars = root.optInt("avatar_radius", AVATARS);
        opacity = root.optInt("deleted_opacity", OPACITY);
        compact = root.optBoolean("compact_chats");
        accents = MemoPrefs.child(root, "account_accents");
        ready = true;
    }

    private static void ensure() {
        if (!ready) MemoPrefs.data();
    }

    static void show(String key, int value) {
        switch (key) {
            case "bubble_width" -> width = value;
            case "bubble_radius" -> SharedConfig.bubbleRadius = value;
            case "avatar_radius" -> avatars = value;
            case "deleted_opacity" -> opacity = value;
        }
    }

    public static boolean original() {return MemoPrefs.data().optBoolean("original_look");}

    // Android closes the app the moment its launcher entry is replaced, so the swap waits until the app is left.
    public static void rememberLauncher(boolean telegram) {
        if (original() == telegram) return;
        try {
            MemoPrefs.save(new JSONObject(MemoPrefs.data().toString()).put("original_look", telegram));
        } catch (JSONException e) {
            org.telegram.messenger.FileLog.e(e);
        }
    }

    static void relabel() {
        var state = ForegroundDetector.getInstance();
        if (state == null || state.isBackground()) {
            LauncherIconController.setIcon(original() ? LauncherIconController.LauncherIcon.TELEGRAM : LauncherIconController.LauncherIcon.DEFAULT);
            return;
        }
        state.addListener(new ForegroundDetector.Listener() {
            @Override public void onBecameForeground() {}

            @Override public void onBecameBackground() {
                state.removeListener(this);
                LauncherIconController.setIcon(original() ? LauncherIconController.LauncherIcon.TELEGRAM : LauncherIconController.LauncherIcon.DEFAULT);
            }
        });
    }

    public static int badge() {return original() ? R.drawable.notification : R.drawable.norma_notification;}

    static int percent(int width) {
        return Math.min(100, Math.round(width * 100f / WIDTH));
    }

    public static int width(int full) {
        ensure();
        return width >= WIDTH ? full : full * width / WIDTH;
    }

    public static float opacity() {
        ensure();
        return opacity / 100f;
    }

    public static boolean square() {
        ensure();
        return avatars < AVATARS;
    }

    public static float corner(float stock, float side) {
        return square() ? Math.min(stock, side * avatars / 100f) : stock;
    }

    public static float ring(float stock, float side) {
        return square() ? side * avatars / 100f : stock;
    }

    public static int[] corners(int[] stock, float side, int[] out) {
        if (!square()) return stock;
        for (int i = 0; i < stock.length; i++) out[i] = (int) corner(stock[i], side);
        return out;
    }

    public static int lift() {
        ensure();
        return compact ? dp(4) : 0;
    }

    static int accent(long uid) {
        ensure();
        return color(accents.optString(Long.toString(uid)));
    }

    static int color(String hex) {
        return hex.matches("#[0-9a-fA-F]{6}") ? 0xff000000 | Integer.parseInt(hex.substring(1), 16) : 0;
    }

    static CharSequence dot(int color, String name) {
        if (color == 0) return name;
        var text = new SpannableString("●  " + name);
        text.setSpan(new ForegroundColorSpan(color), 0, 1, 0);
        return text;
    }

    public static void accent(View row, int account) {
        int color = accent(Memo.account(account));
        if (color == 0) {
            row.setForeground(null);
            return;
        }
        var bar = new GradientDrawable();
        bar.setColor(color);
        bar.setCornerRadius(dp(2));
        var layer = new LayerDrawable(new android.graphics.drawable.Drawable[]{bar});
        layer.setLayerSize(0, dp(4), dp(24));
        layer.setLayerGravity(0, Gravity.START | Gravity.CENTER_VERTICAL);
        layer.setLayerInsetStart(0, dp(4));
        row.setForeground(layer);
    }

    static void radius(int value) {
        SharedConfig.bubbleRadius = value;
        MessagesController.getGlobalMainSettings().edit().putInt("bubbleRadius", value).apply();
    }

    static JSONObject night(JSONObject out) throws JSONException {
        return out.put("night_schedule", Theme.selectedAutoNightType == Theme.AUTO_NIGHT_TYPE_SCHEDULED)
                .put("night_start", Theme.autoNightDayStartTime / 60 % 24).put("night_end", Theme.autoNightDayEndTime / 60 % 24);
    }

    static void applyNight(JSONObject patch, JSONObject merged) {
        if (!patch.has("night_schedule") && !patch.has("night_start") && !patch.has("night_end")) return;
        if (Theme.selectedAutoNightType == Theme.AUTO_NIGHT_TYPE_SYSTEM) return;
        boolean on = merged.optBoolean("night_schedule");
        if (on) Theme.selectedAutoNightType = Theme.AUTO_NIGHT_TYPE_SCHEDULED;
        else if (Theme.selectedAutoNightType == Theme.AUTO_NIGHT_TYPE_SCHEDULED) Theme.selectedAutoNightType = Theme.AUTO_NIGHT_TYPE_NONE;
        if (patch.has("night_start")) Theme.autoNightDayStartTime = merged.optInt("night_start") * 60;
        if (patch.has("night_end")) Theme.autoNightDayEndTime = merged.optInt("night_end") * 60;
        Theme.saveAutoNightThemeConfig();
        Theme.checkAutoNightThemeConditions();
    }

    private Look() {}
}
