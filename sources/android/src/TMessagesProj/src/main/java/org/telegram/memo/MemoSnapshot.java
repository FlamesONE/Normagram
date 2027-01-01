package org.telegram.memo;
import org.telegram.tlgen.*;

import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.nio.ByteBuffer;

final class MemoSnapshot {
    private static final int WITH_REPLY = 0x4e524d31;

    static byte[] pack(byte[] message, byte[] reply) {
        if (reply == null || reply.length == 0) return message;
        return ByteBuffer.allocate(8 + message.length + reply.length).putInt(WITH_REPLY)
                .putInt(message.length).put(message).put(reply).array();
    }

    static TLRPC.Message decode(byte[] bytes, long owner) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        if (buffer.getInt() != WITH_REPLY) return parse(bytes, owner);
        int size = buffer.getInt();
        if (size < 4 || size > buffer.remaining()) throw new IllegalArgumentException("Invalid message size");
        byte[] body = new byte[size];
        buffer.get(body);
        TLRPC.Message message = parse(body, owner);
        byte[] reply = new byte[buffer.remaining()];
        buffer.get(reply);
        try {
            message.replyMessage = parse(reply, owner);
        } catch (RuntimeException e) {
            org.telegram.messenger.FileLog.e(e);
        }
        return message;
    }

    private static TLRPC.Message parse(byte[] bytes, long owner) {
        SerializedData stream = new SerializedData(bytes);
        try {
            TLRPC.Message message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(true), true);
            message.readAttachPath(stream, owner);
            return message;
        } finally {
            stream.cleanup();
        }
    }

    static void restoreSticker(TLRPC.Document doc) {
        if (doc == null) return;
        String name = null;
        for (var attr : doc.attributes) {
            if (attr instanceof TLRPC.TL_documentAttributeSticker || attr instanceof TLRPC.TL_documentAttributeCustomEmoji) return;
            if (attr instanceof TLRPC.TL_documentAttributeFilename) name = attr.file_name;
        }
        if ("application/x-tgsticker".equals(doc.mime_type)
                || "image/webp".equals(doc.mime_type) && "sticker.webp".equalsIgnoreCase(name)
                || "video/webm".equals(doc.mime_type) && "sticker.webm".equalsIgnoreCase(name)) {
            var sticker = new TLRPC.TL_documentAttributeSticker();
            sticker.alt = "";
            sticker.stickerset = new TLGen_InputStickerSet_inputStickerSetEmpty();
            doc.attributes.add(sticker);
        }
    }
}
