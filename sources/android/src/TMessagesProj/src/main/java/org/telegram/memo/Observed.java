package org.telegram.memo;
import org.telegram.tlgen.*;

import android.content.SharedPreferences;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;

public final class Observed {
    private static SharedPreferences dates(int slot) {
        return ApplicationLoader.applicationContext.getSharedPreferences("observed_" + Memo.account(slot),0);
    }

    public static void seen(int slot, long user, TLGen_UserStatus status) {
        if (status instanceof TLGen_UserStatus_userStatusOffline && ChatOptions.on("save_last_seen"))
            save(slot,"s"+user,status.expires);
    }

    public static void read(int slot,long dialog,int message,int date) {
        if (ChatOptions.on("save_read_dates")) save(slot,"r"+dialog+"_"+message,date);
    }

    private static synchronized void save(int slot,String key,int date) {
        if (date <= 0 || Memo.account(slot) == 0) return;
        var data = dates(slot);
        if (date > data.getInt(key,0)) data.edit().putInt(key,date).apply();
    }

    static String details(int slot,MessageObject message) {
        StringBuilder text = new StringBuilder();
        if (ChatOptions.on("save_read_dates")) append(text,R.string.NormaReadTime,
                dates(slot).getInt("r"+message.getDialogId()+"_"+message.getId(),0));
        long user = message.getDialogId() > 0 ? message.getDialogId() : message.getSenderId();
        if (user > 0 && ChatOptions.on("save_last_seen")) append(text,R.string.NormaSeenTime,dates(slot).getInt("s"+user,0));
        return text.toString();
    }

    private static void append(StringBuilder text,int label,int date) {
        if (date > 0) text.append("\n").append(LocaleController.getString(label)).append(" · ")
                .append(LocaleController.formatDateTime(date,true)).append(" (").append(LocaleController.getString(R.string.NormaObserved)).append(")");
    }
}
