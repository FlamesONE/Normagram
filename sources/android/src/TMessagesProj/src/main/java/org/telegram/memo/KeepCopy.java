package org.telegram.memo;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Cells.CheckBoxCell;

public final class KeepCopy {
    public boolean selected;

    public KeepCopy(Context context, AlertDialog.Builder builder, View existing, boolean eligible) {
        if (!eligible || !Memo.settings().saveDeleted()) {
            if (existing != null) builder.setView(existing);
            return;
        }
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        if (existing != null) layout.addView(existing,-1,-2);
        CheckBoxCell box = new CheckBoxCell(context,1,null);
        box.setText(LocaleController.getString(R.string.NormaKeepCopy),"",false,false);
        box.setOnClickListener(v -> box.setChecked(selected = !selected,true));
        layout.addView(box,-1,AndroidUtilities.dp(48));
        builder.setView(layout);
    }
}
