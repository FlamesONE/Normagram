package org.telegram.memo;

import android.app.Activity;
import android.content.Intent;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.text.TextUtils;
import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.AlertDialog;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.messenger.AndroidUtilities.formatFileSize;

final class ArchiveFiles {
    private static final int SAVE=8653;
    private final ArchiveScreen host;
    private CancellationSignal task;
    private AlertDialog progress;
    private List<ArchiveQuery.Row> exporting;
    private boolean html;

    ArchiveFiles(ArchiveScreen host) {this.host=host;}
    void cancel() {if (task!=null) task.cancel();}
    private interface Job { Runnable run(CancellationSignal token) throws Exception; }

    private void work(Job job) {
        cancel();
        var token=task=new CancellationSignal();
        long owner=Memo.account(host.getCurrentAccount());
        var box=progress=new AlertDialog.Builder(host.getContext()).setMessage(getString(R.string.Loading))
                .setNegativeButton(getString(R.string.Cancel),(d,i)->token.cancel()).setOnCancelListener(d->token.cancel()).create();
        host.showDialog(box);
        Utilities.globalQueue.postRunnable(()->{
            try {
                Runnable done=job.run(token);
                AndroidUtilities.runOnUIThread(()->{
                    box.dismiss();
                    if (!token.isCanceled() && host.getParentActivity()!=null && Memo.account(host.getCurrentAccount())==owner) done.run();
                });
            } catch(OperationCanceledException ignored) {
            } catch(Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(()->{
                    box.dismiss();
                    if (!token.isCanceled() && host.getParentActivity()!=null) host.toast(R.string.NormaFailed);
                });
            }
        });
    }

    private void progress(CancellationSignal token,int i,int total) {
        if (i%20==0 || i==total) AndroidUtilities.runOnUIThread(()->{
            if (token==task && !token.isCanceled()) progress.setMessage(i+" / "+total);
        });
    }

    static String count(int n) {return LocaleController.formatPluralString("MessagesBold",n).replace("**","");}

    private List<File> attachments(MemoStore.Key key,List<MemoStore.Version> versions,boolean cleanup) {
        Set<File> files=new LinkedHashSet<>();
        files.add(MemoMedia.file(key));
        if (cleanup) files.add(ViewedMedia.file(key));
        for (var row:versions) if (row.attachment()!=null && row.attachment().matches("[pd]-?[0-9]+")) {
            files.add(MemoMedia.version(key,row.attachment(),false));
            files.add(MemoMedia.version(key,row.attachment(),true));
        }
        files.removeIf(f->!f.isFile());
        return new ArrayList<>(files);
    }

    private static List<MemoStore.Version> versions(MemoStore.Key key) throws IOException {
        var list=Memo.read(db->db.versions(key),null);
        if (list==null) throw new IOException("Archive unavailable");
        return list;
    }

    void scan(long owner,long dialog,boolean export) {
        work(token->{
            Map<MemoStore.Key,ArchiveQuery.Row> all=new LinkedHashMap<>();
            for (boolean edits:new boolean[]{false,true}) {
                var query=new ArchiveQuery(owner,edits,false,dialog,0,0,0,0,"");
                var rows=Memo.read(db->db.list(query,0,Integer.MAX_VALUE,token),null);
                if (rows==null) throw new IOException("Archive unavailable");
                for (var row:rows) {
                    if (row.protectedContent()) all.put(row.key(),row);
                    else all.putIfAbsent(row.key(),row);
                }
            }
            if (!export) {
                var keys=Memo.read(db->db.privateFiles(owner,dialog),null);
                if (keys==null) throw new IOException("Archive unavailable");
                for (var key:keys) all.putIfAbsent(key,new ArchiveQuery.Row(key,0,0,0,"","file",false,true));
            }
            var rows=new ArrayList<>(all.values());
            return ()->{
                boolean skipped=export && rows.removeIf(host::restricted);
                if (skipped) host.toast(R.string.NormaProtectedArchive);
                if (rows.isEmpty()) {if (!skipped) host.toast(R.string.NormaEmpty);}
                else measure(rows,export);
            };
        });
    }

    void choose(List<ArchiveQuery.Row> rows) {measure(rows,true);}

    private void measure(List<ArchiveQuery.Row> rows,boolean export) {
        work(token->{
            Map<Long,Long> peers=new LinkedHashMap<>();
            Map<Integer,Long> types=new TreeMap<>();
            long sum=0;
            int i=0;
            for (var row:rows) {
                token.throwIfCanceled();
                long size=0;
                if (export && Memo.read(db->db.restricted(row.key()),true)) throw new IOException("Export restricted");
                for (var f:attachments(row.key(),versions(row.key()),!export)) size+=f.length();
                peers.merge(row.key().dialog(),size,Long::sum);
                types.merge(row.kind(),size,Long::sum);
                sum+=size;
                progress(token,++i,rows.size());
            }
            long total=sum;
            return ()->{
                String size=formatFileSize(total);
                String summary=count(rows.size())+" · "+size;
                if (export) {
                    host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(summary)
                            .setItems(new String[]{"HTML + "+getString(R.string.Files)+" (.zip)","JSON"},(d,index)->{
                                html=index==0;
                                exporting=rows;
                                host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                        .setType(html?"application/zip":"application/json")
                                        .putExtra(Intent.EXTRA_TITLE,html?"Normagram.zip":"Normagram.json"),SAVE);
                            }).create());
                    return;
                }
                StringBuilder message=new StringBuilder(count(rows.size()));
                peers.forEach((id,n)->message.append("\n").append(host.name(id)).append(" · ").append(formatFileSize(n)));
                message.append("\n");
                types.forEach((id,n)->message.append("\n").append(getString(ArchiveScreen.TYPES[id])).append(" · ").append(formatFileSize(n)));
                host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(LocaleController.formatString(R.string.NormaLogBytes,size))
                        .setMessage(message).setPositiveButton(getString(R.string.NormaLogFiles),(a,b)->confirm(rows,size,false))
                        .setNegativeButton(getString(R.string.NormaLogAll),(a,b)->confirm(rows,size,true)).create());
            };
        });
    }

    private void confirm(List<ArchiveQuery.Row> rows,String size,boolean all) {
        String label=getString(all?R.string.NormaLogAll:R.string.NormaLogFiles);
        host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(label)
                .setMessage(all?LocaleController.formatString(R.string.NormaLogWarning,count(rows.size()),size):count(rows.size())+" · "+size)
                .setNegativeButton(getString(R.string.NormaLogKeep),null).setPositiveButton(label,(d,i)->work(token->{
                    int n=0;
                    for (var row:rows) {
                        token.throwIfCanceled();
                        var key=row.key();
                        var files=attachments(key,versions(key),true);
                        if (all && !Memo.read(db->{db.remove(key);return true;},false)) throw new IOException("Removal failed");
                        for (var f:files) if (f.exists() && !f.delete()) throw new IOException("Cannot remove file");
                        progress(token,++n,rows.size());
                    }
                    MemoMedia.resetFull();
                    return ()->host.load(true);
                })).create());
    }

    void result(int code,int result,Intent data) {
        if (code!=SAVE || exporting==null) return;
        var rows=exporting;
        exporting=null;
        if (result!=Activity.RESULT_OK || data==null || data.getData()==null ||
                rows.get(0).key().account()!=Memo.account(host.getCurrentAccount()) || rows.stream().anyMatch(host::restricted)) return;
        boolean zip=html;
        work(token->{
            var resolver=ApplicationLoader.applicationContext.getContentResolver();
            try (var stream=resolver.openOutputStream(data.getData(),"wt")) {
                if (stream==null) throw new IOException();
                try (var out=zip?new ZipOutputStream(new BufferedOutputStream(stream)):new BufferedOutputStream(stream)) {
                    write(rows,token,out);
                }
            }
            return ()->host.toast(R.string.NormaDone);
        });
    }

    void write(List<ArchiveQuery.Row> rows,CancellationSignal token,OutputStream out) throws Exception {
        ZipOutputStream zip=out instanceof ZipOutputStream?(ZipOutputStream)out:null;
        if (zip!=null) zip.putNextEntry(new ZipEntry("index.html"));
        var writer=new OutputStreamWriter(out,StandardCharsets.UTF_8);
        writer.write(zip!=null?"<!doctype html><meta charset=utf-8><title>Normagram</title><style>body{font:16px system-ui;max-width:44rem;margin:auto}article{white-space:pre-wrap;border-bottom:1px solid #aaa;padding:1em}</style>":"[");
        Set<File> media=new LinkedHashSet<>();
        int n=0;
        for (var row:rows) {
            token.throwIfCanceled();
            var key=row.key();
            if (Memo.read(db->db.restricted(key),true)) throw new IOException("Export restricted");
            var versions=versions(key);
            var deleted=Memo.page(key.account(),key.dialog(),0,key.id(),key.id());
            var item=new JSONObject().put("dialog",key.dialog()).put("id",key.id()).put("sender",row.author()).put("date",row.sent());
            if (!deleted.isEmpty()) {
                var entry=deleted.get(0);
                item.put("text",entry.text()).put("media",entry.media()).put("deletedAt",entry.deletion().deletedAt())
                        .put("deletedHow",entry.deletion().deletedHow()).put("deletedAfter",entry.deletion().deletedAfter());
            }
            var history=new org.json.JSONArray();
            for (var v:versions) history.put(new JSONObject().put("date",v.date()).put("text",v.text()).put("filename",v.filename()));
            item.put("versions",history);
            if (zip==null) {
                if (n!=0) writer.write(",");
                writer.write(item.toString());
            } else {
                writer.write("<article><b>"+key.dialog()+" · "+key.id()+"</b>\n");
                if (!deleted.isEmpty()) writer.write(TextUtils.htmlEncode(preview(deleted.get(0)))+"\n");
                for (var v:versions) writer.write("<p>"+TextUtils.htmlEncode(MessageInfo.date(v.date())+" · "+v.text())+"</p>");
                for (var file:attachments(key,versions,false)) {
                    media.add(file);
                    writer.write("<a href=\"media/"+file.getName()+"\">"+file.getName()+"</a>\n");
                }
                writer.write("</article>");
            }
            progress(token,++n,rows.size());
        }
        if (zip==null) writer.write("]");
        writer.flush();
        if (zip==null) return;
        zip.closeEntry();
        byte[] buffer=new byte[65536];
        for (var file:media) {
            zip.putNextEntry(new ZipEntry("media/"+file.getName()));
            try (var input=new FileInputStream(file)) {
                for (int read;(read=input.read(buffer))!=-1;) {
                    token.throwIfCanceled();
                    zip.write(buffer,0,read);
                }
            }
            zip.closeEntry();
        }
    }

    private static String preview(MemoStore.Entry row) {
        return TextUtils.isEmpty(row.text())?Objects.toString(row.media(),""):row.text();
    }
}
