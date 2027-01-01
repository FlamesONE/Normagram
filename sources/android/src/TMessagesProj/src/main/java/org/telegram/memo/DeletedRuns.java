package org.telegram.memo;

import org.telegram.ui.Cells.Messages.ChatItemType;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.Theme;
import java.util.*;
import static org.telegram.messenger.AndroidUtilities.dp;

public final class DeletedRuns {
    public static final int TYPE=ChatItemType.DELETED_RUN.viewType();
    private final Set<Integer> expanded=new HashSet<>();
    private final Map<MessageObject,List<MessageObject>> folded=new IdentityHashMap<>();

    public void update(List<MessageObject> messages) {
        folded.clear();
        boolean fold=ChatOptions.on("collapse_deleted");
        for (int start=0;start<messages.size();) {
            int end=start;
            boolean hidden=messages.get(start).memoFiltered;
            while (end<messages.size()) {
                var m=messages.get(end);
                if (m.memoFiltered!=hidden || expanded.contains(m.getId()) || !hidden && (!m.memoDeleted || m.getGroupId()!=0)) break;
                end++;
            }
            if (hidden?end>start:fold && end-start>=5) {
                var run=new ArrayList<>(messages.subList(start,end));
                for (var m:run) folded.put(m,run);
            }
            start=Math.max(start+1,end);
        }
    }

    public int type(MessageObject obj) {return folded.containsKey(obj)?TYPE:ChatItemType.of(obj).viewType();}

    public void reveal(MessageObject obj) {
        var run=folded.get(obj);
        if (run!=null) for (var m:run) {expanded.add(m.getId());folded.remove(m);}
    }

    public void bind(TextView text,MessageObject obj,Runnable refresh) {
        var run=folded.get(obj);
        boolean first=run!=null && run.get(0)==obj;
        text.getLayoutParams().height=first?-2:0;
        text.setVisibility(first?View.VISIBLE:View.GONE);
        text.setEnabled(first);
        text.setMinHeight(first?dp(48):0);
        text.setText(!first?"":obj.memoFiltered?LocaleController.formatPluralString("NormaHiddenRun",run.size()):
                LocaleController.formatString(R.string.NormaLogExpand,ArchiveFiles.count(run.size())));
        text.setGravity(Gravity.CENTER);
        text.setTextColor(Theme.getColor(Theme.key_chat_serviceText));
        text.setTypeface(AndroidUtilities.bold());
        text.setBackground(new Pill(text));
        text.setOnClickListener(v->{reveal(obj);refresh.run();});
    }

    private static final class Pill extends android.graphics.drawable.ColorDrawable {
        private final android.graphics.Paint background = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final TextView text;

        Pill(TextView text) {this.text=text;}

        @Override public void draw(android.graphics.Canvas canvas) {
            if (text.getLayout()==null || !(text.getParent() instanceof View list)) return;
            float half=text.getLayout().getLineWidth(0)/2+dp(12), x=text.getWidth()/2f, y=text.getHeight()/2f;
            background.setColor(Theme.getColor(Theme.key_chat_serviceBackground));
            canvas.drawRoundRect(x-half,y-dp(14),x+half,y+dp(14),dp(14),dp(14),background);
        }
    }
}
