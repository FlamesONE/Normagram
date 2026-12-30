package org.telegram.memo;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.widget.LinearLayout;
import android.widget.Toast;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;

import java.io.IOException;
import java.util.function.Consumer;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

final class VaultPanel {
    private static final int SAVE=846,OPEN=847,FOLDER=848;
    private interface Job {Runnable run(Runnable check) throws Exception;}

    private final BaseFragment host;
    private final Runnable redraw;
    private String password;

    VaultPanel(BaseFragment host,Runnable redraw) {
        this.host=host;
        this.redraw=redraw;
    }

    private void work(int title,Uri created,Job job) {
        var token=new CancellationSignal();
        var box=new AlertDialog.Builder(host.getContext()).setTitle(getString(title)).setMessage(getString(R.string.NormaVaultBusy))
                .setNegativeButton(getString(R.string.Cancel),(d,i)->token.cancel()).create();
        box.setCanceledOnTouchOutside(false);
        box.setCancelable(false);
        host.showDialog(box);
        VaultJob.queue.postRunnable(()->{
            Runnable done;
            try {
                done=job.run(token::throwIfCanceled);
            } catch (OperationCanceledException e) {
                VaultJob.discard(created);
                done=()->{};
            } catch (Exception e) {
                FileLog.e(e);
                VaultJob.discard(created);
                done=()->say(e instanceof Crypt.WrongPassword?R.string.NormaVaultWrong:e instanceof Vault.NoSpace?R.string.NormaVaultSpace:
                        title==R.string.NormaVaultCheck?R.string.NormaVaultBad:title==R.string.NormaVaultLoad?R.string.NormaVaultUnknown:R.string.NormaVaultFailed);
            }
            Runnable show=done;
            AndroidUtilities.runOnUIThread(()->{
                box.dismiss();
                if (host.getParentActivity()!=null) show.run();
            });
        });
    }

    private void say(int text) {say(getString(text));}

    private void say(String text) {
        host.showDialog(new AlertDialog.Builder(host.getContext()).setMessage(text).setPositiveButton(getString(R.string.OK),null).create());
    }

    private EditTextBoldCursor field(int hint) {
        var field=new EditTextBoldCursor(host.getContext());
        field.setTextSize(16);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setTransformationMethod(PasswordTransformationMethod.getInstance());
        field.setTypeface(android.graphics.Typeface.DEFAULT);
        field.setHintText(getString(hint));
        field.setBackground(Theme.createEditTextDrawable(host.getContext(),true));
        field.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        field.setHintColor(Theme.getColor(Theme.key_dialogTextHint));
        field.setPadding(0,dp(10),0,dp(10));
        return field;
    }

    private void password(int title,String message,boolean repeat,Consumer<String> next) {
        var box=new LinearLayout(host.getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24),0,dp(24),dp(8));
        var first=field(R.string.NormaVaultPassword);
        var second=field(R.string.NormaVaultRepeat);
        box.addView(first,-1,-2);
        if (repeat) box.addView(second,-1,-2);
        var dialog=new AlertDialog.Builder(host.getContext()).setTitle(getString(title)).setMessage(message).setView(box)
                .setNegativeButton(getString(R.string.Cancel),null).setPositiveButton(getString(R.string.Continue),null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=first.getText().toString();
            if (repeat && !value.equals(second.getText().toString())) {
                AndroidUtilities.shakeView(second);
                Toast.makeText(host.getContext(),getString(R.string.NormaVaultMismatch),Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            next.accept(value);
        }));
        host.showDialog(dialog);
    }

    void save() {
        ChatLock.owner(()->password(R.string.NormaVaultSave,getString(R.string.NormaVaultSecret),true,value->{
            password=value;
            host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,"History.normagram"),SAVE);
        }));
    }

    void load() {
        host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),OPEN);
    }

    void check() {
        work(R.string.NormaVaultCheck,null,check->{
            var health=VaultJob.health(check);
            return ()->say(formatString(R.string.NormaVaultHealth,health.records(),health.missing()));
        });
    }

    String weekly() {
        var prefs=ChatLock.local();
        if (prefs.getString(VaultJob.FOLDER,"").isEmpty()) return getString(R.string.NormaOff);
        long last=prefs.getLong(VaultJob.LAST,0);
        if (last==0) return getString(prefs.contains(VaultJob.FAILED)?R.string.NormaVaultMissed:R.string.NormaWeeklyNone);
        return LocaleController.formatDateChat(last/1000)+" · "+AndroidUtilities.formatFileSize(prefs.getLong(VaultJob.SIZE,0));
    }

    void schedule() {
        if (ChatLock.local().getString(VaultJob.FOLDER,"").isEmpty()) {
            ChatLock.owner(()->host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaWeekly)).setMessage(getString(R.string.NormaWeeklyHint))
                    .setNegativeButton(getString(R.string.Cancel),null).setPositiveButton(getString(R.string.NormaWeeklyFolder),(d,i)->folder()).create()));
            return;
        }
        String[] actions={getString(R.string.NormaWeeklyNow),getString(R.string.NormaWeeklyFolder),getString(R.string.NormaWeeklyOff)};
        host.showDialog(new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaWeekly)).setItems(actions,(d,i)->{
            if (i==0) copy();
            else if (i==1) ChatLock.owner(this::folder);
            else {
                VaultJob.folder(null);
                redraw.run();
            }
        }).create());
    }

    private void folder() {host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),FOLDER);}

    private void copy() {
        work(R.string.NormaWeekly,null,check->{
            boolean ok=VaultJob.weekly(check);
            check.run();
            return ()->{
                redraw.run();
                if (!ok) say(R.string.NormaVaultFailed);
            };
        });
    }

    boolean result(int code,int result,Intent data) {
        if (code!=SAVE && code!=OPEN && code!=FOLDER) return false;
        Uri file=result==Activity.RESULT_OK && data!=null?data.getData():null;
        String secret=password;
        password=null;
        if (file==null) return true;
        if (code==FOLDER) {
            VaultJob.folder(file);
            redraw.run();
            copy();
        } else if (code==OPEN) unlock(file);
        else if (secret==null) {
            VaultJob.discard(file);
            say(R.string.NormaVaultFailed);
        } else work(R.string.NormaVaultSave,file,check->{
            try (var out=ApplicationLoader.applicationContext.getContentResolver().openOutputStream(file,"wt")) {
                if (out==null) throw new IOException("Cannot write");
                VaultJob.save(out,secret,check);
            }
            return ()->say(R.string.NormaVaultSaved);
        });
        return true;
    }

    private void unlock(Uri file) {
        work(R.string.NormaVaultLoad,null,check->{
            byte[] head=new byte[64];
            try (var in=ApplicationLoader.applicationContext.getContentResolver().openInputStream(file)) {
                if (in==null) throw new IOException("Cannot read");
                Crypt.fill(in,head,0);
            }
            boolean sealed=Crypt.sealed(head);
            return ()->{
                if (sealed) password(R.string.NormaVaultLoad,getString(R.string.NormaVaultAsk),false,value->read(file,value));
                else read(file,"");
            };
        });
    }

    private void read(Uri file,String secret) {
        work(R.string.NormaVaultLoad,null,check->{
            Vault.Plan plan;
            try (var in=ApplicationLoader.applicationContext.getContentResolver().openInputStream(file)) {plan=VaultJob.open(in,secret,check);}
            var sum=plan.summary();
            return ()->{
                if (sum.added()+sum.files()==0) {
                    clear(plan);
                    say(R.string.NormaVaultSame);
                    return;
                }
                boolean[] go={false};
                var dialog=new AlertDialog.Builder(host.getContext()).setTitle(getString(R.string.NormaVaultLoad))
                        .setMessage(formatString(R.string.NormaVaultSummary,sum.added(),sum.existing(),sum.files()))
                        .setNegativeButton(getString(R.string.Cancel),null).setPositiveButton(getString(R.string.NormaVaultMerge),(d,i)->{
                            go[0]=true;
                            merge(plan);
                        }).create();
                dialog.setOnDismissListener(d->{if (!go[0]) clear(plan);});
                dialog.show();
            };
        });
    }

    private void clear(Vault.Plan plan) {VaultJob.queue.postRunnable(()->VaultJob.remove(plan.source().getParentFile()));}

    private void merge(Vault.Plan plan) {
        work(R.string.NormaVaultLoad,null,check->{
            try {
                var done=VaultJob.merge(plan,check);
                return ()->say(formatString(R.string.NormaVaultDone,done.added(),done.files()));
            } finally {VaultJob.remove(plan.source().getParentFile());}
        });
    }
}
