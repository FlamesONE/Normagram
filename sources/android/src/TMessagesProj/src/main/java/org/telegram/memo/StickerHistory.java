package org.telegram.memo;

import android.content.SharedPreferences;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import java.util.*;

public final class StickerHistory {
    private final RecentOrder<TLRPC.Document> order = new RecentOrder<>(doc -> doc.id);
    private final SharedPreferences prefs;
    private int cleared;

    public StickerHistory(int slot) {
        prefs = MessagesController.getEmojiSettings(slot);
        cleared = prefs.getInt("norma_recent_clear", -1);
    }

    public static int limit() {
        int value = MemoPrefs.data().optInt("recent_stickers_limit", 200);
        return value == 0 ? Integer.MAX_VALUE : value;
    }

    public void clear(int now) {
        cleared = now;
        prefs.edit().putInt("norma_recent_clear", now).apply();
    }

    public void use(long id, int date, boolean remove) {
        String key = "norma_removed_" + id;
        if (remove) prefs.edit().putInt(key, date).apply();
        else {
            prefs.edit().remove(key).apply();
            order.use(id, Math.max(cleared + 1, date));
        }
    }

    public ArrayList<TLRPC.Document> merge(List<TLRPC.Document> local, List<TLRPC.Document> incoming, List<Integer> dates) {
        var docs = new ArrayList<TLRPC.Document>();
        var times = new ArrayList<Integer>();
        for (int i = 0; i < incoming.size(); i++) {
            var doc = incoming.get(i);
            int time = i < dates.size() ? dates.get(i) : 0;
            if (time <= cleared || time <= prefs.getInt("norma_removed_" + doc.id, -1)) continue;
            docs.add(doc);
            times.add(time);
        }
        return order.merge(local, docs, times, 0);
    }

    public int[] dates(List<TLRPC.Document> items) {
        int[] result = new int[items.size()];
        for (int i = 0; i < result.length; i++) result[i] = order.date(items.get(i));
        return result;
    }

    public static boolean added(int slot, TLRPC.Document doc) {
        return !ChatOptions.on("only_added_stickers") || doc instanceof TLRPC.TL_documentEmpty ||
                MediaDataController.getInstance(slot).isStickerPackInstalled(MessageObject.getStickerSetId(doc));
    }

    public static ArrayList<TLRPC.Document> filter(int slot, ArrayList<TLRPC.Document> docs) {
        if (!ChatOptions.on("only_added_stickers") || docs == null) return docs;
        var result = new ArrayList<>(docs);
        result.removeIf(doc -> !added(slot, doc));
        return result;
    }
}
