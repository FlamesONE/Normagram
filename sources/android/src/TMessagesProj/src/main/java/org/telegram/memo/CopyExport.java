package org.telegram.memo;

import android.text.TextUtils;
import org.telegram.messenger.R;
import static org.telegram.messenger.LocaleController.getString;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

final class CopyExport {
    static void strip(JSONObject b) throws Exception {
        b.remove("native");b.remove("native_layer");b.remove("audit");
        if(b.optBoolean("ephemeral"))b.remove("file");
        var versions=b.optJSONArray("versions");
        if(versions!=null)for(int i=0;i<versions.length();i++)strip(versions.getJSONObject(i));
    }
    static String escape(String s){return TextUtils.htmlEncode(s);}
    static void html(Writer out,JSONObject b,Set<String> files) throws Exception {
        out.write("<article><b>"+escape(b.optString("name"))+"</b><br>"+escape(b.optString("text")));
        long stamp=b.optLong("stamp",b.optLong("edited"));
        if(stamp>0)out.write("<br><time>"+new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT).format(new Date(stamp*1000))+"</time>");
        if(b.optBoolean("deleted"))out.write(" · "+escape(getString(R.string.NormaCopyDeletedLabel)));
        if(!b.optString("note").isEmpty())out.write("<br><em>"+escape(getString(R.string.NormaNote))+" · "+escape(b.getString("note"))+"</em>");
        String file=b.optString("file");
        if(!file.isEmpty()){
            files.add(file);
            String src="files/"+escape(android.net.Uri.encode(file));
            switch(b.optString("media")){
                case "photo" -> out.write("<br><img loading=lazy src='"+src+"' alt=''>");
                case "voice","audio" -> out.write("<br><audio controls preload=none src='"+src+"'></audio>");
                case "video","round" -> out.write("<br><video controls preload=none src='"+src+"'></video>");
            }
            out.write("<br><a href=\""+src+"\">"+escape(b.optString("filename").isEmpty()?file:b.optString("filename"))+"</a>");
        }
        var versions=b.optJSONArray("versions");
        if(versions!=null)for(int i=0;i<versions.length();i++){out.write("<br><em>"+escape(getString(R.string.NormaCopyPrevious))+"</em>");html(out,versions.getJSONObject(i),files);}
        out.write("</article>");
    }
    static void write(CopyScan s,String title,OutputStream stream,boolean html) throws Exception {
        try(var out=html?new ZipOutputStream(new BufferedOutputStream(stream)):new BufferedOutputStream(stream);
            var c=s.db.rawQuery("SELECT mid,stamp,payload FROM chat_copy_items WHERE "+s.where+" ORDER BY stamp,mid",s.args)){
            var zip=html?(ZipOutputStream)out:null;
            var files=new LinkedHashSet<String>();
            if(html)zip.putNextEntry(new ZipEntry("index.html"));
            var writer=new BufferedWriter(new OutputStreamWriter(out,"UTF-8"));
            writer.write(html?"<!doctype html><meta charset=utf-8><title>"+escape(title)+"</title><style>body{max-width:42rem;margin:auto;font:16px system-ui}img,video,audio{max-width:100%}article{white-space:pre-wrap;padding:1em;margin:1em;background:#eef4fa;border-radius:16px}</style>":"[");
            while(c.moveToNext()){
                var b=new JSONObject(c.getString(2)).put("mid",""+c.getInt(0)).put("stamp",c.getLong(1));
                String note=Notes.text(s.db,new MemoStore.Key(s.owner,CopyHistory.localId(s.peer),c.getInt(0)));
                if(!note.isEmpty())b.put("note",note);
                strip(b);
                if(html)html(writer,b,files);else writer.write((c.isFirst()?"":",")+b);
            }
            if(!html)writer.write("]");
            writer.flush();
            if(html){
                zip.closeEntry();byte[] buf=new byte[65536];
                for(String name:files)try(var in=new FileInputStream(s.file(name))){
                    zip.putNextEntry(new ZipEntry("files/"+name));
                    for(int n;(n=in.read(buf))!=-1;)zip.write(buf,0,n);
                    zip.closeEntry();
                }
            }
        }
    }
}
