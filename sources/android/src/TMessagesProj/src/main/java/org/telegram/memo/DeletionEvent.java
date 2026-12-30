package org.telegram.memo;

/** A channel has its own pts sequence. Account state cannot bound a channel deletion. */
public record DeletionEvent(int at, boolean found, boolean own, int state, long channel) {
    public static DeletionEvent live(int now, boolean own) {
        return new DeletionEvent(now,false,own,0,0);
    }

    public static DeletionEvent difference(int now, int previousDate) {
        return new DeletionEvent(now,true,false,previousDate,0);
    }

    public static DeletionEvent channelDifference(int now, long channel, int previousDate) {
        return new DeletionEvent(now,true,false,previousDate,channel);
    }

    public static DeletionEvent push(int now, long channel, int previousDate) {
        // MESSAGE_DELETED carries message IDs. Its delivery timestamp is not an event timestamp.
        return new DeletionEvent(now,true,false,previousDate,channel);
    }

    public DeletionEvent forUpdates(long key) {
        return key == -channel ? this : new DeletionEvent(at,found,own,0,0);
    }

    Long after(int sent, int edited, long seen) {
        if (!found) return null;
        long lower = 0;
        for (long candidate : new long[]{sent,edited,seen,state})
            if (candidate > lower && candidate < at) lower = candidate;
        return lower == 0 ? null : lower;
    }
}
