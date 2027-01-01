package org.telegram.memo;

import android.content.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Cells.*;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.*;
import org.telegram.ui.Stories.recorder.StoryEntry;

import java.io.*;
import java.util.*;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

/** Draws chosen messages with the regular chat cells and saves the result as a picture. */
public final class MessageShot extends BaseFragment {
    private static final int COPY = 1, SAVE = 2, MOST = 50, TALLEST = 8192;
    private static final int[] ICONS = {R.drawable.msg_contact, R.drawable.msg_openprofile, R.drawable.msg_recent, R.drawable.msg_photos};
    private static final int[] LABELS = {R.string.NormaShotNames, R.string.NormaShotAvatars, R.string.NormaShotTime, R.string.NormaShotBg};

    private final List<MessageObject> source;
    private final Drawable wallpaper;
    private final Theme.ResourcesProvider theme;
    private final boolean[] shown = {true, true, true, true};
    private Paper paper;

    private MessageShot(List<MessageObject> source, ChatActivity host) {
        this.source = source;
        wallpaper = host.themeDelegate.getWallpaperDrawable();
        theme = host.getResourceProvider();
        shown[0] = shown[1] = host.getDialogId() < 0;
    }

    public static void open(ChatActivity host, List<MessageObject> chosen) {
        var ready = new ArrayList<MessageObject>();
        for (var obj : chosen) if (allowed(obj)) ready.add(obj);
        ready.sort(Comparator.comparingInt((MessageObject obj) -> obj.messageOwner.date).thenComparingInt(MessageObject::getId));
        if (ready.isEmpty()) BulletinFactory.of(host).createErrorBulletin(getString(R.string.NormaShotClosed)).show();
        else if (ready.size() > MOST) BulletinFactory.of(host).createErrorBulletin(getString(R.string.NormaShotLimit)).show();
        else host.presentFragment(new MessageShot(ready, host));
    }

    static boolean allowed(MessageObject obj) {
        return obj.contentType == org.telegram.ui.Cells.Messages.ChatItemType.MESSAGE && obj.messageOwner != null && !obj.messageOwner.noforwards && !obj.isSecretMedia() && !obj.isEphemeral()
                && !obj.isSponsored() && !DialogObject.isEncryptedDialog(obj.getDialogId())
                && !MessagesController.getInstance(obj.currentAccount).isPeerNoForwards(obj.getDialogId());
    }

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(getString(R.string.NormaToolShot));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
                else save(id == COPY);
            }
        });
        var menu = actionBar.createMenu();
        menu.addItem(COPY, R.drawable.msg_copy).setContentDescription(getString(R.string.Copy));
        menu.addItem(SAVE, R.drawable.msg_download).setContentDescription(getString(R.string.NormaShotSave));

        paper = new Paper(context);
        fill();
        var scroll = new ScrollView(context);
        scroll.addView(paper, -1, -2);
        var root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < LABELS.length; i++) {
            int index = i;
            var cell = new RowIcons.Check(context);
            cell.setIcon(ICONS[i]);
            cell.setTextAndCheck(getString(LABELS[i]), shown[i], i < LABELS.length - 1);
            cell.setBackground(Theme.createSelectorWithBackgroundDrawable(getThemedColor(Theme.key_windowBackgroundWhite), getThemedColor(Theme.key_listSelector)));
            cell.setOnClickListener(v -> {
                shown[index] = !shown[index];
                cell.setChecked(shown[index]);
                if (index == 3) paper.invalidate();
                else fill();
            });
            root.addView(cell, -1, -2);
        }
        return fragmentView = root;
    }

    private void fill() {
        paper.removeAllViews();
        var numbers = new HashMap<Long, Integer>();
        MessageObject before = null;
        for (int i = 0; i < source.size(); i++) {
            var obj = source.get(i);
            var next = i + 1 < source.size() ? source.get(i + 1) : null;
            var cell = new Cell(getContext(), currentAccount, theme);
            cell.isChat = !obj.isOutOwner() && (shown[0] || shown[1]);
            cell.setMessageObject(copy(obj, numbers), null, near(obj, next), near(before, obj), before == null);
            paper.addView(cell, LayoutHelper.createLinear(-1, -2));
            before = obj;
        }
    }

    private static boolean near(MessageObject a, MessageObject b) {
        return a != null && b != null && a.isOutOwner() == b.isOutOwner() && a.getFromChatId() == b.getFromChatId()
                && Math.abs(a.messageOwner.date - b.messageOwner.date) < 300;
    }

    private MessageObject copy(MessageObject obj, Map<Long, Integer> numbers) {
        var message = clone(obj.messageOwner);
        var reply = obj.replyMessageObject;
        if (reply != null && reply != obj && reply.messageOwner != null) message.replyMessage = clone(reply.messageOwner);
        if (!shown[0]) {
            hide(message);
            if (message.replyMessage != null) hide(message.replyMessage);
        }
        var result = new MessageObject(currentAccount, message, true, true);
        result.memoDeleted = obj.memoDeleted;
        result.memoLabel = obj.memoLabel;
        result.memoTranslucent = obj.memoTranslucent;
        result.memoNoTime = !shown[2];
        if (!shown[0]) {
            if (reply != null) result.customReplyName = reply.isOutOwner() ? getString(R.string.FromYou) : name(reply, numbers);
            if (!obj.isOutOwner() && shown[1]) {
                int number = number(obj, numbers);
                var avatar = new AvatarDrawable();
                avatar.setInfo(number, Integer.toString(number), null);
                result.customName = name(obj, numbers);
                result.customAvatarDrawable = avatar;
            } else if (!obj.isOutOwner() && obj.getDialogId() < 0) result.customName = name(obj, numbers);
        }
        return result;
    }

    private static int number(MessageObject obj, Map<Long, Integer> numbers) {
        return numbers.computeIfAbsent(obj.getFromChatId(), id -> numbers.size() + 1);
    }

    private static String name(MessageObject obj, Map<Long, Integer> numbers) {
        return LocaleController.formatString(R.string.NormaShotPerson, number(obj, numbers));
    }

    static TLRPC.Message clone(TLRPC.Message from) {
        var stream = new SerializedData();
        from.serializeToStream(stream);
        var bytes = new SerializedData(stream.toByteArray());
        stream.cleanup();
        var message = TLRPC.Message.TLdeserialize(bytes, bytes.readInt32(true), true);
        bytes.cleanup();
        message.dialog_id = from.dialog_id;
        message.attachPath = from.attachPath;
        message.send_state = from.send_state;
        return message;
    }

    static void hide(TLRPC.Message message) {
        message.fwd_from = null;
        message.flags &= ~4;
        message.via_bot_id = 0;
        message.via_bot_name = null;
        message.post_author = null;
        message.from_rank = null;
        message.from_boosts_applied = 0;
        message.replies = null;
        if (message.reactions != null) message.reactions.recent_reactions.clear();
        if (message.reply_to != null) {
            message.reply_to.reply_from = null;
            message.reply_to.reply_to_peer_id = null;
        }
    }

    private void save(boolean copy) {
        int width = paper.getWidth(), height = paper.getHeight();
        if (width <= 0) return;
        if (height > TALLEST) {
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.NormaShotLimit)).show();
            return;
        }
        Bitmap image;
        try {
            image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            paper.draw(new Canvas(image));
        } catch (OutOfMemoryError | RuntimeException e) {
            FileLog.e(e);
            done(false, copy);
            return;
        }
        var context = ApplicationLoader.applicationContext;
        Utilities.globalQueue.postRunnable(() -> {
            try {
                Uri uri = write(context, image, copy);
                AndroidUtilities.runOnUIThread(() -> {
                    if (copy) ((ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE))
                            .setPrimaryClip(ClipData.newUri(context.getContentResolver(), "Normagram", uri));
                    done(true, copy);
                });
            } catch (IOException | RuntimeException e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> done(false, copy));
            } finally {image.recycle();}
        });
    }

    private static Uri write(Context context, Bitmap image, boolean copy) throws IOException {
        String name = "Normagram-" + System.currentTimeMillis() + ".png";
        if (copy) {
            File folder = new File(ApplicationLoader.getFilesDirFixed(), "cache");
            if (!folder.exists() && !folder.mkdirs()) throw new IOException("Cannot create the picture folder");
            File file = new File(folder, name);
            try (var out = new FileOutputStream(file)) {png(image, out);}
            return FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file);
        }
        var values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        Uri uri = context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Gallery refused the picture");
        try (var out = context.getContentResolver().openOutputStream(uri)) {png(image, out);}
        return uri;
    }

    private static void png(Bitmap image, OutputStream out) throws IOException {
        if (out == null || !image.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Cannot write the picture");
    }

    private void done(boolean success, boolean copy) {
        if (getParentActivity() == null) return;
        var bulletin = BulletinFactory.of(this);
        if (!success) bulletin.createErrorBulletin(getString(R.string.NormaFailed)).show();
        else if (copy) bulletin.createCopyBulletin(getString(R.string.NormaShotCopied)).show();
        else BulletinFactory.createSaveToGalleryBulletin(this, false, theme).show();
    }

    private final class Paper extends LinearLayout {
        Paper(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setWillNotDraw(false);
            setPadding(0, dp(8), 0, dp(8));
        }
        @Override public boolean onInterceptTouchEvent(MotionEvent event) {return true;}
        @Override protected void onDraw(Canvas canvas) {
            if (shown[3]) StoryEntry.drawBackgroundDrawable(canvas, wallpaper, getWidth(), getHeight());
        }
    }

    private final class Cell extends ChatMessageCell {
        Cell(Context context, int account, Theme.ResourcesProvider theme) {
            super(context, account, false, null, theme);
        }
        @Override protected void dispatchDraw(Canvas canvas) {
            var avatar = getAvatarImage();
            if (shown[1] && isChat && !isPinnedBottom() && avatar != null && avatar.getImageHeight() != 0) {
                avatar.setImageCoords(avatar.getImageX(), getMeasuredHeight() - avatar.getImageHeight() - dp(4), avatar.getImageWidth(), avatar.getImageHeight());
                avatar.setRoundRadius((int) (avatar.getImageHeight() / 2f));
                avatar.draw(canvas);
            }
            super.dispatchDraw(canvas);
        }
    }
}
