package org.telegram.utils.recorder.normagram;

import org.telegram.utils.settings.SharedSettings;

public final class RoundRate {
    private RoundRate(){}
    public static boolean wide(RoundProfiles.Profile profile,int fps){
        return profile==RoundProfiles.Profile.A && fps==60;
    }
    public static boolean sixty(){
        return SharedSettings.wide() || SharedSettings.roundVideoFps.get()==60;
    }
    public static void select(int fps){
        SharedSettings.roundVideoFps.set(fps);
        SharedSettings.roundInterpolate.set(wide(RoundCameraProfile.defaultWide()?RoundProfiles.Profile.A:RoundProfiles.Profile.C,fps));
    }
}
