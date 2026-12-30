package org.telegram.memo;

import android.content.Context;
import android.graphics.Rect;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.ChatActivity;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.function.Consumer;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

public final class MessageInfo {
    static String date(long seconds) {
        if (seconds <= 0) return getString(R.string.NormaUnknownTime);
        return formatString(R.string.NormaTimestamp,LocaleController.formatDateChat(seconds,true),clock(seconds));
    }

    private static String clock(long seconds) {
        return new SimpleDateFormat(LocaleController.is24HourFormat ? "HH:mm:ss" : "h:mm:ss a",
                LocaleController.getInstance().getCurrentLocale()).format(seconds*1000L);
    }

    private static String duration(long seconds) {
        StringBuilder text = new StringBuilder();
        long[] units = {86400,3600,60,1};
        int[] labels = {R.string.NormaDaysShort,R.string.NormaHoursShort,R.string.NormaMinutesShort,R.string.NormaSecondsShort};
        for (int i=0;i<units.length;i++) {
            long n = seconds/units[i];
            seconds %= units[i];
            if (n == 0 && (i != 3 || text.length()>0)) continue;
            if (text.length()>0) text.append(' ');
            text.append(formatString(labels[i],n));
        }
        return text.toString();
    }

    static String hint(MemoStore.Deletion event,int sent) {
        if (event == null || event.deletedAt() <= 0) return getString(R.string.NormaUnknownDeletion);
        long at = event.deletedAt();
        if ("found".equals(event.deletedHow())) {
            long after = event.deletedAfter();
            if (after <= 0 || after >= at) return formatString(R.string.NormaDeletionFound,date(at));
            boolean same = android.text.format.DateUtils.isToday(at*1000L) && android.text.format.DateUtils.isToday(after*1000L);
            return formatString(R.string.NormaDeletionBetween,same ? clock(after) : date(after),same ? clock(at) : date(at));
        }
        if (!"live".equals(event.deletedHow())) return getString(R.string.NormaUnknownDeletion);
        return sent > 0 && at >= sent ? formatString(R.string.NormaDeletionLife,date(at),duration(at-sent)) :
                formatString(R.string.NormaDeletionAt,date(at));
    }

    private static void load(MessageObject message, Consumer<MemoStore.Deletion> deliver) {
        int slot = message.currentAccount;
        var key = new MemoStore.Key(Memo.account(slot),message.getDialogId(),message.getId());
        MessagesStorage.getInstance(slot).getStorageQueue().postRunnable(() -> {
            var event = Memo.read(db -> db.deletion(key),null);
            AndroidUtilities.runOnUIThread(() -> {
                if (key.account()!=Memo.account(slot) || !message.memoDeleted) return;
                message.memoDeletedAt=event==null || event.deletedHow()==null || !"live".equals(event.deletedHow())?0:event.deletedAt();
                message.memoDeletionHint = hint(event,message.messageOwner.date);
                deliver.accept(event);
            });
        });
    }

    static void loadHint(MessageObject message) { load(message,event -> {}); }

    public static final class MarkTouch {
        private MessageObject pressed;
        private boolean history;
        private float downX,downY;

        public boolean handle(ChatMessageCell cell, MotionEvent event,float x,float y,StaticLayout layout) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                pressed = null;
                if (layout==null || layout.getLineCount()==0) return false;
                CharSequence text=layout.getText();
                float trash=Float.NaN;
                if (text instanceof android.text.Spanned spans) {
                    TrashSpan[] marks=spans.getSpans(0,text.length(),TrashSpan.class);
                    if (marks.length>0) trash=x+(layout.getPrimaryHorizontal(spans.getSpanStart(marks[0]))+
                            layout.getPrimaryHorizontal(spans.getSpanEnd(marks[0])))*.5f;
                }
                float edit=Float.NaN;
                if (cell.getMessageObject().memoEdits>0) {
                    String label=ChatOptions.on("edited_mark") ? "✎" : getString(R.string.EditedMessage);
                    int start=text.toString().indexOf(label);
                    if (start>=0) edit=x+(layout.getPrimaryHorizontal(start)+layout.getPrimaryHorizontal(start+label.length()))*.5f;
                }
                downX=event.getX();
                downY=event.getY();
                if (Math.abs(downY-y-layout.getLineBottom(0)*.5f)>dp(24)) return false;
                history=!Float.isNaN(edit) && (Float.isNaN(trash) || Math.abs(downX-edit)<Math.abs(downX-trash));
                float center=history?edit:trash;
                if (Float.isNaN(center) || Math.abs(downX-center)>dp(24)) return false;
                pressed = cell.getMessageObject();
                return true;
            }
            if (pressed == null) return false;
            if (action==MotionEvent.ACTION_CANCEL || pressed!=cell.getMessageObject() ||
                    Math.hypot(event.getX()-downX,event.getY()-downY)>android.view.ViewConfiguration.get(cell.getContext()).getScaledTouchSlop()) {
                pressed = null;
                return false;
            }
            if (action==MotionEvent.ACTION_UP) {
                MessageObject target=pressed;
                pressed=null;
                if (history) {
                    if (org.telegram.ui.LaunchActivity.getSafeLastFragment() instanceof ChatActivity chat &&
                            chat.getCurrentAccount()==target.currentAccount) EditSheet.open(chat,target);
                    return true;
                }
                load(target, eventInfo -> {
                    if (cell.isAttachedToWindow() && cell.getMessageObject()==target) popup(cell,target.memoDeletionHint);
                });
            }
            return true;
        }
    }

    static void popup(ChatMessageCell cell,String hint) {
        TextView text = new TextView(cell.getContext());
        text.setText(hint);
        text.setTextSize(15);
        text.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        text.setBackground(Theme.createRoundRectDrawable(dp(12),Theme.getColor(Theme.key_dialogBackground)));
        text.setPadding(dp(16),dp(12),dp(16),dp(12));
        text.setGravity(Gravity.CENTER);
        Rect area = new Rect();
        cell.getWindowVisibleDisplayFrame(area);
        int width = Math.min(dp(360),area.width()-dp(24));
        if (width<=0) return;
        text.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED);
        int height = text.getMeasuredHeight();
        int[] position = new int[2];
        cell.getLocationOnScreen(position);
        int top = position[1]-height-dp(6);
        if (top<area.top) top=position[1]+cell.getHeight()+dp(6);
        if (top+height>area.bottom) {
            cell.announceForAccessibility(hint);
            new AlertDialog.Builder(cell.getContext()).setMessage(hint).setPositiveButton(getString(R.string.OK),null).show();
            return;
        }
        PopupWindow popup = new PopupWindow(text,width,height,false);
        popup.setElevation(dp(6));
        popup.setOutsideTouchable(true);
        text.setOnClickListener(v -> popup.dismiss());
        popup.showAtLocation(cell,Gravity.TOP|Gravity.LEFT,area.centerX()-width/2,top);
        text.announceForAccessibility(hint);
        AndroidUtilities.runOnUIThread(popup::dismiss,5000);
    }

    static void open(ChatActivity host,MessageObject message) {
        load(message,event->{
            if (host.getParentActivity()!=null) present(host,message,details(host,message,event).create());
        });
    }

    static void present(ChatActivity host,MessageObject message,AlertDialog dialog) {
        message.memoTranslucent = false;
        if (host.getChatListView()!=null) host.getChatListView().invalidateViews();
        Runnable restore = () -> {
            message.memoTranslucent = message.memoDeleted && Memo.settings().translucent();
            if (host.getChatListView()!=null) host.getChatListView().invalidateViews();
        };
        if (host.showDialog(dialog,ignored->restore.run())==null) restore.run();
    }

    private final LinearLayout rows;
    private final StringBuilder all = new StringBuilder();

    private MessageInfo(Context context) {
        rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
    }

    private void copy(String text) {
        if (AndroidUtilities.addToClipboard(text))
            Toast.makeText(rows.getContext(),getString(R.string.NormaInfoCopied),Toast.LENGTH_SHORT).show();
    }

    private void section(int title) {
        TextView header = new TextView(rows.getContext());
        header.setText(getString(title));
        header.setTextColor(Theme.getColor(Theme.key_dialogTextBlue));
        header.setTextSize(15);
        header.setPadding(dp(24),dp(16),dp(24),dp(4));
        rows.addView(header,-1,-2);
        if (all.length()>0) all.append('\n');
        all.append(header.getText()).append('\n');
    }

    private void row(int label,String value) { row(getString(label),value); }

    private void row(String label,String value) {
        if (TextUtils.isEmpty(value)) return;
        TextView cell = new TextView(rows.getContext());
        cell.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        cell.setTextSize(16);
        var text=new android.text.SpannableString(label+"\n"+value);
        text.setSpan(new android.text.style.ForegroundColorSpan(Theme.getColor(Theme.key_dialogTextGray)),0,label.length(),0);
        text.setSpan(new android.text.style.RelativeSizeSpan(.85f),0,label.length(),0);
        cell.setText(text);
        cell.setMinHeight(dp(48));
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(dp(24),dp(8),dp(24),dp(8));
        cell.setBackground(Theme.getSelectorDrawable(false));
        cell.setOnClickListener(v->copy(value));
        rows.addView(cell,-1,-2);
        all.append(cell.getText()).append('\n');
    }

    static AlertDialog.Builder details(BaseFragment host,MessageObject obj,MemoStore.Deletion event) {
        MessageInfo info = new MessageInfo(host.getContext());
        info.populate(obj,event);
        return new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaMessageTools)).setView(info.rows)
                .setNegativeButton(getString(R.string.Close),null)
                .setPositiveButton(getString(R.string.NormaInfoAll),(d,i)->info.copy(info.all.toString()));
    }

    private void populate(MessageObject obj,MemoStore.Deletion event) {
        var msg = obj.messageOwner;
        section(R.string.NormaInfoTimes);
        row(R.string.NormaInfoSent,date(msg.date));
        if (msg.edit_date>0) row(R.string.NormaInfoEdited,date(msg.edit_date));
        if (msg.fwd_from!=null && msg.fwd_from.date>0) row(R.string.NormaInfoForwarded,date(msg.fwd_from.date));
        if (obj.memoDeleted) {
            boolean live=event!=null && event.deletedAt()>0 && "live".equals(event.deletedHow());
            if (live) {
                row(R.string.MemoDeleted,date(event.deletedAt()));
                if (msg.date>0 && event.deletedAt()>=msg.date) row(R.string.NormaInfoLife,duration(event.deletedAt()-msg.date));
            } else if (event!=null && "found".equals(event.deletedHow())) {
                row(R.string.NormaInfoInterval,hint(event,msg.date));
            } else row(R.string.MemoDeleted,getString(R.string.NormaUnknownTime));
            if (!msg.out && event!=null && event.readState()!=null)
                row(R.string.NormaInfoRead,getString((event.readState()&1)!=0?R.string.NormaInfoYes:R.string.NormaInfoNo));
        }
        if (obj.memoExpiredAt>0) row(R.string.NormaGoneAt,date(obj.memoExpiredAt));
        String observed = Observed.details(obj.currentAccount,obj);
        if (!observed.isEmpty()) row(R.string.NormaObserved,observed.trim());
        section(R.string.NormaSender);
        row(R.string.NormaInfoName,DialogObject.getName(obj.currentAccount,obj.getSenderId()));
        if (MemoFilter.author(obj)!=0) row("ID",Long.toString(MemoFilter.author(obj)));
        if (event!=null && event.own()) row(R.string.NormaInfoWho,getString(R.string.NormaInfoSelf));
        else if (event!=null && event.actor()>0) {
            var user=MessagesController.getInstance(obj.currentAccount).getUser(event.actor());
            row(R.string.NormaInfoWho,user==null?Long.toString(event.actor()):UserObject.getUserName(user));
        }
        var doc=obj.getDocument();
        var photo=obj.getPhoto();
        if (doc!=null || photo!=null) {
            section(R.string.NormaInfoFile);
            if (doc!=null) {
                row(R.string.NormaInfoName,FileLoader.getDocumentFileName(doc));
                row(R.string.NormaInfoSize,AndroidUtilities.formatFileSize(doc.size));
                row("MIME",doc.mime_type);
                for (var attr : doc.attributes) {
                    if (attr.w>0 && attr.h>0) row(R.string.NormaInfoResolution,attr.w+" × "+attr.h);
                    if (attr.duration>0 && doc.size>0) row(R.string.NormaInfoBitrate,"≈ "+Math.round(doc.size*8./attr.duration/1000)+" kb/s");
                }
                long setId = MessageObject.getStickerSetId(doc);
                if (setId>0) {
                    var set=MediaDataController.getInstance(obj.currentAccount).getStickerSetById(setId);
                    row(R.string.NormaInfoPack,set==null ? Long.toString(setId) : set.set.title+" · "+setId);
                }
            } else {
                row(R.string.NormaInfoName,obj.getFileName());
                row("MIME","image/jpeg");
                var size=FileLoader.getClosestPhotoSizeWithSize(photo.sizes,AndroidUtilities.getPhotoSize(true));
                if (size!=null) {
                    row(R.string.NormaInfoResolution,size.w+" × "+size.h);
                    if (size.size>0) row(R.string.NormaInfoSize,AndroidUtilities.formatFileSize(size.size));
                }
            }
            File file = obj.memoDeleted ? MemoMedia.file(new MemoStore.Key(Memo.account(obj.currentAccount),obj.getDialogId(),obj.getId())) :
                    FileLoader.getInstance(obj.currentAccount).getPathToMessage(msg);
            if (!file.isFile() && !TextUtils.isEmpty(msg.attachPath)) file=new File(msg.attachPath);
            if (file.isFile()) row(R.string.NormaInfoPath,file.getAbsolutePath());
            else if (obj.memoDeleted) row(R.string.NormaInfoFile,getString(R.string.NormaInfoMissing));
        }
        section(R.string.NormaInfoTech);
        row(R.string.NormaMessage,Integer.toString(obj.getId()));
        row(R.string.NormaChat,Long.toString(MemoFilter.peer(obj)));
        if (msg.views>0) row(R.string.NormaToolViews,Integer.toString(msg.views));
        int dc=doc!=null ? doc.dc_id : photo!=null ? photo.dc_id : 0;
        if (dc>0) row("DC",Integer.toString(dc));
    }
}
