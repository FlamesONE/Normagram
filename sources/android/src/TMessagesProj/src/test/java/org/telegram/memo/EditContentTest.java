package org.telegram.memo;
import org.telegram.tlgen.*;

import org.telegram.tgnet.TLRPC.*;

public class EditContentTest {
    private static TL_message photo(long id,String text,int date) {
        TL_message message=MemoSnapshotTest.message(text);
        message.flags |= 512;
        message.date=90;
        message.edit_date=date;
        if (date>0) message.flags |= 32768;
        message.media=new TL_messageMediaPhoto();
        message.media.flags=1;
        message.media.photo=new TL_photoEmpty();
        message.media.photo.id=id;
        return message;
    }

    public static void main(String[] args) {
        var first=photo(1,"",0);
        var second=photo(2,"",100);
        var third=photo(2,"New caption",101);
        if (!EditContent.changed(first,second) || !EditContent.changed(second,third) || EditContent.changed(third,third)
                || EditContent.changed(third,second)) throw new AssertionError();
        var next=photo(2,"New caption",102);
        next.reactions=new TLGen_MessageReactions_messageReactions();
        next.views=12;
        next.reply_markup=new TL_replyInlineMarkup();
        if (EditContent.changed(third,next)) throw new AssertionError();
        next.reactions=null;
        next.reply_markup=null;
        var bold=new TL_messageEntityBold();
        bold.length=3;
        next.entities.add(bold);
        next.flags |= 128;
        if (!EditContent.changed(third,next)) throw new AssertionError();
        var saved=MemoSnapshot.decode(EditContent.snapshot(next),42);
        if (!"p2".equals(EditContent.attachment(saved)) || !(saved.entities.get(0) instanceof TL_messageEntityBold))
            throw new AssertionError();
        third.media=new TL_messageMediaWebPage();
        next.media=null;
        next.entities.clear();
        if (EditContent.changed(third,next)) throw new AssertionError();
        System.out.println("PASS photo swap without caption, consecutive edits, caption, replay, stale edit, formatting TL roundtrip, reactions/views/buttons/link ignored");
    }
}
