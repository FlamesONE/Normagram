package org.telegram.memo;
import org.telegram.tlgen.*;

import android.util.Base64;
import org.json.*;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import java.io.File;

final class CopyMessages {
    static TLRPC.Message decode(JSONObject b,long owner,boolean protectedChat) {
        int layer=b.optInt("native_layer");
        if(!protectedChat && layer>1 && layer<=TLRPC.LAYER && b.opt("native") instanceof String) {
            try {
                var result=MemoSnapshot.decode(Base64.decode(b.optString("native"),Base64.DEFAULT),owner);
                if(result!=null && !result.noforwards && !MessageObject.isSecretMedia(result))return result;
            } catch(RuntimeException ignored) {}
        }
        var m=new TLRPC.TL_message();
        m.message=b.optString("text");
        m.grouped_id=b.optLong("group");m.edit_date=b.optInt("edited");m.pinned=b.optBoolean("pinned");
        if(m.edit_date>0)m.flags|=32768;
        if(b.optLong("reply")>0) {
            m.flags|=TLRPC.MESSAGE_FLAG_REPLY;m.reply_to=new TLRPC.TL_messageReplyHeader();m.reply_to.reply_to_msg_id=b.optInt("reply");
        }
        if(!b.optString("forwardName").isEmpty()){
            m.fwd_from=new TLGen_MessageFwdHeader_messageFwdHeader();m.fwd_from.from_name=b.optString("forwardName");
            m.fwd_from.date=b.optInt("forwardDate");m.flags|=4;
        }
        var entities=b.optJSONArray("entities");
        for(int i=0;entities!=null && i<entities.length();i++){
            var e=entities.optJSONObject(i);if(e==null)continue;
            TLRPC.MessageEntity entity=switch(e.optString("type").toLowerCase(java.util.Locale.ROOT)){
                case "bold"->new TLRPC.TL_messageEntityBold();
                case "italic"->new TLRPC.TL_messageEntityItalic();
                case "strike","strikethrough"->new TLRPC.TL_messageEntityStrike();
                case "spoiler"->new TLRPC.TL_messageEntitySpoiler();
                case "underline"->new TLRPC.TL_messageEntityUnderline();
                case "pre"->new TLRPC.TL_messageEntityPre();
                case "code"->new TLRPC.TL_messageEntityCode();
                case "texturl","text_url"->new TLRPC.TL_messageEntityTextUrl();
                case "url"->new TLRPC.TL_messageEntityUrl();
                default->null;
            };
            if(entity==null)continue;
            entity.offset=e.optInt("offset");entity.length=e.optInt("length");
            if(entity.offset<0 || entity.length<=0 || entity.offset>m.message.length()-entity.length)continue;
            entity.url=entity.language=e.optString("data");m.entities.add(entity);m.flags|=128;
        }
        var reactions=b.optJSONArray("reactions");
        for(int i=0;reactions!=null && i<reactions.length();i++){
            var r=reactions.optJSONObject(i);if(r==null)continue;
            if(m.reactions==null)m.reactions=new TLGen_MessageReactions_messageReactions();
            var count=new TLRPC.TL_reactionCount();count.count=r.optInt("count");
            var emoji=new TLRPC.TL_reactionEmoji();emoji.emoticon=r.optString("emoji");count.reaction=emoji;
            m.reactions.results.add(count);
        }
        return m;
    }
    static void attach(TLRPC.Message m,JSONObject b,File file) {
        String type=b.optString("media");
        m.memoLocalFile=file;m.attachPath=file.getAbsolutePath();
        int w=b.optInt("width",480),h=b.optInt("height",480);
        if(type.equals("photo")){
            var photo=new TLRPC.TL_photo();photo.id=-m.id;photo.file_reference=new byte[0];
            var size=new TLRPC.TL_photoSize();size.w=w;size.h=h;size.size=(int)file.length();size.type="x";
            size.location=new TLRPC.TL_fileLocationUnavailable();size.location.volume_id=Integer.MIN_VALUE;size.location.local_id=-m.id;
            photo.sizes.add(size);m.media=new TLRPC.TL_messageMediaPhoto();m.media.photo=photo;
        } else {
            var original=MessageObject.getDocument(m);
            var doc=new TLRPC.TL_document();doc.id=-m.id;doc.size=file.length();doc.file_reference=new byte[0];
            doc.mime_type=b.optString("mime","application/octet-stream");
            if(original!=null)doc.attributes.addAll(original.attributes);
            else {
                var name=new TLRPC.TL_documentAttributeFilename();name.file_name=b.optString("filename",file.getName());doc.attributes.add(name);
                if(type.equals("voice") || type.equals("audio")){
                    var a=new TLRPC.TL_documentAttributeAudio();a.voice=type.equals("voice");a.duration=b.optInt("duration",1);doc.attributes.add(a);
                } else if(type.equals("video") || type.equals("round")){
                    var a=new TLRPC.TL_documentAttributeVideo();a.round_message=type.equals("round");
                    a.w=w;a.h=h;a.duration=b.optInt("duration",1);doc.attributes.add(a);
                } else if(type.equals("sticker")){
                    var a=new TLRPC.TL_documentAttributeSticker();a.alt=b.optString("stickerEmoji");a.stickerset=new TLGen_InputStickerSet_inputStickerSetEmpty();doc.attributes.add(a);
                    var size=new TLRPC.TL_documentAttributeImageSize();size.w=w;size.h=h;doc.attributes.add(size);
                }
            }
            m.media=new TLRPC.TL_messageMediaDocument();m.media.document=doc;
        }
        m.flags|=512;
    }
    static TLGen_Peer peer(long id) {
        if(id < -CopyHistory.CHANNEL){var p=new TLGen_Peer_peerChannel();p.channel_id=-CopyHistory.localId(id);return p;}
        if(id<0){var p=new TLGen_Peer_peerChat();p.chat_id=-id;return p;}
        var p=new TLGen_Peer_peerUser();p.user_id=id;return p;
    }
    static MessageObject restore(CopyScan s,int slot,int id,int date,JSONObject b,boolean reply) throws Exception {
        var m=decode(b,s.owner,s.restricted);
        m.id=id;m.date=date;m.peer_id=peer(s.peer);m.from_id=peer(b.optLong("author",s.peer));
        m.out=b.optLong("author")==s.owner;
        m.dialog_id=CopyHistory.localId(s.peer);m.unread=m.media_unread=m.mentioned=false;
        m.attachPath="";m.replyMessage=null;m.noforwards=s.restricted || b.optBoolean("ephemeral") || b.optBoolean("protected");
        m.flags&=~TLRPC.MESSAGE_FLAG_HAS_VIEWS;
        File file=null;
        if(!s.restricted && !b.optString("file").isEmpty() && (!b.optBoolean("ephemeral") || ChatOptions.on("save_view_once"))){
            file=s.file(b.optString("file"));if(!file.isFile())file=null;
        }
        if(m.media instanceof TLRPC.TL_messageMediaGeo || m.media instanceof TLRPC.TL_messageMediaGeoLive){
            var venue=new TLRPC.TL_messageMediaVenue();venue.geo=m.media.geo;
            venue.title=LocaleController.getString(R.string.AttachLocation);
            venue.address=String.format(java.util.Locale.ROOT,"%.5f, %.5f",venue.geo.lat,venue.geo._long);
            venue.provider=venue.venue_type=venue.venue_id="";m.media=venue;
        }
        if(m.media instanceof TLRPC.TL_messageMediaWebPage && m.media.webpage!=null){
            var page=m.media.webpage;
            page.photo=null;page.document=null;page.cached_page=null;page.attributes.clear();
            page.embed_url=null;file=null;
        }else if(m.media instanceof TLRPC.TL_messageMediaPoll poll){
            poll.attached_media=null;poll.poll.closed=true;poll.poll.close_date=poll.poll.close_period=0;
            for(var answer:poll.poll.answers)answer.media=null;
            if(poll.results!=null)poll.results.recent_voters.clear();
            file=null;
        }else if(file!=null)attach(m,b,file);
        else if(m.media==null || m.media instanceof TLRPC.TL_messageMediaEmpty ||
                m.media instanceof TLRPC.TL_messageMediaPhoto || m.media instanceof TLRPC.TL_messageMediaDocument ||
                m.media instanceof TLRPC.TL_messageMediaPaidMedia || m.media.ttl_seconds>0){
            m.media=new TLRPC.TL_messageMediaEmpty();m.flags&=~512;
            String kind=b.optString("media");
            if(!kind.isEmpty()){
                int label=switch(kind){
                    case "photo" -> R.string.NormaPhotoMissing;
                    case "round","video" -> R.string.NormaVideoMissing;
                    default -> R.string.NormaFileMissing;
                };
                String missing=LocaleController.getString(label);
                if(label==R.string.NormaFileMissing && !b.optString("filename").isEmpty())missing+=": "+b.optString("filename");
                m.message=android.text.TextUtils.isEmpty(m.message)?missing:m.message+"\n"+missing;
            }
            if(m.action==null && android.text.TextUtils.isEmpty(m.message))m.message=LocaleController.getString(R.string.MemoUnavailable);
        }
        var obj=new MessageObject(slot,m,true,false);
        obj.memoCopy=true;obj.memoCopyAuthor=b.optString("name");obj.memoDeleted=obj.memoLabel=b.optBoolean("deleted");
        obj.mediaExists=obj.attachPathExists=file!=null;obj.loadingCancelled=true;
        int target=b.optInt("reply");
        if(!reply && target>0){
            var other=s.get(target);
            if(other!=null)obj.replyMessageObject=restore(s,slot,target,date,other,true);
        }
        return obj;
    }
}
