package org.telegram.memo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.media.ThumbnailUtils;
import android.provider.MediaStore;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.core.widget.NestedScrollView;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.ActionBar.BaseFragment;

import java.io.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.WeakHashMap;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

public final class EditSheet {
    private static final int SAVE = 8621;
    private record Export(long account, File file) {}
    private static final WeakHashMap<BaseFragment,Export> pending=new WeakHashMap<>();

    private record Item(int date, String text, TLRPC.Message message, String filename, File file, File thumb) {}
    private final BaseFragment host;
    private final Context context;
    private final List<Item> versions;
    private final List<List<WordChanges.Run>> changes;
    private final boolean allowCopy, missing;
    private final HashSet<Integer> expanded=new HashSet<>();
    private final LinearLayout rows;
    private final NestedScrollView scroll;
    private final TextView diff, full;
    private boolean showChanges=true;
    private int limit=20;

    static String title(int count) { return LocaleController.formatString(R.string.NormaEditCount,count); }

    static void open(BaseFragment host,MessageObject obj) {
        int slot=host.getCurrentAccount();
        var key=new MemoStore.Key(Memo.account(slot),obj.getDialogId(),obj.getId());
        boolean allowCopy=!(host instanceof ChatActivity chat && chat.isPeerNoForwards()) && !obj.messageOwner.noforwards && !obj.isSecretMedia();
        var current=obj.messageOwner;
        host.getMessagesStorage().getStorageQueue().postRunnable(()->{
            List<MemoStore.Version> saved=Memo.read(db->db.versions(key),List.of());
            if (saved.isEmpty()) return;
            List<Item> items=new ArrayList<>();
            String now=EditContent.attachment(current);
            File file=now.isEmpty()?null:FileLoader.getInstance(slot).getPathToMessage(current);
            if (file!=null && !file.isFile() && !TextUtils.isEmpty(current.attachPath)) file=new File(current.attachPath);
            items.add(new Item(Math.max(current.date,current.edit_date),current.message==null?"":current.message,current,
                    MemoMedia.filename(current),file,null));
            for (int i=saved.size()-1;i>=0;i--) {
                var row=saved.get(i);
                TLRPC.Message message=null;
                if (row.data()!=null) {
                    try { message=MemoSnapshot.decode(row.data(),key.account()); }
                    catch (RuntimeException e) { FileLog.e(e); }
                }
                File media=null,thumb=null;
                if (row.attachment()!=null && row.attachment().matches("[pd]-?[0-9]+")) {
                    media=MemoMedia.version(key,row.attachment(),false);
                    thumb=MemoMedia.version(key,row.attachment(),true);
                }
                items.add(new Item(row.date(),row.text(),message,row.filename(),media,thumb));
            }
            Utilities.globalQueue.postRunnable(()->{
                List<List<WordChanges.Run>> changes=new ArrayList<>();
                for (int i=0;i+1<items.size();i++)
                    changes.add(WordChanges.compare(items.get(i+1).text,items.get(i).text));
                AndroidUtilities.runOnUIThread(()->{
                    if (host.getParentActivity()==null || key.account()!=Memo.account(slot)) return;
                    obj.memoEdits=saved.size();
                    new EditSheet(host,items,changes,allowCopy,current.date>0 && saved.get(0).date()>current.date);
                });
            });
        });
    }

    private EditSheet(BaseFragment host,List<Item> versions,List<List<WordChanges.Run>> changes,boolean allowCopy,boolean missing) {
        this.host=host;
        this.context=host.getContext();
        this.versions=versions;
        this.changes=changes;
        this.allowCopy=allowCopy;
        this.missing=missing;
        LinearLayout root=column();
        TextView title=text(title(versions.size()-1),19,Theme.key_dialogTextBlack);
        title.setTypeface(AndroidUtilities.bold());
        root.addView(title);
        LinearLayout modes=new LinearLayout(context);
        diff=button(getString(R.string.NormaEditDiff),()->{ showChanges=true; render(); });
        full=button(getString(R.string.NormaEditFull),()->{ showChanges=false; render(); });
        for (var view:new TextView[]{diff,full}) modes.addView(view,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(modes);
        scroll=new NestedScrollView(context);
        rows=column();
        scroll.addView(rows,new FrameLayout.LayoutParams(-1,-2));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        FrameLayout wrapper=new FrameLayout(context);
        wrapper.addView(root,new FrameLayout.LayoutParams(-1,(int)(AndroidUtilities.displaySize.y*.72f)));
        render();
        BottomSheet sheet=new BottomSheet.Builder(context).setCustomView(wrapper).create();
        sheet.setCanDismissWithSwipe(false);
        sheet.setAllowNestedScroll(true);
        host.showDialog(sheet);
    }

    private LinearLayout column() {
        LinearLayout layout=new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView text(CharSequence value,int size,int color) {
        TextView view=new TextView(context);
        view.setTextSize(size);
        view.setTextColor(Theme.getColor(color));
        view.setPadding(dp(20),dp(8),dp(20),dp(8));
        view.setText(value);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView button(String label,Runnable action) {
        TextView view=text(label,15,Theme.key_dialogTextBlue);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(48));
        view.setBackground(Theme.getSelectorDrawable(false));
        view.setOnClickListener(v->action.run());
        return view;
    }

    private void render() {
        int y=scroll.getScrollY();
        rows.removeAllViews();
        diff.setAlpha(showChanges?1f:.6f);
        full.setAlpha(showChanges?.6f:1f);
        diff.setSelected(showChanges);
        full.setSelected(!showChanges);
        diff.setTypeface(showChanges?AndroidUtilities.bold():Typeface.DEFAULT);
        full.setTypeface(!showChanges?AndroidUtilities.bold():Typeface.DEFAULT);
        row(0);
        int i=1;
        while (i<Math.min(limit,versions.size())) {
            int start=i++;
            while (i<Math.min(limit,versions.size()) && versions.get(start).date-versions.get(i).date<=60) i++;
            if (i-start>1) {
                boolean visible=expanded.contains(start);
                rows.addView(button((visible?"▴  ":"▾  ")+getString(R.string.NormaEditGroup)+" ("+(i-start)+")",()->{
                    if (!expanded.remove(start)) expanded.add(start);
                    render();
                }));
                if (!visible) { row(start); continue; }
            }
            for (int k=start;k<i;k++) row(k);
        }
        if (limit<versions.size()) rows.addView(button(getString(R.string.NormaEditOlder),()->{limit+=20;render();}));
        else if (missing) rows.addView(text(getString(R.string.NormaEditMissing),14,Theme.key_dialogTextGray));
        scroll.post(()->scroll.scrollTo(0,y));
    }

    private void row(int index) {
        Item item=versions.get(index);
        View line=new View(context);
        line.setBackgroundColor(Theme.getColor(Theme.key_divider));
        rows.addView(line,-1,1);
        LinearLayout header=new LinearLayout(context);
        String label=(index==0?getString(R.string.NormaEditCurrent)+"\n":"")+MessageInfo.date(item.date);
        TextView date=text(label,14,index==0?Theme.key_dialogTextBlue:Theme.key_dialogTextGray);
        header.addView(date,new LinearLayout.LayoutParams(0,-2,1));
        if (allowCopy && !item.text.isEmpty()) header.addView(button(getString(R.string.Copy),()->{
            if (AndroidUtilities.addToClipboard(item.text)) toast(R.string.NormaInfoCopied);
        }));
        rows.addView(header);
        if (!TextUtils.isEmpty(item.filename)) {
            LinearLayout media=new LinearLayout(context);
            media.setGravity(Gravity.CENTER_VERTICAL);
            ImageView thumb=new ImageView(context);
            thumb.setImageResource(R.drawable.msg_input_attach2);
            thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            var params=new LinearLayout.LayoutParams(dp(76),dp(76));
            params.setMargins(dp(20),dp(8),0,dp(8));
            media.addView(thumb,params);
            boolean present=item.file!=null && item.file.isFile();
            media.addView(text(item.filename+(present?"":"\n"+getString(R.string.NormaInfoMissing)),14,Theme.key_dialogTextBlack),
                    new LinearLayout.LayoutParams(0,-2,1));
            rows.addView(media);
            if (allowCopy && present) rows.addView(button(getString(R.string.NormaEditSave),()->save(item)));
            Utilities.globalQueue.postRunnable(()->{
                Bitmap bitmap=thumbnail(item);
                if (bitmap!=null) AndroidUtilities.runOnUIThread(()->{
                    if (thumb.isAttachedToWindow()) {
                        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        thumb.setImageBitmap(bitmap);
                    }
                });
            });
        }
        CharSequence body=body(index);
        if (body.length()>0 || TextUtils.isEmpty(item.filename)) {
            var content=text(body.length()>0?body:getString(R.string.NormaEditEmpty),16,Theme.key_dialogTextBlack);
            content.setTextIsSelectable(allowCopy);
            rows.addView(content);
        }
    }

    private SpannableStringBuilder formatted(Item item) {
        var result=new SpannableStringBuilder(item.text);
        if (item.message!=null && item.message.entities!=null)
            MessageObject.addEntitiesToText(result,new ArrayList<>(item.message.entities),false,true,false,false);
        return result;
    }

    private CharSequence body(int index) {
        var value=formatted(versions.get(index));
        if (!showChanges || index>=changes.size()) return value;
        var before=formatted(versions.get(index+1));
        var result=new SpannableStringBuilder();
        int previous=0;
        for (var run:changes.get(index)) {
            if (previous*run.kind()<0) result.append(" → ");
            previous=run.kind();
            boolean removed=run.kind()<0;
            int start=result.length();
            result.append(removed?before:value,run.start(),run.end());
            if (run.kind()==0) continue;
            int color=removed ? 0x55ed4f53 : 0x5540c882;
            result.setSpan(new BackgroundColorSpan(color),start,result.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (removed) result.setSpan(new StrikethroughSpan(),start,result.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return result;
    }

    static Bitmap thumbnail(TLRPC.Message message,File file) {
        return thumbnail(new Item(0,"",message,"",file,null));
    }

    private static Bitmap thumbnail(Item item) {
        try {
            File source=item.thumb!=null && item.thumb.isFile()?item.thumb:item.file;
            if (source!=null && source.isFile()) {
                boolean video=source==item.file && item.message!=null && item.message.media!=null &&
                        item.message.media.document!=null && MessageObject.isVideoDocument(item.message.media.document);
                if (video) {
                    Bitmap frame=ThumbnailUtils.createVideoThumbnail(source.getPath(),MediaStore.Video.Thumbnails.MINI_KIND);
                    if (frame!=null) return frame;
                }
                BitmapFactory.Options options=new BitmapFactory.Options();
                options.inSampleSize=1;
                options.inJustDecodeBounds=true;
                BitmapFactory.decodeFile(source.getPath(),options);
                if (options.outWidth>0 && options.outHeight>0) {
                    while (Math.max(options.outWidth,options.outHeight)/options.inSampleSize>320) options.inSampleSize*=2;
                    options.inJustDecodeBounds=false;
                    Bitmap bitmap=BitmapFactory.decodeFile(source.getPath(),options);
                    if (bitmap!=null) return bitmap;
                }
            }
            if (item.message==null || EditContent.attachment(item.message).isEmpty()) return null;
            var media=item.message.media;
            var sizes=media.document!=null?media.document.thumbs:media.photo.sizes;
            if (sizes!=null) for (var size:sizes) {
                if (size.bytes==null || size.bytes.length==0) continue;
                if (size instanceof TLRPC.TL_photoStrippedSize) return ImageLoader.getStrippedPhotoBitmap(size.bytes,null);
                if (size instanceof TLRPC.TL_photoCachedSize) return BitmapFactory.decodeByteArray(size.bytes,0,size.bytes.length);
            }
        } catch (RuntimeException e) { FileLog.e(e); }
        return null;
    }

    private void save(Item item) {
        saveFile(host,item.file,item.filename);
    }

    static void saveFile(BaseFragment host,File file,String filename) {
        pending.put(host,new Export(Memo.account(host.getCurrentAccount()),file));
        host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,filename),SAVE);
    }

    public static boolean saved(BaseFragment host,int code,int result,Intent data) {
        if (code!=SAVE) return false;
        var request=pending.remove(host);
        if (request==null || result!=Activity.RESULT_OK || data==null || data.getData()==null ||
                request.account!=Memo.account(host.getCurrentAccount())) return true;
        Utilities.globalQueue.postRunnable(()->{
            try (var input=new FileInputStream(request.file);
                 var output=ApplicationLoader.applicationContext.getContentResolver().openOutputStream(data.getData())) {
                if (output==null) throw new IOException();
                byte[] buffer=new byte[65536];
                for (int n;(n=input.read(buffer))!=-1;) output.write(buffer,0,n);
                AndroidUtilities.runOnUIThread(()->toast(R.string.NormaDone));
            } catch (IOException|SecurityException e) { AndroidUtilities.runOnUIThread(()->toast(R.string.NormaFailed)); }
        });
        return true;
    }

    private static void toast(int label) {
        Toast.makeText(ApplicationLoader.applicationContext,getString(label),Toast.LENGTH_SHORT).show();
    }
}
