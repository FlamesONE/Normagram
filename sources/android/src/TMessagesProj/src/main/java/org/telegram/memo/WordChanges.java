package org.telegram.memo;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class WordChanges {
    record Run(int kind,int start,int end) {}
    private record Word(int start,int end,String value) {}

    private static List<Word> words(String text) {
        BreakIterator boundaries=BreakIterator.getWordInstance(Locale.ROOT);
        boundaries.setText(text);
        List<Word> result=new ArrayList<>();
        for (int a=boundaries.first(),b=boundaries.next(); b!=BreakIterator.DONE; a=b,b=boundaries.next())
            result.add(new Word(a,b,text.substring(a,b)));
        return result;
    }

    private static void add(List<Run> out,int kind,Word word) {
        if (!out.isEmpty()) {
            Run prev=out.get(out.size()-1);
            if (prev.kind==kind && prev.end==word.start) {
                out.set(out.size()-1,new Run(kind,prev.start,word.end));
                return;
            }
        }
        out.add(new Run(kind,word.start,word.end));
    }

    static List<Run> compare(String before,String after) {
        List<Word> a=words(before), b=words(after);
        List<Run> result=new ArrayList<>();
        int i=0,j=0,x=a.size(),y=b.size();
        while (i<x && j<y && a.get(i).value.equals(b.get(j).value)) {
            add(result,0,b.get(j++));
            i++;
        }
        while (x>i && y>j && a.get(x-1).value.equals(b.get(y-1).value)) { x--; y--; }
        // Bound the comparison table for long pastes. Common prefix and suffix still stay unmarked.
        if ((long)(x-i+1)*(y-j+1)<=500000) {
            int start=i, width=y-j+1;
            int[] lengths=new int[(x-i+1)*width];
            for (int p=x-1;p>=i;p--) for (int q=y-1;q>=j;q--) {
                int k=(p-start)*width+q-start;
                lengths[k]=a.get(p).value.equals(b.get(q).value) ? lengths[k+width+1]+1 :
                        Math.max(lengths[k+1],lengths[k+width]);
            }
            while (i<x && j<y) {
                int k=(i-start)*width+j-start;
                if (a.get(i).value.equals(b.get(j).value)) { add(result,0,b.get(j++)); i++; }
                else if (lengths[k+width]>=lengths[k+1]) add(result,-1,a.get(i++));
                else add(result,1,b.get(j++));
            }
        }
        while (i<x) add(result,-1,a.get(i++));
        while (j<y) add(result,1,b.get(j++));
        while (j<b.size()) add(result,0,b.get(j++));
        return result;
    }
}
