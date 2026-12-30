package org.telegram.memo;

import android.content.Intent;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import androidx.core.content.FileProvider;
import org.telegram.messenger.*;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.QuoteSpan;
import java.io.*;
import java.util.List;
import static org.telegram.messenger.LocaleController.getString;

final class ArchivedActions {
    static void add(ChatActivity host,MessageObject obj,MemoStore.Key key,List<String> labels,List<Runnable> actions) {
        var chat=key.dialog()<0?host.getMessagesController().getChat(-key.dialog()):null;
        if (host.isPeerNoForwards() || obj.messageOwner.noforwards || obj.isSecretMedia() || obj.messageOwner.ttl>0
                || obj.messageOwner.ttl_period>0 || key.dialog()<0 && (chat==null || chat.min || chat.noforwards)) {
            labels.add(getString(R.string.NormaLogForward));
            actions.add(()->android.widget.Toast.makeText(host.getContext(),getString(R.string.NormaProtectedArchive),1).show());
            return;
        }
        String body=obj.messageOwner.message;
        File file=MemoMedia.file(key);
        if (!TextUtils.isEmpty(body)) {
            if (host.getChatActivityEnterView()!=null) {
                labels.add(getString(R.string.NormaLogQuote));
                actions.add(()->{
                    var field=host.getChatActivityEnterView();
                    var text=new SpannableStringBuilder(body);
                    QuoteSpan.putQuoteToEditable(text,0,text.length(),false);
                    if (field.getFieldText()!=null) text.append(field.getFieldText());
                    field.setFieldText(text);
                    field.openKeyboard();
                });
            }
            labels.add(getString(R.string.Copy));
            actions.add(()->AndroidUtilities.addToClipboard(body));
        }
        if (!TextUtils.isEmpty(body) || file.isFile()) {
            labels.add(getString(R.string.NormaLogForward));
            actions.add(()->forward(host,obj,key,file));
        }
        if (file.isFile()) {
            labels.add(getString(R.string.NormaEditSave));
            actions.add(()->EditSheet.saveFile(host,file,MemoMedia.filename(obj.messageOwner)));
        }
    }

    static void forward(ChatActivity host,MessageObject obj,MemoStore.Key key,File file) {
        var intent=new Intent(Intent.ACTION_SEND).setType("text/plain");
        if (!TextUtils.isEmpty(obj.messageOwner.message)) intent.putExtra(Intent.EXTRA_TEXT,obj.messageOwner.message);
        if (!file.isFile()) {
            host.getParentActivity().startActivity(Intent.createChooser(intent,null));
            return;
        }
        String name=MemoMedia.filename(obj.messageOwner);
        String type=obj.getDocument()!=null?obj.getDocument().mime_type:"image/jpeg";
        Utilities.globalQueue.postRunnable(()->{
            try {
                File dir=new File(ApplicationLoader.getFilesDirFixed(),"cache/"+java.util.UUID.randomUUID());
                if (!dir.mkdirs()) throw new IOException();
                File copy=new File(dir,name.isEmpty() || name.equals(".") || name.equals("..")?"attachment":name);
                if (!AndroidUtilities.copyFile(file,copy)) throw new IOException();
                AndroidUtilities.runOnUIThread(()->{copy.delete();dir.delete();},600000);
                var uri=FileProvider.getUriForFile(ApplicationLoader.applicationContext,ApplicationLoader.getApplicationId()+".provider",copy);
                intent.setType(type==null?"application/octet-stream":type).putExtra(Intent.EXTRA_STREAM,uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                AndroidUtilities.runOnUIThread(()->{
                    if (host.getParentActivity()!=null && key.account()==Memo.account(host.getCurrentAccount()))
                        host.getParentActivity().startActivity(Intent.createChooser(intent,null));
                });
            } catch(Exception e) {FileLog.e(e);}
        });
    }
}
