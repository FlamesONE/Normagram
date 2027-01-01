package org.telegram.utils.recorder.normagram;

final class LightGate {
    private long since=-1,last;
    private boolean dark;
    synchronized void sample(float lux,long time) {
        if (time<last || !(lux>=0)) return;
        if (lux>=26) {since=-1;dark=false;}
        else if (lux<14 && since<0) since=time;
        else if (lux>=14 && !dark) since=-1;
        last=time;
        dark(time);
    }

    synchronized boolean dark(long now) {
        if (since>=0 && now-since>=800_000_000L) dark=true;
        return dark;
    }

    synchronized void reset() {since=-1;dark=false;last=0;}
}
