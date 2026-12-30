package org.telegram.memo;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.*;
import android.os.Build;
import android.view.View;
import android.widget.*;
import androidx.core.app.NotificationCompat;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.LaunchActivity;
import java.io.IOException;
import java.util.concurrent.*;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.messenger.AndroidUtilities.*;

public final class ChatCopy {
    static final ExecutorService worker=Executors.newFixedThreadPool(3);
    static final java.util.Set<String> reserved=ConcurrentHashMap.newKeySet();
    static final ConcurrentMap<String,Job> jobs=new ConcurrentHashMap<>();
    static final String[] modes={"all","light","text"};
    static final Context app=ApplicationLoader.applicationContext;
    static String key(long uid,long peer) {return uid+"/"+peer;}
    static boolean eligible(long peer) {return peer!=0 && !DialogObject.isEncryptedDialog(peer);}
    static void toast(int id) {runOnUIThread(()->Toast.makeText(app,getString(id),Toast.LENGTH_LONG).show());}

    public static MessagesStorage.BooleanCallback wrap(BaseFragment host,AlertDialog.Builder builder,View content,long peer,
                                                       boolean skip,boolean clear,MessagesStorage.BooleanCallback callback) {
        if(skip || !eligible(peer) || callback==null) return callback;
        int slot=host.getCurrentAccount();
        long uid=Memo.account(slot);
        var box=new LinearLayout(host.getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(content,-1,-2);
        var save=new org.telegram.ui.Cells.CheckBoxCell(host.getContext(),1,host.getResourceProvider());
        save.setPadding(LocaleController.isRTL?dp(16):dp(8),0,LocaleController.isRTL?dp(8):dp(16),0);
        save.setText(getString(R.string.NormaCopySave),"","always".equals(MemoPrefs.data().optString("save_chat_on_delete")),false);
        save.setBackground(Theme.getSelectorDrawable(false));
        box.addView(save,-1,dp(48));
        var hint=new TextView(host.getContext());hint.setText(getString(R.string.NormaCopyHint));
        hint.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));hint.setTextSize(13);
        hint.setPadding(dp(24),0,dp(24),dp(8));box.addView(hint);
        hint.setVisibility(save.isChecked()?View.VISIBLE:View.GONE);
        save.setOnClickListener(v->{
            save.setChecked(!save.isChecked(),true);
            hint.setVisibility(save.isChecked()?View.VISIBLE:View.GONE);
        });
        builder.setView(box);
        return both->{
            if(!save.isChecked()) {callback.run(both);return;}
            if(uid!=Memo.account(slot)) return;
            int warning=clear?(both?R.string.NormaCopyClearBoth:R.string.NormaCopyClear):
                    peer<0?(both?R.string.NormaCopyEveryone:R.string.NormaCopyLeave):
                    both?R.string.NormaCopyBoth:R.string.NormaCopyDelete;
            choose(host,peer,warning,()->callback.run(both));
        };
    }
    public static void ask(BaseFragment host,long peer) {if(eligible(peer)) choose(host,peer,0,null);}
    static void choose(BaseFragment host,long peer,int warning,Runnable delete) {
        int slot=host.getCurrentAccount();
        long uid=Memo.account(slot);
        if(uid==0 || host.getParentActivity()==null) return;
        var controller=MessagesController.getInstance(slot);
        long id=peer<0 && ChatObject.isChannel(controller.getChat(-peer))?peer-CopyHistory.CHANNEL:peer;
        worker.execute(()->{
            try {
                var scan=new CopyScan(Memo.store().db,Memo.directory(),uid,id);
                scan.restricted=controller.isPeerNoForwards(peer);
                var source=new CopyHistory(slot,scan);
                var data=source.history(peer,0,1);
                int count=Math.max(data.count,data.messages.size());
                long space=Memo.directory().getUsableSpace();
                String message=getString(R.string.NormaCopyMessages)+"  "+count+"\n"+getString(R.string.NormaCopyFree)+"  "+formatFileSize(space)
                        +(scan.restricted?"\n\n"+getString(R.string.NormaCopyProtected):"")
                        +(warning==0?"":"\n\n"+getString(warning));
                runOnUIThread(()->{
                    if(host.getParentActivity()==null || uid!=Memo.account(slot)) return;
                    String text=getString(R.string.NormaCopyText);
                    String[] choices=scan.restricted?new String[]{text}:new String[]{getString(R.string.NormaCopyAll),getString(R.string.NormaCopyLight),text};
                    host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaCopySave))
                            .setMessage(message).setItems(choices,(d,i)->start(slot,uid,id,source.name(peer),scan.restricted?"text":modes[i],scan.restricted,delete))
                            .setNegativeButton(getString(R.string.Cancel),null).create());
                });
            } catch(Exception e) {toast(R.string.NormaCopyPaused);}
        });
    }
    static void cleared(int slot,long owner,long peer) {
        if(!DialogObject.isUserDialog(peer) || HistoryOptions.on(slot,peer,"disabled"))return;
        worker.execute(()->{
            if(owner!=Memo.account(slot) || jobs.containsKey(key(owner,peer)))return;
            try {
                var scan=new CopyScan(Memo.store().db,Memo.directory(),owner,peer);
                try(var c=scan.db.rawQuery("SELECT state FROM chat_copies WHERE "+scan.where,scan.args)) {
                    if(c.moveToFirst())return;
                }
                var source=new CopyHistory(slot,scan);
                if(Memo.store().page(owner,peer,0,1,Integer.MAX_VALUE).isEmpty())return;
                scan.start(source.name(peer),"text",source.controller.isPeerNoForwards(peer),false);
                scan.state("partial");
                source.localDeleted(true);
            } catch(Exception e) {android.util.Log.w("Normagram","Partial history unavailable");}
        });
    }
    public static void resume(int slot) {
        long uid=Memo.account(slot);
        worker.execute(()->{
            try(var c=Memo.store().db.rawQuery("SELECT peer,title,mode,protected FROM chat_copies WHERE account=? AND state='running'",new String[]{""+uid})) {
                while(c.moveToNext()) start(slot,uid,c.getLong(0),c.getString(1),c.getString(2),c.getInt(3)!=0,null);
            } catch(Exception e) {android.util.Log.e("Normagram","Cannot resume copies");}
        });
    }
    static void start(int slot,long uid,long id,String title,String mode,boolean protect,Runnable delete) {
        worker.execute(()->{
            if(uid==0 || uid!=Memo.account(slot)) return;
            var job=new Job(slot,new CopyScan(Memo.store().db,Memo.directory(),uid,id),title,delete);
            if(reserved.contains(job.key) || jobs.putIfAbsent(job.key,job)!=null) {toast(R.string.NormaCopyProgress);return;}
            job.run(mode,protect);
        });
    }
    public static class Stop extends BroadcastReceiver {
        public void onReceive(Context context,Intent intent) {
            Job job=jobs.get(intent.getStringExtra("copy"));
            if(job!=null) job.stopped=true;
        }
    }
    static final class Job extends CopyHistory {
        final String key,title;
        final Runnable delete;
        final NotificationManager manager=(NotificationManager)app.getSystemService(Context.NOTIFICATION_SERVICE);
        final int notice;
        boolean authorized;
        Job(int slot,CopyScan scan,String title,Runnable delete) {
            super(slot,scan);this.title=title;this.delete=delete;key=key(scan.owner,scan.peer);notice=key.hashCode();
        }
        public void progress(int n,int total) {
            try {
                String channel="chat_copy";
                if(Build.VERSION.SDK_INT>=26) manager.createNotificationChannel(new NotificationChannel(channel,getString(R.string.NormaCopySaved),NotificationManager.IMPORTANCE_LOW));
                var stop=PendingIntent.getBroadcast(app,notice,new Intent(app,Stop.class).putExtra("copy",key),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                manager.notify(notice,new NotificationCompat.Builder(app,channel).setSmallIcon(Look.badge())
                        .setOngoing(true).setOnlyAlertOnce(true).setContentTitle(getString(R.string.NormaCopyProgress))
                        .setContentText(n+" / "+total+" · "+formatFileSize(Memo.directory().getUsableSpace())+" "+getString(R.string.NormaCopyFree))
                        .setProgress(total,n,total==0).addAction(0,getString(R.string.NormaCopyStop),stop).build());
            } catch(RuntimeException e) {android.util.Log.w("Normagram","Copy notification unavailable");}
        }
        void run(String mode,boolean protect) {
            String result;
            try {
                check();
                var peers=new ArchivePeers();peers.add(dialog);peers.load(slot,scan.owner);
                if(controller.getUserOrChat(dialog)==null) throw new IOException();
                scan.start(title,mode,protect||controller.isPeerNoForwards(dialog),true);
                progress(0,scan.expected);
                result=scan.run(this,()->authorized=true);
            } catch(Exception e) {
                result=e instanceof android.database.sqlite.SQLiteFullException || "space".equals(e.getMessage()) || Memo.directory().getUsableSpace()<1048576L?"space":"paused";
                android.util.Log.w("Normagram","Copy paused "+e.getClass().getSimpleName());
            }
            final String state=result;
            runOnUIThread(()->{
                manager.cancel(notice);
                jobs.remove(key,this);
                if(stopped || Memo.account(slot)!=scan.owner) return;
                if("ready".equals(state)) {
                    toast(R.string.NormaCopyDone);
                    if(authorized && delete!=null) delete.run();
                    return;
                }
                var host=LaunchActivity.getSafeLastFragment();
                int label=switch(state) {
                    case "space"->R.string.NormaCopySpace;
                    case "missing"->R.string.NormaCopyMissing;
                    case "partial"->R.string.NormaCopyPartial;
                    default->R.string.NormaCopyPaused;
                };
                if(host==null || host.getParentActivity()==null || host.getCurrentAccount()!=slot) {toast(label);return;}
                boolean space=state.equals("space");
                var b=new AlertDialog.Builder(host.getContext()).setTitle(title).setMessage(getString(label)+
                        (state.equals("missing")?" · "+scan.failures:state.equals("partial")?" · "+scan.actual+" / "+scan.expected:""))
                        .setPositiveButton(getString(space?R.string.NormaCopyText:R.string.NormaCopyRetry),(d,i)->
                                start(slot,scan.owner,scan.peer,title,space?"text":mode,protect,delete))
                        .setNegativeButton(getString(R.string.NormaCopyKeep),null);
                if(delete!=null && (state.equals("partial") || state.equals("missing")))
                    b.setNeutralButton(getString(R.string.NormaCopyAnyway),(d,i)->{
                        if(!stopped && Memo.account(slot)==scan.owner && !jobs.containsKey(key)) delete.run();
                    });
                host.showDialog(b.create());
            });
        }
    }
}
