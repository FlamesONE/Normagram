package org.telegram.memo;

import java.util.Locale;

public final class SearchText {
    public static String fold(String text) {
        return text==null?"":text.toLowerCase(Locale.ROOT).replace('ё','е');
    }

    static String index(String body,String file) {
        return fold(body)+"\n"+fold(file);
    }
}
