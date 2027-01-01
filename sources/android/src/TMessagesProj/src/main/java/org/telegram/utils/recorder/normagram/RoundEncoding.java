package org.telegram.utils.recorder.normagram;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import android.view.Surface;

import org.telegram.utils.settings.SharedSettings;

import java.io.IOException;

final class RoundEncoding {
    record Started(MediaCodec codec, Surface surface) {}

    volatile RoundVideoSession.OutputResolution resolution;
    final int limit;
    int peak, audio;
    boolean stock;
    boolean fast;
    boolean stabilize = SharedSettings.roundStabilization.get();
    String comparison;
    RoundCameraMetrics metrics;
    final long duration;
    boolean mic, denoise;
    private final PowerManager power;
    RoundProfiles.Profile ceiling = RoundProfiles.Profile.A;
    RoundProfiles.Profile profile = RoundProfiles.Profile.C;
    RoundProfiles.Probe probe;
    Integer sessionProbe, probeValue;
    String probeType = "unavailable";
    boolean probeInResult,sessionAccepted,serviceError,boost;
    volatile boolean boostActive,localLight,fused;
    volatile String boostFailure;
    String typeSource="unavailable";
    volatile String marker;
    volatile boolean failedTrial;
    volatile boolean timedOut;

    void fallback() {
        if (metrics != null && metrics.fallback == null) metrics.fallback = "unknown".equals(probeType) ? "unknown_key_type" : "camera_rejected";
        failedTrial = true;
        trialPassed = false;
        ceiling = profile = profile.fallback();
        variant = RoundProfiles.Variant.STANDARD;
        stabilize = false;
    }
    RoundProfiles.Variant variant = RoundProfiles.Variant.STANDARD;
    volatile boolean trialPassed;
    private String encoder;

    // Called before the first segment produces any samples.
    void useStock() {
        stock = true;
        localLight=false;
        ceiling = profile = RoundProfiles.Profile.C;
        trialPassed = false;
        variant = RoundProfiles.Variant.STANDARD;
        stabilize = false;
        encoder = null;
        peak = 1_200_000;
        audio = 64_000;
        mic = denoise = false;
        legacy();
    }

    void legacy() {
        if (encoder == null && resolution == RoundVideoSession.OutputResolution.P640) resolution = RoundVideoSession.OutputResolution.P480;
    }

    private boolean enhanced;
    private int fps;

    RoundEncoding(Context context, RoundVideoSession.OutputResolution requested, int peak, int limit, long duration, int audioBitrate) {
        resolution = requested;
        this.peak = peak;
        this.limit = limit;
        this.duration = duration;
        audio = audioBitrate > 0 ? audioBitrate : SharedSettings.roundAudioBitrate.get();
        mic = SharedSettings.roundAudioMic.get();
        denoise = SharedSettings.roundAudioDenoise.get();
        power = context.getSystemService(PowerManager.class);
    }

    boolean hot() {
        return Build.VERSION.SDK_INT >= 29 && power != null && power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE;
    }

    static boolean supports60() {
        MediaCodec codec = null;
        try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            var caps = codec.getCodecInfo().getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC);
            return caps.getVideoCapabilities().areSizeAndRateSupported(640, 640, 60);
        } catch (RuntimeException | IOException ignored) {
            return false;
        } finally {
            if (codec != null) codec.release();
        }
    }

    synchronized Started start(int frameRate, boolean packed) throws IOException {
        // Never renegotiate SPS/PPS once a segment has been opened.
        if (encoder != null) return open(resolution, fps, enhanced, packed);
        if (variant == RoundProfiles.Variant.WIDE60) frameRate = 60;
        IOException failure = null;
        for (RoundVideoSession.OutputResolution size : new RoundVideoSession.OutputResolution[]{
                RoundVideoSession.OutputResolution.P640, RoundVideoSession.OutputResolution.P480, RoundVideoSession.OutputResolution.P360}) {
            if (size.getSize() > resolution.getSize()) continue;
            for (int rate : frameRate == 60 ? new int[]{60, 30} : new int[]{frameRate}) {
                for (boolean quality : new boolean[]{true, false}) {
                    if (stock && quality) continue;
                    try {
                        Started started = open(size, rate, quality, packed);
                        resolution = size;
                        encoder = started.codec.getName();
                        enhanced = quality;
                        fps = rate;
                        return started;
                    } catch (RuntimeException | IOException e) {
                        failure = new IOException("Cannot start AVC at " + size + " / " + rate, e);
                        Log.w("Normagram", failure);
                    }
                }
            }
        }
        throw failure == null ? new IOException("No AVC encoder") : failure;
    }

    int frameRate() { return fps; }

    private Started open(RoundVideoSession.OutputResolution candidate, int rate, boolean quality, boolean packed) throws IOException {
        MediaCodec codec = encoder == null ? MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                : MediaCodec.createByCodecName(encoder);
        Surface surface = null;
        try {
            int size = candidate.getSize();
            int height = packed ? RoundVideoFramePacking.frameHeight(size) : size;
            MediaCodecInfo.CodecCapabilities caps = codec.getCodecInfo().getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC);
            MediaCodecInfo.VideoCapabilities video = caps.getVideoCapabilities();
            if (!video.isSizeSupported(size, height) || !video.areSizeAndRateSupported(size, height, rate)) {
                throw new IOException("Unsupported AVC size or rate");
            }
            MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size, height);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, video.getBitrateRange().clamp(peak));
            format.setInteger(MediaFormat.KEY_FRAME_RATE, rate);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            if (!stock && Build.VERSION.SDK_INT >= 29) format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
            if (!stock && Build.VERSION.SDK_INT >= 24) {
                format.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
                format.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
                format.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
            }
            if (quality) {
                for (MediaCodecInfo.CodecProfileLevel profile : caps.profileLevels) {
                    if (profile.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh) {
                        format.setInteger(MediaFormat.KEY_PROFILE, profile.profile);
                        break;
                    }
                }
                if (caps.getEncoderCapabilities().isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
                    format.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
                    format.setInteger("max-bitrate", video.getBitrateRange().clamp(peak));
                }
                if (Build.VERSION.SDK_INT >= 31 && caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_QpBounds)) {
                    format.setInteger(MediaFormat.KEY_VIDEO_QP_MAX, 38);
                }
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = codec.createInputSurface();
            codec.start();
            return new Started(codec, surface);
        } catch (RuntimeException | IOException e) {
            if (surface != null) surface.release();
            codec.release();
            throw e;
        }
    }
}
