package org.telegram.memo;
import org.telegram.tlgen.*;

import android.graphics.*;
import android.text.TextUtils;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;

/** Converts archived messages to and from the records Normagram keeps on macOS. */
final class MacFormat {
    interface Peers {
        boolean channel(long dialog);
        String name(long owner,long dialog);
        /** The chat forbids copying now, or nothing is known about it. */
        boolean restricted(long owner,long dialog);
    }

    private static final long CHAT=1L<<48,CHANNEL=2L<<48,MASK=CHAT-1;

    static long peer(long dialog,Peers peers) {
        return dialog>=0?dialog:-dialog|(peers.channel(dialog)?CHANNEL:CHAT);
    }

    static long peer(TLGen_Peer p) {
        return p==null?0:p.channel_id!=0?p.channel_id|CHANNEL:p.chat_id!=0?p.chat_id|CHAT:p.user_id;
    }

    static long dialog(long peer) {
        long bare=peer&MASK;
        return (peer&~MASK)==0?bare:(peer&~MASK)==CHAT || (peer&~MASK)==CHANNEL?-bare:0;
    }

    static TLGen_Peer tl(long peer) {
        long bare=peer&MASK;
        if (dialog(peer)==0) return null;
        TLGen_Peer p=(peer&~MASK)==CHANNEL?new TLGen_Peer_peerChannel():(peer&~MASK)==CHAT?new TLGen_Peer_peerChat():new TLGen_Peer_peerUser();
        if (p instanceof TLGen_Peer_peerChannel) p.channel_id=bare;
        else if (p instanceof TLGen_Peer_peerChat) p.chat_id=bare;
        else p.user_id=bare;
        return p;
    }

    private static int type(TLRPC.MessageEntity e) {
        if (e instanceof TLRPC.TL_messageEntityUrl) return 1;
        if (e instanceof TLRPC.TL_messageEntityTextUrl) return 2;
        if (e instanceof TLRPC.TL_messageEntityEmail) return 3;
        if (e instanceof TLRPC.TL_messageEntityHashtag) return 4;
        if (e instanceof TLRPC.TL_messageEntityCashtag) return 5;
        if (e instanceof TLRPC.TL_messageEntityMention) return 6;
        if (e instanceof TLRPC.TL_messageEntityMentionName) return 7;
        if (e instanceof TLRPC.TL_messageEntityCustomEmoji) return 8;
        if (e instanceof TLRPC.TL_messageEntityBotCommand) return 9;
        if (e instanceof TLRPC.TL_messageEntityPhone) return 12;
        if (e instanceof TLRPC.TL_messageEntityBankCard) return 13;
        if (e instanceof TLRPC.TL_messageEntityBold) return 15;
        if (e instanceof TLRPC.TL_messageEntityItalic) return 17;
        if (e instanceof TLRPC.TL_messageEntityUnderline) return 18;
        if (e instanceof TLRPC.TL_messageEntityStrike) return 19;
        if (e instanceof TLRPC.TL_messageEntityCode) return 20;
        if (e instanceof TLRPC.TL_messageEntityPre) return 21;
        if (e instanceof TLRPC.TL_messageEntityBlockquote) return 22;
        if (e instanceof TLRPC.TL_messageEntitySpoiler) return 23;
        return 0;
    }

    private static TLRPC.MessageEntity entity(int type,String data) {
        TLRPC.MessageEntity e=switch (type) {
            case 1 -> new TLRPC.TL_messageEntityUrl();
            case 2 -> new TLRPC.TL_messageEntityTextUrl();
            case 3 -> new TLRPC.TL_messageEntityEmail();
            case 4 -> new TLRPC.TL_messageEntityHashtag();
            case 5 -> new TLRPC.TL_messageEntityCashtag();
            case 6 -> new TLRPC.TL_messageEntityMention();
            case 7 -> new TLRPC.TL_messageEntityMentionName();
            case 8 -> new TLRPC.TL_messageEntityCustomEmoji();
            case 9 -> new TLRPC.TL_messageEntityBotCommand();
            case 12 -> new TLRPC.TL_messageEntityPhone();
            case 13 -> new TLRPC.TL_messageEntityBankCard();
            case 15,16 -> new TLRPC.TL_messageEntityBold();
            case 17 -> new TLRPC.TL_messageEntityItalic();
            case 18 -> new TLRPC.TL_messageEntityUnderline();
            case 19 -> new TLRPC.TL_messageEntityStrike();
            case 20 -> new TLRPC.TL_messageEntityCode();
            case 21 -> new TLRPC.TL_messageEntityPre();
            case 22 -> new TLRPC.TL_messageEntityBlockquote();
            case 23 -> new TLRPC.TL_messageEntitySpoiler();
            default -> null;
        };
        if (e==null) return null;
        e.url=type==2?data:"";
        e.language=type==21?data:"";
        if (e instanceof TLRPC.TL_messageEntityMentionName mention) mention.user_id=number(data.split("\\.")[0]);
        if (e instanceof TLRPC.TL_messageEntityCustomEmoji emoji) emoji.document_id=number(data);
        return e;
    }

    static long number(String text) {
        try {return Long.parseLong(text);}
        catch (NumberFormatException e) {return 0;}
    }

    private static byte[] jpeg(TLRPC.Message m,File thumb) {
        if (thumb!=null && thumb.isFile() && thumb.length()<=65536) {
            byte[] bytes=new byte[(int)thumb.length()];
            try (var in=new FileInputStream(thumb)) {if (Crypt.fill(in,bytes,0)==bytes.length) return bytes;}
            catch (IOException e) {FileLog.e(e);}
        }
        var photo=MessageObject.getPhoto(m);
        var doc=MessageObject.getDocument(m);
        var sizes=photo!=null?photo.sizes:doc!=null?doc.thumbs:null;
        if (sizes==null) return null;
        for (var size:sizes) if (size instanceof TLRPC.TL_photoCachedSize && size.bytes!=null) return size.bytes;
        for (var size:sizes) if (size instanceof TLRPC.TL_photoStrippedSize && size.bytes!=null && size.bytes.length>3) {
            Bitmap bitmap=ImageLoader.getStrippedPhotoBitmap(size.bytes,null);
            if (bitmap==null) return null;
            var out=new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG,75,out);
            bitmap.recycle();
            return out.toByteArray();
        }
        return null;
    }

    static JSONObject encode(TLRPC.Message m,int slot,long owner,Peers peers,File thumb) throws JSONException {
        long from=m.from_id!=null?peer(m.from_id):m.out?owner:peer(m.peer_id);
        var entities=new JSONArray();
        if (m.entities!=null) for (var e:m.entities) {
            int type=type(e);
            if (type==0) continue;
            String data=type==7?((TLRPC.TL_messageEntityMentionName)e).user_id+".0:"+owner:type==8?""+((TLRPC.TL_messageEntityCustomEmoji)e).document_id:
                    type==2?e.url:type==21?e.language:"";
            entities.put(new JSONArray().put(type).put(e.offset).put(e.length).put(data==null?"":data));
        }
        var o=new JSONObject().put("text",m.message==null?"":m.message).put("run","android").put("chatName",peers.name(owner,dialog(peer(m.peer_id))))
                .put("service",m.action!=null).put("entities",entities).put("author",""+from).put("name",peers.name(owner,dialog(from)))
                .put("out",m.out).put("bot",false).put("expires",m.ttl_period>0?m.date+m.ttl_period:0).put("timed",false).put("album",""+m.grouped_id)
                .put("post",m.post).put("boosts",m.from_boosts_applied);
        if (m.noforwards) o.put("protected",true);
        if (m.from_rank!=null) o.put("rank",m.from_rank);
        if (m.via_bot_id!=0) o.put("viaBotId",""+m.via_bot_id).put("viaBotName",m.via_bot_name==null?"":m.via_bot_name);
        if (!TextUtils.isEmpty(m.post_author)) o.put("postAuthor",m.post_author);
        if (m.views>0) o.put("views",m.views);
        if (m.edit_date>0) o.put("edited",m.edit_date);
        reply(o,m,owner,peers);
        if (m.fwd_from!=null) {
            var f=m.fwd_from;
            o.put("forwardDate",f.date).put("forwardId",f.channel_post).put("signature",f.post_author==null?"":f.post_author);
            if (f.from_id!=null) o.put("forwardPeer",""+peer(f.from_id)).put("forwardName",peers.name(owner,dialog(peer(f.from_id))));
            else o.put("forwardName",f.from_name==null?"":f.from_name);
        }
        var reactions=new JSONArray();
        if (m.reactions!=null) for (var r:m.reactions.results)
            reactions.put(new JSONObject().put("emoji",r.reaction instanceof TLRPC.TL_reactionEmoji e?e.emoticon:r.reaction instanceof TLRPC.TL_reactionPaid?"⭐":"")
                    .put("customId",r.reaction instanceof TLRPC.TL_reactionCustomEmoji c?""+c.document_id:"0").put("count",r.count));
        o.put("reactions",reactions);
        if (m.reply_markup instanceof TLRPC.TL_replyInlineMarkup markup) {
            var buttons=new JSONArray();
            for (var row:markup.rows) {
                var line=new ArrayList<String>();
                for (var button:row.buttons) line.add(button.text);
                buttons.put(TextUtils.join("   ·   ",line));
            }
            o.put("buttons",buttons);
        }
        media(o,m,slot,thumb);
        return o;
    }

    private static void reply(JSONObject o,TLRPC.Message m,long owner,Peers peers) throws JSONException {
        var r=m.reply_to;
        o.put("topic",r!=null && r.forum_topic?r.reply_to_top_id!=0?r.reply_to_top_id:r.reply_to_msg_id:0).put("reply",r==null?0:r.reply_to_msg_id);
        if (r==null) return;
        o.put("replyPeer",""+peer(r.reply_to_peer_id!=null?r.reply_to_peer_id:m.peer_id)).put("quote",r.quote_text==null?"":r.quote_text);
        if (m.replyMessage==null) return;
        long from=m.replyMessage.from_id!=null?peer(m.replyMessage.from_id):peer(m.replyMessage.peer_id);
        String text=m.replyMessage.message==null?"":m.replyMessage.message;
        o.put("replyName",peers.name(owner,dialog(from))).put("replyText",text.substring(0,Math.min(256,text.length())));
    }

    private static void media(JSONObject o,TLRPC.Message m,int slot,File thumb) throws JSONException {
        var photo=MessageObject.getPhoto(m);
        var doc=MessageObject.getDocument(m);
        boolean page=m.media instanceof TLRPC.TL_messageMediaWebPage;
        if (m.action!=null || m.media!=null && !(m.media instanceof TLRPC.TL_messageMediaEmpty)) {
            try {
                CharSequence text=new MessageObject(slot,m,false,false).messageText;
                if (text!=null && m.action!=null) o.put("text",text.toString()).put("entities",new JSONArray());
                else if (text!=null) o.put("kind",text.toString());
            } catch (RuntimeException e) {FileLog.e(e);}
        }
        if (page && m.media.webpage!=null) o.put("preview",TextUtils.join("\n",present(m.media.webpage.site_name,m.media.webpage.title,m.media.webpage.description)));
        else if (m.media instanceof TLRPC.TL_messageMediaPoll poll) {
            var lines=new ArrayList<String>(List.of(poll.poll.question.text));
            for (var answer:poll.poll.answers) lines.add("• "+answer.text.text);
            o.put("preview",TextUtils.join("\n",lines));
        } else if (m.media instanceof TLRPC.TL_messageMediaContact c)
            o.put("preview",TextUtils.join("\n",present((c.first_name+" "+c.last_name).trim(),c.phone_number)));
        else if (m.media instanceof TLRPC.TL_messageMediaDice dice) o.put("preview",dice.emoticon+" "+dice.value);
        else if (m.media!=null && m.media.geo!=null) o.put("preview",String.format(Locale.ROOT,"%.6f, %.6f",m.media.geo.lat,m.media.geo._long));
        if (page || m.action!=null || photo==null && doc==null) return;
        o.put("spoiler",m.media.spoiler);
        byte[] image=jpeg(m,thumb);
        if (image!=null) o.put("thumbnail",Base64.encodeToString(image,Base64.NO_WRAP));
        if (doc==null) {
            var size=MemoMedia.size(m);
            o.put("mediaId",""+photo.id).put("photo",true).put("filename","photo.jpg").put("bytes",""+(size==null?0:size.size));
            if (size!=null) o.put("width",size.w).put("height",size.h);
            return;
        }
        boolean voice=MessageObject.isVoiceDocument(doc),round=MessageObject.isRoundVideoDocument(doc),sticker=false,animated=false;
        double duration=0;
        for (var a:doc.attributes) {
            if (a.duration>0) duration=a.duration;
            if (a.w>0 && a.h>0) o.put("width",a.w).put("height",a.h);
            animated|=a instanceof TLRPC.TL_documentAttributeAnimated;
            if (a instanceof TLRPC.TL_documentAttributeSticker) {
                sticker=true;
                o.put("stickerEmoji",a.alt==null?"":a.alt).put("stickerSetId",""+(a.stickerset==null?0:a.stickerset.id))
                        .put("stickerSetHash",""+(a.stickerset==null?0:a.stickerset.access_hash)).put("stickerSetName",a.stickerset==null || a.stickerset.short_name==null?"":a.stickerset.short_name);
            }
            if (a instanceof TLRPC.TL_documentAttributeAudio && !a.voice)
                o.put("audio",true).put("title",a.title==null?"":a.title).put("performer",a.performer==null?"":a.performer);
            if (a.voice && a.waveform!=null) o.put("waveform",Base64.encodeToString(a.waveform,Base64.NO_WRAP));
        }
        String name=FileLoader.getDocumentFileName(doc);
        o.put("mediaId",""+doc.id).put("sticker",sticker).put("animated",animated && !round).put("filename",name==null?"":name)
                .put("bytes",""+doc.size).put("mime",doc.mime_type==null?"":doc.mime_type).put("voice",voice).put("round",round)
                .put("video",round || MessageObject.isVideoDocument(doc)).put("duration",duration*1000);
    }

    private static List<String> present(String... parts) {
        var list=new ArrayList<String>();
        for (String part:parts) if (!TextUtils.isEmpty(part)) list.add(part);
        return list;
    }

    static TLRPC.Message decode(JSONObject o,long owner,long peer,int id,int date) {
        var m=new TLRPC.TL_message();
        m.id=id;
        m.date=date;
        m.message=o.optString("text");
        m.peer_id=tl(peer);
        m.from_id=tl(number(o.optString("author")));
        if (m.from_id!=null) m.flags|=256;
        m.out=o.optBoolean("out");
        m.post=o.optBoolean("post");
        m.noforwards=o.optBoolean("protected");
        m.grouped_id=number(o.optString("album"));
        if (m.grouped_id!=0) m.flags|=131072;
        m.edit_date=o.optInt("edited");
        if (m.edit_date>0) m.flags|=32768;
        m.post_author=o.optString("postAuthor");
        if (!m.post_author.isEmpty()) m.flags|=65536;
        m.views=o.optInt("views");
        if (m.views>0) m.flags|=1024;
        if (!o.optString("rank").isEmpty()) {m.from_rank=o.optString("rank");m.flags2|=4096;}
        if (o.optInt("boosts")>0) {m.from_boosts_applied=o.optInt("boosts");m.flags|=1<<29;}
        m.via_bot_id=number(o.optString("viaBotId"));
        if (m.via_bot_id!=0) m.flags|=2048;
        var entities=o.optJSONArray("entities");
        for (int i=0;entities!=null && i<entities.length();i++) {
            var e=entities.optJSONArray(i);
            if (e==null || e.length()!=4) continue;
            var entity=entity(e.optInt(0),e.optString(3));
            if (entity==null) continue;
            entity.offset=e.optInt(1);
            entity.length=e.optInt(2);
            if (entity.offset<0 || entity.length<=0 || entity.offset>m.message.length()-entity.length) continue;
            m.entities.add(entity);
            m.flags|=128;
        }
        reply(m,o,peer);
        forward(m,o);
        reactions(m,o);
        restoreMedia(m,o);
        String preview=o.optString("preview");
        if (!preview.isEmpty() && !m.message.contains(preview)) m.message=m.message.isEmpty()?preview:m.message+"\n\n"+preview;
        if (m.message.isEmpty() && m.media==null) m.message=o.optString("kind");
        return m;
    }

    private static void reply(TLRPC.Message m,JSONObject o,long peer) {
        int reply=o.optInt("reply"),topic=o.optInt("topic");
        if (reply<=0 && topic<=0) return;
        var r=new TLRPC.TL_messageReplyHeader();
        r.reply_to_msg_id=reply>0?reply:topic;
        r.flags|=16;
        r.forum_topic=topic>0;
        if (topic>0 && topic!=r.reply_to_msg_id) {r.reply_to_top_id=topic;r.flags|=2;}
        long other=number(o.optString("replyPeer"));
        if (other!=0 && other!=peer && dialog(other)!=0) {r.reply_to_peer_id=tl(other);r.flags|=1;}
        String quote=o.optString("quote");
        if (!quote.isEmpty()) {r.quote=true;r.quote_text=quote;r.flags|=64;}
        m.reply_to=r;
        m.flags|=8;
        String text=o.optString("replyText");
        if (reply<=0 || text.isEmpty()) return;
        var target=new TLRPC.TL_message();
        target.id=reply;
        target.message=text;
        target.peer_id=tl(other!=0 && dialog(other)!=0?other:peer);
        target.from_id=target.peer_id;
        target.flags|=256;
        m.replyMessage=target;
    }

    private static void forward(TLRPC.Message m,JSONObject o) {
        if (!o.has("forwardDate")) return;
        var f=new TLGen_MessageFwdHeader_messageFwdHeader();
        f.date=o.optInt("forwardDate");
        f.from_id=tl(number(o.optString("forwardPeer")));
        if (f.from_id!=null) f.flags|=1;
        else {f.from_name=o.optString("forwardName");f.flags|=32;}
        f.channel_post=o.optInt("forwardId");
        if (f.channel_post>0) f.flags|=4;
        f.post_author=o.optString("signature");
        if (!f.post_author.isEmpty()) f.flags|=8;
        m.fwd_from=f;
        m.flags|=4;
    }

    private static void reactions(TLRPC.Message m,JSONObject o) {
        var list=o.optJSONArray("reactions");
        if (list==null || list.length()==0) return;
        m.reactions=new TLGen_MessageReactions_messageReactions();
        for (int i=0;i<list.length();i++) {
            var r=list.optJSONObject(i);
            if (r==null || r.optInt("count")<=0) continue;
            var count=new TLRPC.TL_reactionCount();
            count.count=r.optInt("count");
            long custom=number(r.optString("customId"));
            if (custom!=0) {var c=new TLRPC.TL_reactionCustomEmoji();c.document_id=custom;count.reaction=c;}
            else {var e=new TLRPC.TL_reactionEmoji();e.emoticon=r.optString("emoji");count.reaction=e;}
            m.reactions.results.add(count);
        }
        m.flags|=1<<20;
    }

    private static void restoreMedia(TLRPC.Message m,JSONObject o) {
        long id=number(o.optString("mediaId"));
        if (id==0 && !o.has("bytes") || o.optBoolean("timed")) return;
        int w=o.optInt("width"),h=o.optInt("height");
        TLRPC.TL_photoCachedSize thumb=null;
        byte[] image={};
        try {image=Base64.decode(o.optString("thumbnail"),Base64.DEFAULT);} catch (IllegalArgumentException ignored) {}
        if (image.length>0) {
            var bounds=new BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(image,0,image.length,bounds);
            if (bounds.outWidth>0 && bounds.outHeight>0) {
                thumb=new TLRPC.TL_photoCachedSize();
                thumb.type="s";
                thumb.w=bounds.outWidth;
                thumb.h=bounds.outHeight;
                thumb.bytes=image;
                if (w<=0 || h<=0) {
                    int scale=Math.max(1,1280/Math.max(thumb.w,thumb.h));
                    w=thumb.w*scale;
                    h=thumb.h*scale;
                }
            }
        }
        if (w<=0 || h<=0) w=h=800;
        long bytes=number(o.optString("bytes"));
        if (o.optBoolean("photo")) {
            var photo=new TLRPC.TL_photo();
            photo.id=id;
            photo.file_reference=new byte[0];
            photo.date=m.date;
            if (thumb!=null) photo.sizes.add(thumb);
            var size=new TLRPC.TL_photoSize();
            size.type="x";
            size.w=w;
            size.h=h;
            size.size=(int)Math.min(bytes,Integer.MAX_VALUE);
            photo.sizes.add(size);
            m.media=new TLRPC.TL_messageMediaPhoto();
            m.media.photo=photo;
        } else {
            m.media=new TLRPC.TL_messageMediaDocument();
            m.media.document=document(o,id,bytes,w,h,thumb,m.date);
        }
        m.media.spoiler=o.optBoolean("spoiler");
        m.media.flags|=1;
        m.flags|=512;
    }

    private static TLRPC.Document document(JSONObject o,long id,long bytes,int w,int h,TLRPC.PhotoSize thumb,int date) {
        var doc=new TLRPC.TL_document();
        doc.id=id;
        doc.date=date;
        doc.size=bytes;
        doc.file_reference=new byte[0];
        doc.mime_type=o.optString("mime","application/octet-stream");
        if (thumb!=null) {doc.thumbs.add(thumb);doc.flags|=1;}
        double seconds=o.optDouble("duration",0)/1000;
        if (o.optBoolean("voice") || o.optBoolean("audio")) {
            var a=new TLRPC.TL_documentAttributeAudio();
            a.voice=o.optBoolean("voice");
            a.duration=seconds;
            if (!a.voice) {
                a.title=o.optString("title");
                a.performer=o.optString("performer");
                a.flags|=3;
            }
            try {
                byte[] wave=Base64.decode(o.optString("waveform"),Base64.DEFAULT);
                if (wave.length>0) {a.waveform=wave;a.flags|=4;}
            } catch (IllegalArgumentException ignored) {}
            doc.attributes.add(a);
        } else if (o.optBoolean("video") || o.optBoolean("round") || o.optBoolean("animated")) {
            var a=new TLRPC.TL_documentAttributeVideo();
            a.round_message=o.optBoolean("round");
            a.supports_streaming=true;
            a.duration=seconds;
            a.w=w;
            a.h=h;
            doc.attributes.add(a);
        } else if (o.has("width")) {
            var a=new TLRPC.TL_documentAttributeImageSize();
            a.w=w;
            a.h=h;
            doc.attributes.add(a);
        }
        if (o.optBoolean("sticker")) {
            var a=new TLRPC.TL_documentAttributeSticker();
            a.alt=o.optString("stickerEmoji");
            long set=number(o.optString("stickerSetId"));
            if (set==0) a.stickerset=new TLGen_InputStickerSet_inputStickerSetEmpty();
            else {
                a.stickerset=new TLGen_InputStickerSet_inputStickerSetID();
                a.stickerset.id=set;
                a.stickerset.access_hash=number(o.optString("stickerSetHash"));
            }
            doc.attributes.add(a);
        }
        if (o.optBoolean("animated")) doc.attributes.add(new TLRPC.TL_documentAttributeAnimated());
        if (!o.optString("filename").isEmpty()) {
            var a=new TLRPC.TL_documentAttributeFilename();
            a.file_name=new File(o.optString("filename")).getName();
            doc.attributes.add(a);
        }
        return doc;
    }

    /** Files on macOS are named by a random token. Deriving it keeps repeated transfers identical. */
    static String token(MemoStore.Key key,String attachment) {
        return UUID.nameUUIDFromBytes((key.account()+"/"+key.dialog()+"/"+key.id()+"/"+attachment).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
