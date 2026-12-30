package org.telegram.memo;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.widget.*;
import org.telegram.messenger.*;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.AlertDialog;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.telegram.messenger.LocaleController.getString;

public final class Notes extends BroadcastReceiver {
    static final String MATCH="account=? AND dialog=? AND mid=?";
    static final Set<MemoStore.Key> marked=ConcurrentHashMap.newKeySet();
    static final Set<Long> loaded=ConcurrentHashMap.newKeySet();
    static final String CHANNEL="normagram_reminders";
    static MemoStore.Key key(MessageObject obj){
        return new MemoStore.Key(Memo.account(obj.currentAccount),obj.getDialogId(),obj.getId());
    }
    public static boolean has(MessageObject obj){
        return obj.getId()>0 && marked.contains(key(obj));
    }
    static void load(long owner){
        if(owner==0 || !loaded.add(owner))return;
        if(!Memo.read(store->{
            try(var c=store.db.rawQuery("SELECT dialog,mid FROM message_notes WHERE account=? AND note<>''",new String[]{""+owner})){
                while(c.moveToNext())marked.add(new MemoStore.Key(owner,c.getLong(0),c.getInt(1)));
            }
            return true;
        },false))loaded.remove(owner);
    }
    static String text(android.database.sqlite.SQLiteDatabase db,MemoStore.Key key){
        try(var c=db.rawQuery("SELECT note FROM message_notes WHERE "+MATCH,key.args())){
            return c.moveToFirst()?c.getString(0):"";
        }
    }
    static void write(MemoStore db,MemoStore.Key key,String note,Long when){
        db.db.beginTransaction();
        try{
            db.db.execSQL("INSERT OR IGNORE INTO message_notes(account,dialog,mid,note,remind_at) VALUES(?,?,?,'',0)",key.args());
            if(note!=null)db.db.execSQL("UPDATE message_notes SET note=? WHERE "+MATCH,new Object[]{note,key.account(),key.dialog(),key.id()});
            if(when!=null)db.db.execSQL("UPDATE message_notes SET remind_at=? WHERE "+MATCH,new Object[]{when,key.account(),key.dialog(),key.id()});
            db.db.delete("message_notes",MATCH+" AND note='' AND remind_at=0",key.args());
            db.db.setTransactionSuccessful();
        }finally{db.db.endTransaction();}
        if(note!=null){if(note.isEmpty())marked.remove(key);else marked.add(key);}
    }
    static void save(BaseFragment host,MemoStore.Key k,String note,Long time){
        Utilities.globalQueue.postRunnable(()->{
            boolean ok=Memo.read(db->{write(db,k,note,time);return true;},false);
            if(ok && time!=null)schedule(ApplicationLoader.applicationContext,k,time);
            AndroidUtilities.runOnUIThread(()->{
                if(host.getParentActivity()==null)return;
                if(host instanceof org.telegram.ui.ChatActivity chat && chat.getChatListView()!=null)
                    chat.getChatListView().getAdapter().notifyDataSetChanged();
                Toast.makeText(host.getContext(),getString(ok?R.string.NormaS3Saved:R.string.NormaFailed),Toast.LENGTH_SHORT).show();
            });
        });
    }
    static void edit(BaseFragment host,MessageObject obj){
        var k=key(obj);
        Utilities.globalQueue.postRunnable(()->{
            String old=Memo.read(db->text(db.db,k),"");
            AndroidUtilities.runOnUIThread(()->{
                if(host.getParentActivity()==null || k.account()!=Memo.account(host.getCurrentAccount()))return;
                ask(host,getString(R.string.NormaNote),old,value->save(host,k,value,null));
            });
        });
    }
    static void ask(BaseFragment host,String title,String old,java.util.function.Consumer<String> save){
        var field=new org.telegram.ui.Components.EditTextBoldCursor(host.getContext());
        field.setTextSize(16);
        field.setMinLines(2);
        field.setText(old);
        field.setSelection(old.length());
        field.setHintText(getString(R.string.NormaOnlyMe));
        field.setBackground(org.telegram.ui.ActionBar.Theme.createEditTextDrawable(host.getContext(),true));
        field.setTextColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_dialogTextBlack));
        field.setHintColor(org.telegram.ui.ActionBar.Theme.getColor(org.telegram.ui.ActionBar.Theme.key_dialogTextHint));
        int p=AndroidUtilities.dp(22);
        var box=new FrameLayout(host.getContext());box.setPadding(p,0,p,p/2);
        box.addView(field,-1,-2);
        host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(title).setView(box)
                .setNegativeButton(getString(R.string.Cancel),null).setPositiveButton(getString(R.string.Save),(d,i)->save.accept(field.getText().toString().trim())).create());
    }
    static void remind(BaseFragment host,MessageObject obj){
        var k=key(obj);var ctx=host.getContext();
        String[] labels={getString(R.string.NormaInHour),getString(R.string.NormaEvening),getString(R.string.NormaTomorrow),getString(R.string.NormaCustomTime),getString(R.string.NormaCancelAlarm)};
        host.showDialog(new AlertDialog.Builder(ctx).setTitle(getString(R.string.NormaRemind)).setItems(labels,(dialog,i)->{
            Calendar c=Calendar.getInstance();c.set(Calendar.SECOND,0);c.set(Calendar.MILLISECOND,0);
            if(i==4){save(host,k,null,0L);return;}
            if(Build.VERSION.SDK_INT>=33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                host.getParentActivity().requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},7318);
            if(i==3){
                new DatePickerDialog(ctx,(v,y,m,d)->new TimePickerDialog(ctx,(t,h,min)->{
                    c.set(y,m,d,h,min);
                    if(c.getTimeInMillis()>System.currentTimeMillis())save(host,k,null,c.getTimeInMillis()/1000);
                    else Toast.makeText(ctx,getString(R.string.NormaFuture),Toast.LENGTH_SHORT).show();
                },c.get(Calendar.HOUR_OF_DAY),c.get(Calendar.MINUTE),true).show(),c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH)).show();return;
            }
            if(i==0)c.add(Calendar.HOUR_OF_DAY,1);
            else {
                c.set(Calendar.HOUR_OF_DAY,i==1?19:9);c.set(Calendar.MINUTE,0);
                if(i==2 || c.getTimeInMillis()<=System.currentTimeMillis())c.add(Calendar.DATE,1);
            }
            save(host,k,null,c.getTimeInMillis()/1000);
        }).create());
    }
    static void schedule(Context ctx,MemoStore.Key k,long seconds){
        Intent action=new Intent(ctx,Notes.class).setAction("app.normagram.REMIND")
                .setData(Uri.parse("normagram-alarm://local/"+k.account()+"/"+k.dialog()+"/"+k.id()))
                .putExtra("owner",k.account()).putExtra("dialog",k.dialog()).putExtra("mid",k.id());
        var alarm=PendingIntent.getBroadcast(ctx,0,action,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        AlarmManager manager=(AlarmManager)ctx.getSystemService(Context.ALARM_SERVICE);
        if(seconds==0)manager.cancel(alarm);
        else if(Build.VERSION.SDK_INT>=23)manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,seconds*1000,alarm);
        else manager.set(AlarmManager.RTC_WAKEUP,seconds*1000,alarm);
    }
    @Override public void onReceive(Context context,Intent intent){
        var pending=goAsync();
        ApplicationLoader.postInitApplication();
        Utilities.globalQueue.postRunnable(()->{
            try{
                Memo.read(db->{
                    if(Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())){
                        try(var c=db.db.rawQuery("SELECT account,dialog,mid,remind_at FROM message_notes WHERE remind_at>0",null)){
                            while(c.moveToNext())schedule(context,new MemoStore.Key(c.getLong(0),c.getLong(1),c.getInt(2)),c.getLong(3));
                        }
                    }else{
                        var k=new MemoStore.Key(intent.getLongExtra("owner",0),intent.getLongExtra("dialog",0),intent.getIntExtra("mid",0));
                        try(var c=db.db.rawQuery("SELECT remind_at FROM message_notes WHERE "+MATCH,k.args())){
                            if(c.moveToFirst() && c.getLong(0)>0 && c.getLong(0)<=System.currentTimeMillis()/1000){
                                deliver(context,k);write(db,k,null,0L);
                            }
                        }
                    }
                    return true;
                },false);
            }finally{pending.finish();}
        });
    }
    static void deliver(Context ctx,MemoStore.Key k){
        int slot=0;
        while(slot<UserConfig.MAX_ACCOUNT_COUNT && Memo.account(slot)!=k.account())slot++;
        if(k.account()==0 || slot==UserConfig.MAX_ACCOUNT_COUNT)return;
        var manager=(NotificationManager)ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(new NotificationChannel(CHANNEL,getString(R.string.NormaRemind),NotificationManager.IMPORTANCE_DEFAULT));
        var n=new androidx.core.app.NotificationCompat.Builder(ctx,CHANNEL).setSmallIcon(Look.badge())
                .setContentTitle("Normagram").setContentText(getString(R.string.NormaAlarmBody))
                .setContentIntent(open(ctx,slot,k)).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build();
        manager.notify(k.account()+"/"+k.dialog()+"/"+k.id(),1,n);
    }
    static PendingIntent open(Context ctx,int slot,MemoStore.Key k){
        Intent open=new Intent(ctx,LaunchActivity.class).setAction("com.tmessages.openchat.reminder."+k.account()+"."+k.dialog()+"."+k.id())
                .putExtra("currentAccount",slot).putExtra("message_id",k.id()).putExtra("memo_owner",k.account())
                .putExtra(k.dialog()>0?"userId":"chatId",Math.abs(k.dialog())).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(ctx,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
}
