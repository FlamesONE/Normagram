package org.telegram.memo;
import org.telegram.tlgen.*;

import android.util.Log;
import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

public final class MemoHistory {
    private final int slot, anchor, type, count, date;
    private final long dialog, owner;
    private final MessagesStorage storage;
    private int ceiling;

    public MemoHistory(int slot, long dialog, int anchor, int type, int count, int date) {
        this.slot = slot;
        this.dialog = dialog;
        this.anchor = anchor;
        this.type = type;
        this.count = count;
        this.date = date;
        owner = Memo.account(slot);
        storage = MessagesStorage.getInstance(slot);
        storage.getStorageQueue().postRunnable(() -> {
            try {
                Integer max = storage.getDatabase().executeInt("SELECT MAX(mid) FROM messages_v2 WHERE uid=" + dialog);
                ceiling = max == null ? 0 : max;
            } catch (Exception e) {
                Log.e("Normagram", "Cannot bound history request", e);
            }
        });
    }

    public void received(TLGen_messages_Messages response) {
        if (response instanceof TLGen_messages_Messages_messagesNotModified || date != 0) return;
        Set<Integer> ids = new HashSet<>();
        for (TLRPC.Message m : response.messages) {
            if (m.id > 0 && !(m instanceof TLRPC.TL_messageEmpty)) ids.add(m.id);
        }
        int received = Memo.now(slot);
        boolean end = response.messages.size() < count;
        storage.getStorageQueue().postRunnable(() -> {
            if (owner != Memo.account(slot) || ceiling <= 0) return;
            Bounds bounds = bounds(ids, anchor, type, end);
            int high = Math.min(bounds.high, ceiling);
            if (high < bounds.low) return;
            SQLiteCursor cursor = null;
            ArrayList<Integer> missing = new ArrayList<>();
            try {
                cursor = storage.getDatabase().queryFinalized("SELECT mid FROM messages_v2 WHERE uid=" + dialog +
                        " AND mid BETWEEN " + bounds.low + " AND " + high + " AND send_state=0");
                while (cursor.next()) {
                    int id = cursor.intValue(0);
                    if (!ids.contains(id)) missing.add(id);
                }
            } catch (Exception e) {
                Log.e("Normagram", "Cannot compare history", e);
                return;
            } finally {
                if (cursor != null) cursor.dispose();
            }
            if (!missing.isEmpty() && Memo.settings().saveDeleted()) {
                Memo.capture(slot,dialog,missing,false,DeletionEvent.difference(received,0));
                storage.markMessagesAsDeleted(dialog, missing, false, false, 0, 0);
            }
        });
    }

    record Bounds(int low, int high) {}

    static Bounds bounds(Set<Integer> ids, int anchor, int type, boolean end) {
        int low = Integer.MAX_VALUE, high = 0;
        for (int id : ids) {
            if (id <= 0) continue;
            low = Math.min(low, id);
            high = Math.max(high, id);
        }
        if (high == 0 && !end) return new Bounds(1, 0);
        if (type == MessagesController.LOAD_BACKWARD || type == MessagesController.LOAD_FROM_UNREAD && anchor == 0) {
            if (end) low = 1;
            high = anchor > 0 ? anchor - 1 : Integer.MAX_VALUE;
        } else if (type == MessagesController.LOAD_FORWARD) {
            low = anchor + 1;
            if (end) high = Integer.MAX_VALUE;
        }
        return new Bounds(low, high);
    }

    public static void emptyMessages(int slot, long dialog, ArrayList<TLRPC.Message> messages) {
        ArrayList<Integer> ids = new ArrayList<>();
        messages.removeIf(m -> {
            if (!(m instanceof TLRPC.TL_messageEmpty)) return false;
            ids.add(m.id);
            return true;
        });
        if (!ids.isEmpty()) Memo.queued(slot, dialog, ids, false,true);
    }
}
