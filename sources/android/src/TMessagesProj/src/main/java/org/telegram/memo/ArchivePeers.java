package org.telegram.memo;

import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ProfileActivity;
import java.util.*;

public final class ArchivePeers {
    private final ArrayList<Long> users=new ArrayList<>(),chats=new ArrayList<>();
    void add(long id) {
        if (DialogObject.isUserDialog(id)) users.add(id);
        else if (DialogObject.isChatDialog(id)) chats.add(-id);
    }
    void add(TLRPC.Message m) {
        MessagesStorage.addUsersAndChatsFromMessage(m,users,chats,null);
        if (m.fwd_from!=null) {
            add(MessageObject.getPeerId(m.fwd_from.from_id));
            add(MessageObject.getPeerId(m.fwd_from.saved_from_peer));
        }
        if (m.replyMessage!=null) MessagesStorage.addUsersAndChatsFromMessage(m.replyMessage,users,chats,null);
    }
    void load(int slot,long owner) {
        if (Memo.account(slot)!=owner) return;
        var controller=MessagesController.getInstance(slot);
        var storage=MessagesStorage.getInstance(slot);
        var missingUsers=new ArrayList<>(new LinkedHashSet<>(users));
        var missingChats=new ArrayList<>(new LinkedHashSet<>(chats));
        missingUsers.removeIf(id->{var u=controller.getUser(id);return u!=null && !u.min;});
        missingChats.removeIf(id->{var c=controller.getChat(id);return c!=null && !c.min;});
        if (!missingUsers.isEmpty()) {
            var found=storage.getUsers(missingUsers);
            if (Memo.account(slot)==owner) controller.putUsers(found,true);
        }
        if (!missingChats.isEmpty()) {
            var found=storage.getChats(missingChats);
            if (Memo.account(slot)==owner) controller.putChats(found,true);
        }
    }
    public static void profile(BaseFragment host,long peer) {
        if (peer==0 || host.getParentActivity()==null) return;
        if (host.getMessagesController().getUserOrChat(peer)!=null) host.presentFragment(ProfileActivity.of(peer));
        else android.widget.Toast.makeText(host.getContext(),LocaleController.getString(R.string.NormaUnavailableAuthor),0).show();
    }
}
