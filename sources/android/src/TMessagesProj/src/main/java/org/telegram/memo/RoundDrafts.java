package org.telegram.memo;

import java.io.File;
import java.util.HashMap;
import org.telegram.messenger.*;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.*;
import org.telegram.utils.recorder.normagram.RoundVideoSession;

public final class RoundDrafts {
    private record Key(long owner,long peer,long topic){}
    private static final HashMap<Key,RoundVideoSession.Draft> drafts=new HashMap<>();
    private static Key key(ChatActivity chat){
        return new Key(Memo.account(chat.getCurrentAccount()),chat.getDialogId(),chat.getTopicId());
    }
    public static void clean(){
        Utilities.globalQueue.postRunnable(()->{
            File dir=new File(ApplicationLoader.getFilesDirFixed(),"cache");
            File[] stale=dir.listFiles((parent,name)->name.startsWith("norma_draft_") && name.endsWith(".mp4"));
            if(stale!=null)for(File file:stale)file.delete();
        });
    }
    public static void keep(ChatActivity chat){
        var input=chat.getChatActivityEnterView();
        if(input==null || input.isVoiceOnce() || chat.isSecretChat() || key(chat).owner()==0 ||
                !(chat.instantCameraView instanceof InstantCameraView2 camera))return;
        Key id=key(chat);
        camera.detachDraft(draft->{
            var old=drafts.put(id,draft);
            if(old!=null)old.file().delete();
        });
    }
    public static void offer(ChatActivity chat,Runnable prepare){
        Key id=key(chat);
        var draft=drafts.get(id);
        if(draft==null)return;
        if(!draft.file().isFile()){drafts.remove(id);return;}
        AndroidUtilities.runOnUIThread(()->{
            if(chat.isPaused() || chat.getParentActivity()==null || drafts.get(id)!=draft)return;
            BulletinFactory.of(chat).createSimpleBulletin(R.raw.roundcamera_flip,LocaleController.getString(R.string.NormaRoundDraft),
                    LocaleController.getString(R.string.Restore),()->{
                var input=chat.getChatActivityEnterView();
                if(!id.equals(key(chat)) || input==null || input.isRecordingAudioVideo() || input.hasAudioToSend() ||
                        drafts.get(id)!=draft || !draft.file().isFile())return;
                prepare.run();
                if(chat.instantCameraView instanceof InstantCameraView2 camera && camera.canRestoreDraft() && input.prepareRoundDraft()){
                    drafts.remove(id);camera.restoreDraft(draft);
                }
            }).show();
        },450);
    }
}
