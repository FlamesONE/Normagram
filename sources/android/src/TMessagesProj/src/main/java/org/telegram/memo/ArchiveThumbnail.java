package org.telegram.memo;

import android.widget.LinearLayout;
import android.widget.TextView;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.BackupImageView;
import java.util.Locale;
import static org.telegram.messenger.AndroidUtilities.dp;

final class ArchiveThumbnail {
    static void bind(ArchiveQuery.Row row,TextView caption,LinearLayout line) {
        var key=row.key();
        var thumb=new BackupImageView(line.getContext());
        thumb.setRoundRadius(dp(8));
        thumb.setVisibility(android.view.View.GONE);
        var layout=new LinearLayout.LayoutParams(dp(42),dp(42));
        layout.rightMargin=dp(8);
        line.addView(thumb,layout);
        Utilities.globalQueue.postRunnable(()->{
            var page=Memo.page(key.account(),key.dialog(),0,key.id(),key.id());
            if (page.isEmpty()) return;
            try {
                var message=MemoSnapshot.decode(page.get(0).data(),key.account());
                var doc=MessageObject.getDocument(message);
                MemoSnapshot.restoreSticker(doc);
                if (doc!=null && MessageObject.isVoiceDocument(doc)) {
                    for (var attribute:doc.attributes) if (attribute instanceof TLRPC.TL_documentAttributeAudio) {
                        int seconds=(int)attribute.duration;
                        String duration=String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
                        AndroidUtilities.runOnUIThread(()->caption.setText(LocaleController.formatString(R.string.NormaVoiceDuration,duration)));
                        return;
                    }
                }
                boolean sticker=MessageObject.isStickerMessage(message) || MessageObject.isAnimatedStickerMessage(message);
                if (!sticker && MessageObject.getPhoto(message)==null) return;
                var bitmap=EditSheet.thumbnail(message,MemoMedia.file(key));
                AndroidUtilities.runOnUIThread(()->{
                    if (row.text().isEmpty()) caption.setText(LocaleController.getString(sticker?R.string.AttachSticker:R.string.NormaLogPhoto));
                    if (bitmap!=null) {thumb.setImageBitmap(bitmap);thumb.setVisibility(android.view.View.VISIBLE);}
                });
            } catch (RuntimeException e) {FileLog.e(e);}
        });
    }
}
