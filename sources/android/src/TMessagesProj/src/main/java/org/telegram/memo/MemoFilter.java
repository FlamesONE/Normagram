package org.telegram.memo;
import org.telegram.tlgen.*;

import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;

public final class MemoFilter {
    private static final DispatchQueue queue = new DispatchQueue("normagramFilters");
    private static JSONObject previous;
    private static FilterRules rules;

    public static boolean skip(MessageObject item) { return item.memoFiltered && !ChatOptions.on("filter_show"); }

    static long peer(MessageObject obj) {
        return FilterRules.peer(obj.getDialogId(), obj.messageOwner.peer_id instanceof TLGen_Peer_peerChannel);
    }

    static long author(MessageObject obj) {
        return FilterRules.peer(obj.getSenderId(), obj.messageOwner.from_id instanceof TLGen_Peer_peerChannel
                || obj.messageOwner.from_id == null && obj.messageOwner.peer_id instanceof TLGen_Peer_peerChannel);
    }

    public static void live(int slot, ArrayList<MessageObject> messages, Consumer<ArrayList<MessageObject>> deliver) {
        ArrayList<MessageObject> copy = new ArrayList<>(messages);
        mark(slot, copy, List.of(), () -> {
            copy.removeIf(MemoFilter::skip);
            if (!copy.isEmpty()) deliver.accept(copy);
        });
    }

    static void mark(int slot, List<MessageObject> objects, List<MessageObject> saved, Runnable deliver) {
        JSONObject data = MemoPrefs.data();
        boolean blocked = data.optBoolean("hide_blocked");
        boolean enabled = data.optBoolean("filters_enabled", true) && data.optBoolean("filters_in_chats", true);
        if (objects.isEmpty() && saved.isEmpty()) {
            for (MessageObject item : objects) item.memoFiltered = false;
            deliver.run();
            return;
        }
        ArrayList<MessageObject> batch = new ArrayList<>(objects);
        batch.addAll(saved);
        long owner = Memo.account(slot);
        boolean[] hidden = new boolean[batch.size()];
        for (int i = 0; blocked && i < batch.size(); i++)
            hidden[i] = MessagesController.getInstance(slot).blockePeers.indexOfKey(batch.get(i).getSenderId()) >= 0;
        queue.postRunnable(() -> {
            if (previous != data) {
                rules = new FilterRules(data);
                previous = data;
            }
            HashSet<Long> albums = new HashSet<>();
            for (int i = 0; i < batch.size(); i++) {
                MessageObject item = batch.get(i);
                if (item.getId() <= 0 || item.messageOwner.action != null) {
                    hidden[i] = false;
                    continue;
                }
                hidden[i] = !MessageTools.showing(slot,item.getDialogId()) && (MessageTools.manuallyHidden(slot,item) ||
                        enabled && (hidden[i] || rules.hide(peer(item), author(item), item.messageOwner.message)));
                if (hidden[i] && item.getGroupId() != 0) albums.add(item.getGroupId());
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (owner != Memo.account(slot)) return;
                for (int i = 0; i < batch.size(); i++) {
                    MessageObject item = batch.get(i);
                    item.memoFiltered = hidden[i] || albums.contains(item.getGroupId());
                }
                deliver.run();
            });
        });
    }

    private static boolean empty(JSONObject root, String key) {
        return root.optJSONArray(key) == null || root.optJSONArray(key).length() == 0;
    }
}
