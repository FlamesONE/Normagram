package org.telegram.memo;
import org.telegram.tlgen.*;

import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.TranslateAlert2;

import java.util.*;

import static org.telegram.messenger.LocaleController.getString;

/** Translates one message in its own bubble without turning on translation of the whole chat. */
public final class InlineTranslate {
    private record Shown(String source, TLRPC.TL_textWithEntities text) {}
    private static final Map<String, Shown> shown = new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Shown> eldest) { return size() > 200; }
    };
    private static final Set<String> pending = new HashSet<>();

    private static String key(MessageObject obj) {
        return Memo.account(obj.currentAccount) + "/" + obj.getDialogId() + "/" + obj.getId();
    }

    /** The translation to show, or null for the original. */
    public static TLRPC.TL_textWithEntities text(MessageObject obj) {
        if (obj.messageOwner == null || obj.getId() == 0) return null;
        synchronized (shown) {
            if (shown.isEmpty()) return null;
            var entry = shown.get(key(obj));
            return entry == null || !entry.source.equals(obj.messageOwner.message) ? null : entry.text;
        }
    }

    static void toggle(ChatActivity host, MessageObject obj) {
        if (text(obj) != null) {
            synchronized (shown) { shown.remove(key(obj)); }
            show(obj);
            return;
        }
        if (ChatLock.local().getBoolean("translate_ok", false)) { request(host, obj); return; }
        host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaToolTranslate))
                .setMessage(getString(R.string.NormaTranslateAsk)).setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Continue), (d, i) -> {
                    ChatLock.local().edit().putBoolean("translate_ok", true).apply();
                    request(host, obj);
                }).create());
    }

    private static void request(ChatActivity host, MessageObject obj) {
        int slot = obj.currentAccount;
        String key = key(obj), source = obj.messageOwner.message;
        if (!pending.add(key)) return;
        var req = new TLMethod_messages_translateText();
        if (obj.memoDeleted) {
            var text = new TLRPC.TL_textWithEntities();
            text.text = source;
            text.entities = obj.messageOwner.entities;
            req.flags |= 2;
            req.text.add(text);
        } else {
            req.flags |= 1;
            req.peer = MessagesController.getInstance(slot).getInputPeer(obj.getDialogId());
            req.id.add(obj.getId());
        }
        req.to_lang = TranslateController.normalizeLanguage(TranslateAlert2.getToLanguage());
        ConnectionsManager.getInstance(slot).sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
            pending.remove(key);
            var text = res instanceof TLGen_messages_TranslatedText result && !result.result.isEmpty() ? TranslateAlert2.preprocess(null, result.result.get(0)) : null;
            boolean visible = host.getParentActivity() != null;
            if (text == null || text.text == null || text.text.isEmpty()) {
                if (visible) BulletinFactory.of(host).createErrorBulletin(getString(R.string.TranslationFailedAlert2)).show();
                return;
            }
            if (text.text.equals(source)) {
                if (visible) BulletinFactory.of(host).createErrorBulletin(getString(R.string.NormaSameLanguage)).show();
                return;
            }
            synchronized (shown) { shown.put(key, new Shown(source, text)); }
            if (key.equals(key(obj))) show(obj);
        }));
    }

    private static void show(MessageObject obj) {
        NotificationCenter.getInstance(obj.currentAccount).postNotificationName(NotificationCenter.messageTranslated, obj);
    }
}
