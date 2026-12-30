package org.telegram.memo;

import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import java.util.List;
import java.util.function.IntPredicate;
import static org.telegram.messenger.AndroidUtilities.dp;

public final class ArchiveSearch {
    private LinearLayout bar;
    private int position=-1;
    public void hide() {
        if (bar!=null && bar.getParent() instanceof FrameLayout parent) parent.removeView(bar);
        bar=null;
    }

    public void show(ChatActivity host,FrameLayout parent,EditText field,IntPredicate jump) {
        hide();
        int slot=host.getCurrentAccount();
        long owner=Memo.account(slot),peer=host.getDialogId(),topic=host.getTopicId();
        if (parent==null || owner==0 || DialogObject.isEncryptedDialog(peer) || HistoryOptions.on(slot,peer,"hidden")) return;
        LinearLayout row=bar=new LinearLayout(host.getContext());
        position=-1;
        host.getMessagesStorage().getStorageQueue().postRunnable(()->{
            var ids=Memo.read(db->db.ids(owner,peer,topic),List.<Integer>of());
            AndroidUtilities.runOnUIThread(()->{
                if (row!=bar || owner!=Memo.account(slot) || host.getParentActivity()==null || ids.isEmpty()) return;
                row.setGravity(Gravity.CENTER);
                row.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
                var button=new TextView(host.getContext());
                button.setCompoundDrawablesWithIntrinsicBounds(R.drawable.msg_delete,0,0,0);
                int color=Theme.getColor(Theme.key_windowBackgroundWhiteBlueText);
                button.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(color));
                button.setTextColor(color);
                button.setText("  "+ids.size());
                button.setGravity(Gravity.CENTER);
                button.setContentDescription(LocaleController.getString(R.string.NormaArchive)+" "+ids.size());
                row.addView(button,dp(90),dp(48));
                for (int step:new int[]{1,-1}) {
                    TextView arrow=new TextView(host.getContext());
                    arrow.setText(step==1?"↑":"↓");
                    arrow.setTextSize(23);
                    arrow.setTextColor(color);
                    arrow.setGravity(Gravity.CENTER);
                    arrow.setVisibility(View.GONE);
                    arrow.setOnClickListener(v->{
                        position=(position+step+ids.size())%ids.size();
                        button.setText((position+1)+"/"+ids.size());
                        if (!jump.test(ids.get(position))) ArchiveJump.open(host,new ArchiveQuery.Row(
                                new MemoStore.Key(owner,peer,ids.get(position)),0,0,0,"","",false,true));
                    });
                    row.addView(arrow,dp(48),dp(48));
                }
                button.setOnClickListener(v->{
                    boolean active=row.getChildAt(1).getVisibility()==View.VISIBLE;
                    for (int i=1;i<3;i++) row.getChildAt(i).setVisibility(active?View.GONE:View.VISIBLE);
                    if (!active) { position=-1;row.getChildAt(1).performClick(); }
                    else button.setText("  "+ids.size());
                });
                parent.addView(row,new FrameLayout.LayoutParams(-2,dp(48),Gravity.END|Gravity.CENTER_VERTICAL));
                var watcher=new android.text.TextWatcher(){
                    public void beforeTextChanged(CharSequence s,int a,int b,int c){}
                    public void onTextChanged(CharSequence s,int a,int b,int c){row.setVisibility(s.length()==0?View.VISIBLE:View.GONE);}
                    public void afterTextChanged(android.text.Editable s){}
                };
                field.addTextChangedListener(watcher);
                watcher.onTextChanged(field.getText(),0,0,0);
                row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                    public void onViewAttachedToWindow(View v){}
                    public void onViewDetachedFromWindow(View v){field.removeTextChangedListener(watcher);}
                });
            });
        });
    }
}
