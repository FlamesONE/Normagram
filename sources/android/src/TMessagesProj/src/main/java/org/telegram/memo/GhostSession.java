package org.telegram.memo;

import android.content.Context;
import android.widget.Toast;
import org.json.*;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.AlertDialog;
import java.util.*;
import static org.telegram.messenger.LocaleController.getString;

public final class GhostSession {
    private static final Map<String,Long> timers=new HashMap<>();
    private static final Map<Long,Deque<String>> traces=new HashMap<>();
    private static String key(JSONObject root,long owner) {
        return root.optBoolean("ghost_per_account")?Long.toString(owner):"global";
    }
    static long until(JSONObject root,long owner) {
        JSONObject times=root.optJSONObject("ghost_until");
        return times==null?0:times.optLong(key(root,owner));
    }
    static long now() {return System.currentTimeMillis()/1000;}
    static void check(long owner,JSONObject root) {
        long end=until(root,owner);
        if (end<=0) return;
        String id=key(root,owner);
        synchronized (timers) {
            if (Objects.equals(timers.put(id,end),end)) return;
        }
        AndroidUtilities.runOnUIThread(()->{
            synchronized (timers) {if (!timers.remove(id,end)) return;}
            JSONObject current=MemoPrefs.data();
            if (!id.equals(key(current,owner)) || end!=until(current,owner)) return;
            if (now()<end) {check(owner,current);return;}
            set(owner,false,0);
            Toast.makeText(ApplicationLoader.applicationContext,getString(R.string.NormaExpiredGhost),1).show();
        },Math.min(86400,Math.max(0,end-now()))*1000+10);
    }
    static void set(long uid,boolean enabled,long end) {
        synchronized (MemoPrefs.class) {
            try {
                JSONObject root=new JSONObject(MemoPrefs.data().toString());
                String id=key(root,uid);
                JSONObject times=MemoPrefs.child(root,"ghost_until");
                if (enabled && end>0) times.put(id,end); else times.remove(id);
                root.put("ghost_until",times);
                JSONObject profile=new JSONObject(MemoPrefs.profile(root,uid).toString()).put("enabled",enabled);
                if (id.equals("global")) root.put("ghost",profile);
                else root.put("ghost_accounts",MemoPrefs.child(root,"ghost_accounts").put(id,profile));
                MemoPrefs.save(root);
                synchronized (timers) {timers.remove(id);}
                check(uid,root);
            } catch (JSONException e) {FileLog.e(e);}
        }
        refresh();
    }
    static void refresh() {
        AndroidUtilities.runOnUIThread(()->{
            if (org.telegram.ui.LaunchActivity.getSafeLastFragment() instanceof org.telegram.ui.DialogsActivity list)
                list.updateStatus(list.getUserConfig().getCurrentUser(),true);
            if (android.os.Build.VERSION.SDK_INT>=24) GhostTile.refresh();
        });
    }
    static String summary(long uid) {
        JSONObject mode=MemoPrefs.ghost(uid);
        if (!mode.optBoolean("enabled")) return getString(R.string.NormaDisabled);
        ArrayList<String> lines=new ArrayList<>();
        String[] keys={"hide_read","hide_online","hide_story_views","hide_typing"};
        int[] names={R.string.NormaHiddenRead,R.string.NormaHiddenStatus,R.string.NormaHiddenViews,R.string.NormaHiddenTyping};
        for(int i=0;i<keys.length;i++) if(mode.optBoolean(keys[i],true)) lines.add(getString(names[i]));
        return getString(R.string.NormaEnabled)+(lines.isEmpty()?"":"\n"+getString(R.string.NormaHidden)+" · "+android.text.TextUtils.join(", ",lines));
    }
    static String remaining(long uid) {
        long end=until(MemoPrefs.data(),uid);
        if (!MemoPrefs.ghost(uid).optBoolean("enabled")) return getString(R.string.NormaDisabled);
        return end<=0?getString(R.string.NormaForever):getString(R.string.NormaRemaining)+" "+android.text.format.DateUtils.formatElapsedTime(Math.max(0,end-now()));
    }
    public static void panel(int slot,Context context,Runnable changed) {
        long uid=Memo.account(slot);
        String[] names={getString(R.string.NormaHour),getString(R.string.NormaMorning),getString(R.string.NormaForever),
                getString(R.string.NormaExceptions),getString(R.string.NormaTrace),getString(R.string.NormaStopGhost)};
        if (!Ghost.enabled(slot)) names=Arrays.copyOf(names,5);
        new AlertDialog.Builder(context).setTitle(remaining(uid)).setMessage(summary(uid)).setItems(names,(d,i)->{
            if (uid!=Memo.account(slot)) return;
            if (i==3) {rules(slot,uid,context);return;}
            if (i==4) {
                String text;
                synchronized(traces) {text=android.text.TextUtils.join("\n",traces.getOrDefault(uid,new ArrayDeque<>()));}
                new AlertDialog.Builder(context).setTitle(getString(R.string.NormaTrace))
                    .setMessage(text.isEmpty()?getString(R.string.NormaNoTrace):text).setPositiveButton(getString(R.string.Close),null).show();
                return;
            }
            Calendar c=Calendar.getInstance();
            c.set(Calendar.HOUR_OF_DAY,8);c.set(Calendar.MINUTE,0);c.set(Calendar.SECOND,0);
            if (c.getTimeInMillis()<=System.currentTimeMillis()) c.add(Calendar.DAY_OF_MONTH,1);
            set(uid,i!=5,i==0?now()+3600:i==1?c.getTimeInMillis()/1000:0);
            Toast.makeText(context,summary(uid),1).show();
            changed.run();
        }).show();
    }
    private static void rules(int slot,long uid,Context context) {
        JSONObject all=MemoPrefs.child(MemoPrefs.data(),"exclusions");
        ArrayList<Long> ids=new ArrayList<>();
        ArrayList<String> labels=new ArrayList<>();
        for (var it=all.keys();it.hasNext();) {
            String key=it.next();
            if (!key.startsWith(uid+"/")) continue;
            try {
                long n=Long.parseLong(key.substring(key.indexOf('/')+1));
                long peer=n>=281474976710656L?-(n%281474976710656L):n;
                var obj=MessagesController.getInstance(slot).getUserOrChat(peer);
                labels.add(obj instanceof org.telegram.tgnet.TLRPC.User user?UserObject.getUserName(user):
                        obj instanceof org.telegram.tgnet.TLRPC.Chat chat?chat.title:Long.toString(peer));
                ids.add(peer);
            } catch(NumberFormatException ignored) {}
        }
        var b=new AlertDialog.Builder(context).setTitle(getString(R.string.NormaExceptions));
        if(ids.isEmpty()) b.setMessage(getString(R.string.NormaNoRules)).setPositiveButton(getString(R.string.Close),null);
        else b.setItems(labels.toArray(new String[0]),(d,i)->Ghost.exceptions(slot,ids.get(i),context));
        b.show();
    }
    static void record(int slot,long peer,int event) {
        long uid=Memo.account(slot);
        if (uid<=0) return;
        String text=android.text.format.DateFormat.getTimeFormat(ApplicationLoader.applicationContext).format(new Date())+"  "+getString(event)+(peer==0?"":" "+peer);
        synchronized(traces) {
            var history=traces.computeIfAbsent(uid,k->new ArrayDeque<>());
            history.addFirst(text);
            if(history.size()>100) history.removeLast();
        }
    }
    public static void bind(android.widget.TextView view,int slot) {
        if (!Ghost.enabled(slot)) {view.setCompoundDrawablesRelativeWithIntrinsicBounds(0,0,0,0);return;}
        var icon=view.getContext().getDrawable(R.drawable.norma_ghost).mutate();
        icon.setTint(view.getCurrentTextColor());
        view.setCompoundDrawablePadding(AndroidUtilities.dp(5));
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,icon,null);
    }
}
