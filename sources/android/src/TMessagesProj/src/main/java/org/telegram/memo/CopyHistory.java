package org.telegram.memo;
import org.telegram.tlgen.*;

import org.json.*;
import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static org.telegram.memo.CopyScan.*;

class CopyHistory implements Source {
    final int slot;
    final long dialog;
    final CopyScan scan;
    final MessagesController controller;
    final FileLoader loader;
    final Map<Integer,TLRPC.Message> page=new HashMap<>();
    volatile boolean stopped;
    long previous;
    static final long CHANNEL=1000000000000L;

    CopyHistory(int slot,CopyScan scan) {
        this.slot=slot;this.scan=scan;
        dialog=localId(scan.peer);
        controller=MessagesController.getInstance(slot);
        loader=FileLoader.getInstance(slot);
        var info=controller.getChatFull(-dialog);
        if(info!=null) previous=info.migrated_from_chat_id;
    }
    static long localId(long peer) {return peer < -CHANNEL?peer+CHANNEL:peer;}
    long portable(long id) {return id<0 && ChatObject.isChannel(controller.getChat(-id))?id-CHANNEL:id;}
    String name(long id) {
        if(id<0) {
            var chat=controller.getChat(-id);
            return chat==null?""+id:chat.title;
        }
        var user=controller.getUser(id);
        return user==null?""+id:UserObject.getUserName(user);
    }
    public void check() throws IOException {
        if(stopped || scan.owner==0 || Memo.account(slot)!=scan.owner) throw new InterruptedIOException();
    }
    void waitFor(long millis) throws Exception {
        for(long i=0;i<millis;i+=250) {check();Thread.sleep(Math.min(250,millis-i));}
    }
    static long delay(int code,String error,int failures) throws IOException {
        if(error!=null && error.matches("FLOOD_(PREMIUM_)?WAIT_[0-9]+"))
            return 1000L*Long.parseLong(error.substring(error.lastIndexOf('_')+1));
        if(failures>=5 || (code>0 && code<500 && code!=408 && code!=429)) throw new IOException();
        return 1000L<<failures;
    }
    static final class Progress {
        long bytes,last;
        Progress(long now) {last=now;}
        boolean stalled(long now,long done) {
            if(done>bytes) {bytes=done;last=now;}
            return now-last>=60000;
        }
    }
    TLGen_messages_Messages history(long peer,int offset,int limit) throws Exception {
        int failures=0;
        while(true) {
            check();
            while(!ApplicationLoader.isNetworkOnlineRealtime()) waitFor(2000);
            var req=new TLMethod_messages_getHistory();
            req.peer=controller.getInputPeer(peer);
            if(req.peer==null || req.peer instanceof TLGen_InputPeer_inputPeerEmpty) throw new IOException();
            req.limit=limit;req.offset_id=offset;
            var result=new ArrayBlockingQueue<Object>(1);
            var network=ConnectionsManager.getInstance(slot);
            int token=network.sendRequest(req,(response,error)->{
                if(response!=null) response.disableFree=true;
                result.offer(error!=null?error:response!=null?response:Boolean.FALSE);
            });
            Object value;
            long deadline=android.os.SystemClock.elapsedRealtime()+120000;
            value=null;
            try {
                while((value=result.poll(500,TimeUnit.MILLISECONDS))==null) {
                    check();
                    if(android.os.SystemClock.elapsedRealtime()>deadline) break;
                }
            } finally {if(value==null) network.cancelRequest(token,true);}
            check();
            if(value instanceof TLRPC.TL_error || value==null || value==Boolean.FALSE) {
                var e=value instanceof TLRPC.TL_error err?err:null;
                String reason=e==null?"":e.text;
                waitFor(delay(e==null?0:e.code,reason,failures));
                if(reason==null || !reason.startsWith("FLOOD_")) failures++;
                continue;
            }
            if(!(value instanceof TLGen_messages_Messages data) || data instanceof TLGen_messages_Messages_messagesNotModified) throw new IOException();
            controller.putUsers(data.users,false);controller.putChats(data.chats,false);
            if(controller.isPeerNoForwards(peer) && !scan.restricted) throw new IOException();
            return data;
        }
    }
    public Page fetch(int offset) throws Exception {
        var data=history(dialog,offset,100);
        page.clear();
        var rows=new ArrayList<Item>();
        for(var m:data.messages) {
            if(m.action instanceof TLGen_MessageAction_messageActionChannelMigrateFrom) previous=m.action.chat_id;
            page.put(m.id,m);
            rows.add(new Item(m.id,m.date,body(m)));
        }
        return new Page(data instanceof TLGen_messages_Messages_messages?rows.size():data.count,rows);
    }
    JSONObject text(TLRPC.Message m) throws Exception {
        var entities=new JSONArray();
        if(m.entities!=null) for(var e:m.entities) {
            String type=e.getClass().getSimpleName().replace("TL_messageEntity","").toLowerCase(Locale.ROOT);
            entities.put(new JSONObject().put("type",type).put("offset",e.offset).put("length",e.length)
                    .put("data",e.url!=null?e.url:e.language!=null?e.language:""));
        }
        return new JSONObject().put("text",m.message==null?"":m.message).put("entities",entities).put("edited",m.edit_date);
    }
    JSONObject body(TLRPC.Message m) throws Exception {
        long from=MessageObject.getFromChatId(m);
        if(from==0) from=m.out?scan.owner:dialog;
        var b=text(m).put("author",""+portable(from)).put("name",name(from))
                .put("reply",""+(m.reply_to==null?0:m.reply_to.reply_to_msg_id)).put("group",""+m.grouped_id)
                .put("topic",""+MessageObject.getTopicId(slot,m,ChatObject.isForum(controller.getChat(-dialog)))).put("pinned",m.pinned)
                .put("protected",m.noforwards).put("service",m.action!=null).put("deleted",m instanceof TLRPC.TL_messageEmpty);
        if(m.action!=null || b.optString("text").isEmpty() && m.media!=null) {
            var preview=new MessageObject(slot,m,false,false).messageText;
            if(preview!=null) b.put("text",preview.toString());
        }
        if(m.fwd_from!=null) b.put("forwardDate",m.fwd_from.date).put("forwardName",m.fwd_from.from_name!=null?
                m.fwd_from.from_name:name(MessageObject.getPeerId(m.fwd_from.from_id)));
        var reactions=new JSONArray();
        if(m.reactions!=null) for(var r:m.reactions.results)
            reactions.put(new JSONObject().put("emoji",r.reaction instanceof TLRPC.TL_reactionEmoji e?e.emoticon:
                    r.reaction instanceof TLRPC.TL_reactionCustomEmoji c?""+c.document_id:"⭐").put("count",r.count));
        return b.put("reactions",reactions);
    }
    static String kind(TLRPC.Message m) {
        var doc=MessageObject.getDocument(m);
        if(doc==null)return "photo";
        if(MessageObject.isStickerDocument(doc) || MessageObject.isAnimatedStickerDocument(doc,true) || MessageObject.isVideoStickerDocument(doc))return "sticker";
        if(MessageObject.isRoundVideoMessage(m))return "round";
        if(MessageObject.isVoiceMessage(m))return "voice";
        return MessageObject.isVideoMessage(m)?"video":"file";
    }
    static boolean include(String mode,String kind) {
        return "all".equals(mode) || "light".equals(mode) && !("video".equals(kind)||"file".equals(kind));
    }
    void media(TLRPC.Message m,JSONObject b,File cached) throws Exception {
        if(m==null)return;
        if(MessageObject.isSecretMedia(m) || m.media!=null && m.media.ttl_seconds>0) {
            if(!ViewedMedia.eligible(ChatOptions.on("save_view_once"),dialog,m)) return;
            cached=ViewedMedia.file(new MemoStore.Key(scan.owner,dialog,m.id));
            if(!cached.isFile()) return;
            b.put("ephemeral",true);
        }
        var doc=MessageObject.getDocument(m);
        var photo=MemoMedia.size(m);
        if(m.media instanceof TLRPC.TL_messageMediaPaidMedia) {
            b.put("media","paid").put("missing",!scan.restricted && !"text".equals(scan.mode));
            return;
        }
        if(doc==null && photo==null) return;
        String mime=doc==null?"image/jpeg":doc.mime_type;
        long size=doc==null?photo.size:doc.size;
        String asset=doc==null?"p"+MessageObject.getPhoto(m).id:"d"+doc.id;
        String kind=kind(m);
        b.put("asset",asset).put("media",kind).put("mime",mime).put("filename",MemoMedia.filename(m)).put("bytes",""+size);
        if(doc==null)b.put("width",photo.w).put("height",photo.h);
        else for(var a:doc.attributes) {
            if(a.w>0 && a.h>0)b.put("width",a.w).put("height",a.h);
            if(a.duration>0)b.put("duration",a.duration);
            if(a instanceof TLRPC.TL_documentAttributeSticker)b.put("sticker",true).put("stickerEmoji",a.alt);
        }
        if(scan.restricted || m.noforwards || !include(scan.mode,kind)) return;
        File target=scan.file(asset+(doc==null?".jpg":".bin"));
        if(!target.isFile() || target.length()==0 || size>0 && target.length()!=size) {
            if(!scan.folder.isDirectory() && !scan.folder.mkdirs()) throw new IOException();
            if(scan.folder.getUsableSpace()<size+1048576L) throw new IOException("space");
            File source=cached!=null && cached.isFile()?cached:loader.getPathToMessage(m);
            for(int n=0;n<2 && !source.isFile();n++) {
                check();
                String key=FileLoader.getAttachFileName(doc!=null?doc:photo);
                boolean own=!loader.isLoadingFile(key);
                var progress=new Progress(android.os.SystemClock.elapsedRealtime());
                try {
                    if(doc!=null) loader.loadFile(doc,this,FileLoader.PRIORITY_LOW,1);
                    else loader.loadFile(ImageLocation.getForPhoto(photo,MessageObject.getPhoto(m)),this,"jpg",FileLoader.PRIORITY_LOW,1);
                    while(!source.isFile()) {
                        waitFor(500);
                        source=loader.getPathToMessage(m,true,true);
                        if(!source.isFile()) source=loader.getPathToMessage(m);
                        long[] sizes=ImageLoader.getInstance().getFileProgressSizes(key);
                        if(progress.stalled(android.os.SystemClock.elapsedRealtime(),sizes==null?0:sizes[0])) break;
                    }
                } finally {
                    if(own && !source.isFile()) {
                        if(doc!=null) loader.cancelLoadFile(doc);else loader.cancelLoadFile(photo);
                    }
                }
            }
            if(!source.isFile() || source.length()==0 || size>0 && source.length()!=size) {b.put("missing",true);return;}
            File temp=new File(target+".part");
            try(var in=new FileInputStream(source);var out=new FileOutputStream(temp)) {
                byte[] buffer=new byte[65536];
                for(int n;(n=in.read(buffer))!=-1;) {check();out.write(buffer,0,n);}
                out.getFD().sync();
            }
            if(temp.length()!=source.length() || !temp.renameTo(target)) throw new IOException();
        }
        b.put("file",target.getName()).put("stored",target.length());
    }
    void save(Item item,TLRPC.Message m,long peer,File cached) throws Exception {
        var key=new MemoStore.Key(scan.owner,peer,Math.abs(item.id()));
        var versions=new JSONArray();
        for(var v:Memo.store().versions(key)) {
            var old=v.data()==null?null:MemoSnapshot.decode(v.data(),scan.owner);
            var entry=old==null?new JSONObject().put("text",v.text()):text(old);
            media(old,entry,v.attachment().matches("[pd]-?[0-9]+")?MemoMedia.version(key,v.attachment(),false):null);
            versions.put(entry.put("edited",v.date()));
        }
        if(versions.length()>0) item.body().put("versions",versions);
        media(m,item.body(),cached);
        if(m!=null && !scan.restricted && !m.noforwards && !MessageObject.isSecretMedia(m)
                && (m.media==null || m.media.ttl_seconds==0) && !(m.media instanceof TLRPC.TL_messageMediaPaidMedia)) {
            byte[] bytes=EditContent.snapshot(m);
            if(bytes!=null) item.body().put("native",android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)).put("native_layer",TLRPC.LAYER);
        }
    }
    public void prepare(Item item) throws Exception {save(item,page.get(item.id()),dialog,null);}
    public void local() throws Exception {
        if(previous>0 && scan.peer < -CHANNEL) {
            var older=new CopyScan(scan.db,Memo.directory(),scan.owner,-previous);
            var source=new CopyHistory(slot,older) {
                public void check() throws IOException {CopyHistory.this.check();}
                public void progress(int n,int total) {CopyHistory.this.progress(n,total);}
            };
            String key=ChatCopy.key(scan.owner,-previous);
            if(!ChatCopy.reserved.add(key))throw new IOException();
            try {
                if(ChatCopy.jobs.containsKey(key)) throw new IOException();
                older.start(name(-previous),scan.mode,scan.restricted || controller.isPeerNoForwards(-previous),true);
                scan.requirePrevious(older.run(source,()->{}));
            } finally {ChatCopy.reserved.remove(key);}
        }
        localDeleted(false);
    }
    void localDeleted(boolean offline) throws Exception {
        for(long peer:new long[]{dialog}) {
            if(peer==0) continue;
            for(var e:Memo.store().page(scan.owner,peer,0,1,Integer.MAX_VALUE)) {
                check();
                var m=MemoSnapshot.decode(e.data(),scan.owner);
                var b=m==null?new JSONObject().put("text",e.text()).put("author",""+portable(e.sender())):body(m);
                var item=new Item(e.key().id(),e.date(),b.put("deleted",true));
                if(offline && scan.get(item.id())!=null) continue;
                save(item,m,peer,MemoMedia.file(e.key()));scan.put(item);
            }
        }
    }
}
