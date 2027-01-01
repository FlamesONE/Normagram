package org.telegram.utils.recorder.normagram;

final class BoostFrames {
    private long stamp,received,used;
    long delayNs;
    void enhanced(long sensorTime,long arrival) {
        stamp=sensorTime;
        received=arrival;
    }
    boolean choose(long sensorTime,long now) {
        if (stamp<=0 || stamp<=used || now-received>70_000_000L) return false;
        delayNs=sensorTime-stamp;
        if (delayNs<0 || delayNs>100_000_000L) return false;
        used=stamp;
        return true;
    }
}
