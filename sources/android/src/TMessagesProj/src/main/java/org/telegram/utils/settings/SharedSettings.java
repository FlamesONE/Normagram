package org.telegram.utils.settings;

import org.telegram.ui.ActionBar.SimpleActionBarDoneButton;
import org.telegram.utils.recorder.normagram.RoundVideoSession;
import org.telegram.utils.recorder.audio.AudioRecordingSession;

public final class SharedSettings {

    public static final EnumSetting<AudioRecordingSession.NoiseSuppression> audioRecorderNoiseSuppression =
        EnumSetting.of("audio_recorder_noise_suppression", AudioRecordingSession.NoiseSuppression.DISABLED);

    public static final StringSetting roundVideoQuality = StringSetting.of("round_video_quality", "max");
    public static final IntSetting roundVideoSize = IntSetting.of("round_video_size", 640);
    public static final BooleanSetting fastRounds = BooleanSetting.of("round_fast", false);
    public static final BooleanSetting rememberZoom=BooleanSetting.of("round_remember_zoom",false);
    public static final BooleanSetting roundInterpolate = BooleanSetting.of("round_video_interpolate",false);
    public static boolean wideDefault() {
        return !roundInterpolate.isSet() && !SettingsPreferences.get().contains("round_video_fps")
                && org.telegram.utils.recorder.normagram.RoundCameraProfile.defaultWide();
    }
    public static boolean wide() {
        return roundInterpolate.get() || wideDefault() || roundVideoFps.get()==60 &&
                org.telegram.utils.recorder.normagram.RoundCameraProfile.defaultWide();
    }
    public static final IntSetting roundVideoFps = IntSetting.of("round_video_fps", 0);
    public static final BooleanSetting roundStabilization = BooleanSetting.of("round_stabilization", false);
    public static final IntSetting roundVideoVideoBitrate = IntSetting.of("round_video_bitrate", 2_500_000);
    public static final IntSetting roundAudioBitrate = IntSetting.of("round_audio_bitrate", 128_000);
    public static final BooleanSetting roundAudioMic = BooleanSetting.of("round_audio_mic", false);
    public static final BooleanSetting roundAudioDenoise = BooleanSetting.of("round_audio_denoise", false);
    public static final EnumSetting<RoundVideoSession.CameraResolution> roundVideoCameraResolution =
        EnumSetting.of("round_video_camera_resolution", RoundVideoSession.CameraResolution.HIGH);

    public static final BooleanSetting roundVideoComposition =
        BooleanSetting.of("round_video_composition", true);

    public static final EnumSetting<SimpleActionBarDoneButton.Style> headerDoneButtonStyle =
        EnumSetting.of("header_done_button_style", SimpleActionBarDoneButton.Style.GLASS);

    public static final EnumSetting<SimpleActionBarDoneButton.Shape> headerDoneButtonShape =
        EnumSetting.of("header_done_button_shape", SimpleActionBarDoneButton.Shape.TEXT);

    public static final EnumSetting<RoundVideoSession.CameraFacing> roundVideoLastCamera =
        EnumSetting.of("round_video_last_camera", RoundVideoSession.CameraFacing.FRONT);



    private SharedSettings() {
    }
}
