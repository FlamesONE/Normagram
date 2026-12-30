package org.telegram.memo;

import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import java.util.Arrays;
import java.util.Objects;

final class EditContent {
    static String attachment(TLRPC.Message m) {
        if (m.media instanceof TLRPC.TL_messageMediaPhoto && m.media.photo!=null) return "p"+m.media.photo.id;
        if (m.media instanceof TLRPC.TL_messageMediaDocument && m.media.document!=null) return "d"+m.media.document.id;
        return "";
    }

    static byte[] entities(TLRPC.Message m) {
        SerializedData data = new SerializedData();
        try {
            if (m.entities!=null) for (var entity:m.entities) entity.serializeToStream(data);
            return data.toByteArray();
        } finally { data.cleanup(); }
    }

    static boolean changed(TLRPC.Message before,TLRPC.Message after) {
        return after.edit_date>0 && after.edit_date>=before.edit_date && (!Objects.equals(before.message,after.message)
                || !attachment(before).equals(attachment(after)) || !Arrays.equals(entities(before),entities(after)));
    }

    static byte[] snapshot(TLRPC.Message message) {
        SerializedData data = new SerializedData();
        try {
            message.serializeToStream(data);
            return data.toByteArray();
        } finally { data.cleanup(); }
    }

    static void previous(TLRPC.Message message,byte[] bytes) {
        SerializedData data=new SerializedData(bytes);
        try {
            message.media=TLRPC.MessageMedia.TLdeserialize(data,data.readInt32(true),true);
            message.message=data.readString(true);
            message.attachPath=data.readString(true);
            int count=data.readInt32(true);
            message.entities=new java.util.ArrayList<>();
            for (int i=0;i<count;i++) message.entities.add(TLRPC.MessageEntity.TLdeserialize(data,data.readInt32(true),true));
            message.flags |= 512;
            if (count>0) message.flags |= 128;
            else message.flags &= ~128;
        } finally { data.cleanup(); }
    }

    private EditContent() {}
}
