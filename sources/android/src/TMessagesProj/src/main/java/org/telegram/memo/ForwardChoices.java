package org.telegram.memo;

import org.telegram.messenger.MessagePreviewParams;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.*;
import static org.telegram.messenger.LocaleController.getString;

public final class ForwardChoices {
    public boolean author,caption,silent;
    public void attach(ActionBarMenu menu){
        var item=menu.addItem(85400,R.drawable.msg_customize);
        item.setContentDescription(getString(R.string.Forward));
        var names=item.addSubItem(85401,R.drawable.msg_forward,getString(R.string.HideSendersName),true);
        var captions=item.addSubItem(85402,R.drawable.msg_edit,getString(R.string.HideCaption),true);
        var sound=item.addSubItem(85403,R.drawable.msg_mute,getString(R.string.SendWithoutSound),true);
        Runnable update=()->{
            names.setChecked(author);captions.setChecked(caption);sound.setChecked(silent);
            item.setIcon(author || caption || silent?R.drawable.msg_markread:R.drawable.msg_customize);
        };
        names.setOnClickListener(v->{author=!author;if(!author)caption=false;update.run();});
        captions.setOnClickListener(v->{caption=!caption;if(caption)author=true;update.run();});
        sound.setOnClickListener(v->{silent=!silent;update.run();});
    }
    public void apply(MessagePreviewParams params){
        if(params==null)return;
        params.hideForwardSendersName=author;params.hideCaption=caption;params.normaSilent=silent;
    }
}
