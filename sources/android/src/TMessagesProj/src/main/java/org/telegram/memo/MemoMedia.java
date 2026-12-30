package org.telegram.memo;

import android.text.TextUtils;
import android.util.Log;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DownloadController;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.StatsController;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

public final class MemoMedia {
    private record Download(int slot, MemoStore.Key key) {}

    static File file(MemoStore.Key key) {
        return file(Memo.directory(), key);
    }

    static File file(File root, MemoStore.Key key) {
        return new File(root, key.account() + "_" + key.dialog() + "_" + key.id() + ".media");
    }

    static void remove(MemoStore.Key key) {
        File file = file(key);
        if (file.exists() && !file.delete()) Log.w("Normagram", "Cannot remove attachment");
    }

    static String describe(TLRPC.Message message) {
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null) {
            String name = FileLoader.getDocumentFileName(doc);
            return doc.mime_type + (TextUtils.isEmpty(name) ? "" : " · " + name) + " · " + AndroidUtilities.formatFileSize(doc.size);
        }
        TLRPC.PhotoSize size = size(message);
        return size == null ? "" : "JPEG · " + AndroidUtilities.formatFileSize(size.size);
    }

    static TLRPC.PhotoSize size(TLRPC.Message message) {
        TLRPC.Photo photo = MessageObject.getPhoto(message);
        return photo == null ? null : FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true);
    }

    static boolean full() {
        int cap=Memo.settings().mediaLimitMb();
        return cap>0 && ApplicationLoader.applicationContext.getSharedPreferences("memo",0)
                .getInt("blocked_at",-1)==cap;
    }

    static void resetFull() {
        ApplicationLoader.applicationContext.getSharedPreferences("memo",0).edit().remove("blocked_at").apply();
    }

    static void markFull() {
        ApplicationLoader.applicationContext.getSharedPreferences("memo",0).edit()
                .putInt("blocked_at",Memo.settings().mediaLimitMb()).apply();
    }

    private static long fileLimit() {
        int mb = MemoPrefs.data().optInt(ApplicationLoader.getAutodownloadNetworkType() == StatsController.TYPE_WIFI ? "media_wifi_mb" : "media_mobile_mb");
        return mb <= 0 ? Long.MAX_VALUE : mb * 1048576L;
    }

    private static boolean accepts(int slot, long peer) {
        String category = "media_private";
        if (peer < 0) {
            var chat = org.telegram.messenger.MessagesController.getInstance(slot).getChat(-peer);
            if (chat == null) {
                for (String key : MemoBackup.CHAT_MEDIA) if (!MemoPrefs.data().optBoolean(key,true)) return false;
                return true;
            }
            category = (org.telegram.messenger.ChatObject.isPublic(chat) ? "media_public" : "media_private")
                    + (org.telegram.messenger.ChatObject.isChannel(chat) && !chat.megagroup ? "_channels" : "_groups");
        }
        return MemoPrefs.data().optBoolean(category,true);
    }

    // The server drops the file soon after the deletion, so Wi-Fi does not wait for the automatic download rules.
    static boolean fetches(int network, int allowed) { return network == StatsController.TYPE_WIFI || allowed == 1; }

    static void preserve(int slot, MemoStore.Key key, TLRPC.Message message, long limit) {
        if (file(key).exists() || !accepts(slot,key.dialog())) return;
        if (limit == 0) limit = Long.MAX_VALUE;
        FileLoader loader = FileLoader.getInstance(slot);
        File source = loader.getPathToMessage(message);
        if (!source.isFile() && !TextUtils.isEmpty(message.attachPath)) source = new File(message.attachPath);
        if (source.isFile()) {
            copy(key, source, limit);
            return;
        }
        if (!fetches(ApplicationLoader.getAutodownloadNetworkType(), DownloadController.getInstance(slot).canDownloadMedia(message))) return;
        Download parent = new Download(slot, key);
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null) {
            if (doc.size <= Math.min(limit,fileLimit())) loader.loadFile(doc, parent, FileLoader.PRIORITY_LOW, 1);
        } else {
            TLRPC.PhotoSize size = size(message);
            if (size == null || size.size > Math.min(limit,fileLimit())) return;
            ImageLocation image = ImageLocation.getForPhoto(size, MessageObject.getPhoto(message));
            if (image != null) loader.loadFile(image, parent, "jpg", FileLoader.PRIORITY_LOW, 1);
        }
    }

    public static void loaded(Object parent, File source) {
        if (!(parent instanceof Download d)) return;
        MessagesStorage.getInstance(d.slot).getStorageQueue().postRunnable(() -> {
            MemoStore.Key key = d.key;
            MemoSettings settings = Memo.settings();
            if (settings.saveMedia() && !Memo.page(key.account(), key.dialog(), 0, key.id(), key.id()).isEmpty()) {
                copy(key, source, settings.mediaLimitMb() * 1048576L);
            }
        });
    }

    private static String prefix(MemoStore.Key key) {
        return key.account()+"_"+key.dialog()+"_"+key.id()+"_edit_";
    }

    static File version(MemoStore.Key key,String attachment,boolean thumbnail) {
        return version(Memo.directory(),key,attachment,thumbnail);
    }

    static File version(File root,MemoStore.Key key,String attachment,boolean thumbnail) {
        if (!attachment.matches("[pd]-?[0-9]+")) throw new IllegalArgumentException("Invalid attachment");
        return new File(root,prefix(key)+attachment+(thumbnail?"_thumb":"")+".media");
    }

    static void removeVersions(MemoStore.Key key) {
        File[] files=Memo.directory().listFiles((folder,name)->name.startsWith(prefix(key)) && name.endsWith(".media"));
        if (files!=null) for (File file:files) if (!file.delete()) Log.w("Normagram","Cannot remove version file");
    }

    static String filename(TLRPC.Message message) {
        if (EditContent.attachment(message).isEmpty()) return "";
        String name=message.media.document==null ? "" : FileLoader.getDocumentFileName(message.media.document);
        if (TextUtils.isEmpty(name)) name=MessageObject.getFileName(message);
        if (TextUtils.isEmpty(name)) name=EditContent.attachment(message)+(message.media.photo==null ? ".bin" : ".jpg");
        return new File(name).getName();
    }

    static void version(int slot,MemoStore.Key key,TLRPC.Message message,long limit) {
        String attachment=EditContent.attachment(message);
        if (attachment.isEmpty() || !accepts(slot,key.dialog())) return;
        FileLoader loader=FileLoader.getInstance(slot);
        File source=loader.getPathToMessage(message);
        if (!source.isFile() && !TextUtils.isEmpty(message.attachPath)) source=new File(message.attachPath);
        if (source.isFile()) copy(version(key,attachment,false),source,limit);
        var sizes=message.media.document!=null ? message.media.document.thumbs : message.media.photo.sizes;
        if (sizes==null) return;
        File target=version(key,attachment,true);
        for (var size:sizes) {
            if (target.isFile()) break;
            if (size instanceof TLRPC.TL_photoStrippedSize || size instanceof TLRPC.TL_photoSizeEmpty) continue;
            File thumb=loader.getPathToAttach(size,true);
            if (!thumb.isFile()) thumb=loader.getPathToAttach(size);
            if (thumb.isFile() && thumb.length()<=512*1024 && !thumb.equals(source)) copy(target,thumb,limit);
        }
    }

    private static void copy(MemoStore.Key key, File source, long limit) {
        copy(file(key),source,limit);
    }

    private static synchronized void copy(File target, File source, long limit) {
        if (limit == 0) limit = Long.MAX_VALUE;
        if (target.exists() || source.length() == 0 || source.length() > fileLimit()) return;
        File[] files = target.getParentFile().listFiles((dir, name) -> (name.endsWith(".media") || name.endsWith(".once")));
        if (files == null) return;
        for (File f : files) limit -= f.length();
        if (source.length() > limit) {
            markFull();
            return;
        }
        File tmp = new File(target + ".part");
        try {
            try (FileInputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if ((limit -= n) < 0) throw new IOException("Media limit reached");
                    out.write(buffer, 0, n);
                }
            }
            if (!tmp.renameTo(target)) throw new IOException("Cannot commit media");
        } catch (IOException e) {
            Log.e("Normagram", "Cannot preserve attachment", e);
            if (tmp.exists() && !tmp.delete()) Log.w("Normagram", "Partial attachment left behind");
        }
    }
}
