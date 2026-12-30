package org.telegram.memo;

import android.view.*;
import org.telegram.messenger.*;
import org.telegram.ui.Cells.ChatMessageCell;

public final class VoicePlayback {
    public static boolean next(){return MemoPrefs.data().optBoolean("voice_autoplay",true);}
    static void forget(){positions().edit().clear().apply();}
    public static boolean light(){return MemoPrefs.data().optBoolean("round_light");}
    private static String key(MessageObject obj){
        if(obj==null || obj.getId()<=0 || obj.memoDeleted || obj.memoCopy || obj.isEphemeral() ||
                DialogObject.isEncryptedDialog(obj.getDialogId()) || !(obj.isVoice() || obj.isRoundVideo()))return null;
        long user=Memo.account(obj.currentAccount);
        return user==0?null:user+":"+obj.getDialogId()+":"+obj.getId();
    }
    private static android.content.SharedPreferences positions(){
        return ApplicationLoader.applicationContext.getSharedPreferences("norma_playback",0);
    }
    public static void save(MessageObject obj,boolean end){
        String name=key(obj);if(name==null)return;
        var editor=positions().edit();
        if(end || obj.audioProgress>=.99f || !MemoPrefs.data().optBoolean("voice_resume",true))editor.remove(name);
        else if(obj.audioProgress>0)editor.putFloat(name,obj.audioProgress);
        editor.apply();
    }
    public static boolean remember(MessageObject obj){
        return key(obj)!=null && MemoPrefs.data().optBoolean("voice_resume",true);
    }
    public static void restore(MessageObject obj){
        String name=key(obj);
        if(name!=null && obj.audioProgress==0 && MemoPrefs.data().optBoolean("voice_resume",true))
            obj.audioProgress=positions().getFloat(name,0);
    }
    private MessageObject target;
    private Runnable hold,single;
    private boolean fast,injecting,doubleTap;
    private float speed,x,y;
    private int edge;
    private long tap;
    private MessageObject last;
    public void cancel(){
        release();
        if(single!=null)AndroidUtilities.cancelRunOnUIThread(single);
        single=null;last=null;edge=0;
    }
    private void release(){
        if(hold!=null)AndroidUtilities.cancelRunOnUIThread(hold);
        if(fast)MediaController.getInstance().setPlaybackSpeed(false,speed);
        fast=false;doubleTap=false;hold=null;target=null;
    }
    public boolean active(){return target!=null;}
    public boolean touch(ChatMessageCell cell,MotionEvent event,float left,float right){
        if(injecting)return false;
        var obj=cell.getMessageObject();
        int action=event.getActionMasked();
        var player=MediaController.getInstance();
        if(action==MotionEvent.ACTION_DOWN){
            release();
            if(obj==null || !(obj.isVoice() || obj.isRoundVideo()) || !player.isPlayingMessage(obj) || player.isMessagePaused())return false;
            x=event.getX();y=event.getY();
            if(x<left || x>right || right<=left)return false;
            int side=x<left+(right-left)*.25f?-1:x>right-(right-left)*.25f?1:0;
            if(side!=0 && side==edge && last==obj && event.getEventTime()-tap<ViewConfiguration.getDoubleTapTimeout()){
                cancel();
                target=obj;edge=side;doubleTap=true;
                player.seekToProgress(obj,Math.max(0f,Math.min(1f,obj.audioProgress+side*5f/Math.max(1f,(float)obj.getDuration()))));
                return true;
            }
            last=null;target=obj;edge=side;
            AndroidUtilities.runOnUIThread(hold=()->{
                if(target!=obj || cell.getMessageObject()!=obj || !player.isPlayingMessage(obj) || player.isMessagePaused())return;
                if(edge==0){
                    var cancel=MotionEvent.obtain(0,android.os.SystemClock.uptimeMillis(),MotionEvent.ACTION_CANCEL,x,y,0);
                    injecting=true;cell.onTouchEvent(cancel);injecting=false;cancel.recycle();
                }
                speed=player.getPlaybackSpeed(false);fast=true;player.setPlaybackSpeed(false,2f);
            },300);
            return side!=0;
        }
        if(target==null)return false;
        boolean consumed=fast || edge!=0;
        if(action==MotionEvent.ACTION_UP && !doubleTap && !fast && edge!=0 && obj==target){
            tap=event.getEventTime();last=obj;
            if(obj.isRoundVideo())AndroidUtilities.runOnUIThread(single=()->{
                last=null;single=null;
                if(cell.getMessageObject()==obj && player.isPlayingMessage(obj))player.pauseMessage(obj);
            },ViewConfiguration.getDoubleTapTimeout());
        }
        if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_DOWN ||
                action==MotionEvent.ACTION_MOVE && !fast && Math.hypot(event.getX()-x,event.getY()-y)>AndroidUtilities.dp(10))release();
        return consumed;
    }
}
