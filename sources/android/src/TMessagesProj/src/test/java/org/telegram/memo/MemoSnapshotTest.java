package org.telegram.memo;
import org.telegram.tlgen.*;

import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC.*;
import org.telegram.tgnet.tl.TL_keyboard.*;

import java.util.Arrays;

public class MemoSnapshotTest {
    static byte[] encode(Message m) {
        SerializedData out = new SerializedData();
        m.serializeToStream(out);
        return out.toByteArray();
    }

    static TL_message message(String caption) {
        TL_message m = new TL_message();
        m.peer_id = new TLGen_Peer_peerUser();
        m.peer_id.user_id = 42;
        m.id = 7;
        m.message = caption;
        return m;
    }

    static void check(MessageMedia media) {
        TL_message m = message("🌱");
        m.flags = (1<<29)|(1<<11)|(1<<9)|(1<<7)|(1<<6)|(1<<3)|(1<<20)|(1<<17);
        m.from_rank = "Host";
        m.from_boosts_applied = 2;
        m.via_bot_id = 99;
        m.grouped_id = 88;
        m.media = media;
        m.reply_to = new TL_messageReplyHeader();
        m.reply_to.flags = 64;
        m.reply_to.quote_text = "quote";
        TL_messageEntityCustomEmoji emoji = new TL_messageEntityCustomEmoji();
        emoji.document_id = 71;
        emoji.length = 2;
        m.entities.add(emoji);
        TL_replyInlineMarkup keyboard = new TL_replyInlineMarkup();
        var row = new TL_keyboardInlineButtonRow();
        var button = new TL_keyboardInlineButton();
        button.text = "Test";
        var url = new TL_inlineButtonTypeUrl();
        url.url = "https://example.org";
        button.type = url;
        row.buttons.add(button);
        keyboard.rows.add(row);
        m.reply_markup = keyboard;
        m.reactions = new TLGen_MessageReactions_messageReactions();
        var count = new TL_reactionCount();
        var reaction = new TL_reactionEmoji();
        reaction.emoticon = "👍";
        count.reaction = reaction;
        count.count = 2;
        m.reactions.results.add(count);
        byte[] raw = encode(m);
        Message old = MemoSnapshot.decode(raw, 42);
        Message result = MemoSnapshot.decode(MemoSnapshot.pack(raw, encode(message("reply"))), 42);
        if (!Arrays.equals(raw, encode(old)) || !Arrays.equals(raw, encode(result))
                || !"reply".equals(result.replyMessage.message) || !"quote".equals(result.reply_to.quote_text)
                || !"Host".equals(result.from_rank) || result.from_boosts_applied != 2
                || result.via_bot_id != 99 || result.grouped_id != 88 || result.media.getClass() != media.getClass()
                || result.reactions.results.size() != 1 || result.entities.size() != 1 || result.reply_markup == null)
            throw new AssertionError(media.getClass());
    }

    static void document(String mime, DocumentAttribute attr) {
        var media = new TL_messageMediaDocument();
        media.flags = 1;
        media.spoiler = true;
        media.document = new TL_document();
        media.document.file_reference = new byte[0];
        media.document.mime_type = mime;
        media.document.attributes.add(attr);
        check(media);
    }

    public static void main(String[] args) {
        for (String mime : new String[]{"image/webp", "application/x-tgsticker", "video/webm"}) {
            var doc = new TL_document();
            doc.mime_type = mime;
            var file = new TL_documentAttributeFilename();
            file.file_name = mime.equals("video/webm") ? "sticker.webm" : "sticker.webp";
            doc.attributes.add(file);
            MemoSnapshot.restoreSticker(doc);
            document(mime, (TL_documentAttributeSticker) doc.attributes.get(1));
        }
        var audio = new TL_documentAttributeAudio();
        audio.flags = 7;
        audio.performer = "Test";
        audio.title = "Song";
        audio.waveform = new byte[]{3,5,8};
        document("audio/mpeg", audio);
        audio.voice = true;
        document("audio/ogg", audio);
        document("video/mp4", new TL_documentAttributeAnimated());
        var video = new TL_documentAttributeVideo();
        video.round_message = true;
        document("video/mp4", video);
        var dice = new TL_messageMediaDice();
        dice.emoticon = "🎲";
        check(dice);
        var geo = new TL_messageMediaGeo();
        geo.geo = new TLGen_GeoPoint_geoPoint();
        check(geo);
        var link = new TL_messageMediaWebPage();
        link.webpage = new TLGen_WebPage_webPage();
        link.webpage.flags = 12;
        link.webpage.url = link.webpage.display_url = "https://example.org";
        link.webpage.title = "Example";
        link.webpage.description = "Preview";
        check(link);
        var photo = new TL_messageMediaPhoto();
        photo.spoiler = true;
        photo.flags = 1;
        photo.photo = new TL_photoEmpty();
        check(photo);
        var contact = new TL_messageMediaContact();
        contact.first_name = contact.last_name = contact.phone_number = contact.vcard = "Test";
        check(contact);
        var poll = new TL_messageMediaPoll();
        poll.poll = new TLGen_Poll_poll();
        poll.poll.question = new TL_textWithEntities();
        poll.poll.question.text = "Tea?";
        poll.results = new TLGen_PollResults_pollResults();
        check(poll);
        System.out.println("PASS 13 TL media types, original bytes, rank, boosts, via bot, album, quote, reply, keyboard, reactions, emoji");
    }
}
