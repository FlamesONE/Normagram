package org.telegram.memo;

public class WordChangesTest {
    static void verify(String a,String b) {
        StringBuilder first=new StringBuilder(),second=new StringBuilder();
        for (var run:WordChanges.compare(a,b)) {
            String text=run.kind()<0 ? a : b;
            if (run.kind()<=0) first.append(text,run.start(),run.end());
            if (run.kind()>=0) second.append(text,run.start(),run.end());
        }
        if (!first.toString().equals(a) || !second.toString().equals(b)) throw new AssertionError();
    }
    public static void main(String[] args) {
        verify("",""); verify("привет мир","привет всем!"); verify("старое",""); verify("","new");
        verify("a🌱 b a","🌱 a b"); verify("same","same"); verify("x ".repeat(2000),"y ".repeat(2000));
        System.out.println("PASS word changes preserve both versions, Cyrillic, emoji, empty and long texts");
    }
}
