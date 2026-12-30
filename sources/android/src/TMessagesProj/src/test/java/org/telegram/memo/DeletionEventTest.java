package org.telegram.memo;

public final class DeletionEventTest {
    private static void found(DeletionEvent event, long seen, long expected) {
        if (!event.found() || event.own() || event.at()!=200 || !Long.valueOf(expected).equals(event.after(90,100,seen)))
            throw new AssertionError(event);
    }

    public static void main(String[] args) {
        var account = DeletionEvent.difference(200,150);
        var channel = DeletionEvent.channelDifference(200,42,125);
        found(account.forUpdates(0),120,150);
        found(account.forUpdates(0),160,160);
        found(account.forUpdates(-42),110,110);
        found(channel.forUpdates(-42),110,125);
        found(channel.forUpdates(-42),155,155);
        found(channel.forUpdates(-43),95,100);
        found(DeletionEvent.push(200,0,130),110,130);
        found(DeletionEvent.push(200,42,0),120,120);
        found(DeletionEvent.difference(200,210),220,100);
        for (boolean own : new boolean[]{true,false}) {
            var live = DeletionEvent.live(200,own);
            if (live.found() || live.own()!=own || live.after(90,100,150)!=null) throw new AssertionError();
        }
        System.out.println("PASS getDifference, getChannelDifference, isolated channel state, offline push, latest valid lower bound, live and own");
    }
}
