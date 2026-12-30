package org.telegram.memo;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import java.util.*;
import static org.telegram.messenger.LocaleController.getString;

public final class PeerNote {
    public static final int MENU=85010;

    private static String key(int slot,long peer) {return "note/"+Memo.account(slot)+"/"+peer;}

    public static String text(int slot,long peer) {
        return peer==0 || ChatLock.closed(slot,peer)?"":ChatLock.local().getString(key(slot,peer),"");
    }

    static void save(int slot,long peer,String value) {
        var edit=ChatLock.local().edit();
        if (value.isEmpty()) edit.remove(key(slot,peer)); else edit.putString(key(slot,peer),value);
        edit.apply();
    }

    public static void edit(BaseFragment host,long peer,Runnable changed) {
        int slot=host.getCurrentAccount();
        String key=key(slot,peer);
        Notes.ask(host,getString(R.string.NormaPersonNote),text(slot,peer),value->{
            if (!key.equals(key(slot,peer))) return;
            save(slot,peer,value);
            changed.run();
        });
    }

    record Local(String text,boolean locked) {}

    static Map<String,Local> all() {
        var chats=new LinkedHashMap<String,Local>();
        for (var entry:ChatLock.local().getAll().entrySet()) {
            String[] parts=entry.getKey().split("/",2);
            if (parts.length!=2 || !parts[1].matches("[0-9]+/-?[0-9]+")) continue;
            var old=chats.getOrDefault(parts[1],new Local("",false));
            if (parts[0].equals("lock")) chats.put(parts[1],new Local(old.text,true));
            else if (parts[0].equals("note")) chats.put(parts[1],new Local(entry.getValue().toString(),old.locked));
        }
        return chats;
    }

    static void add(Map<String,Local> chats) {
        var edit=ChatLock.local().edit();
        chats.forEach((id,chat)->{
            if (!chat.text.isEmpty()) edit.putString("note/"+id,chat.text);
            if (chat.locked) edit.putBoolean("lock/"+id,true);
        });
        edit.apply();
        ChatLock.reread();
    }

    private PeerNote() {}
}
