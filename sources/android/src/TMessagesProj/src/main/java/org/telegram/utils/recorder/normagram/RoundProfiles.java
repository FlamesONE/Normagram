package org.telegram.utils.recorder.normagram;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class RoundProfiles {
    public enum Profile {
        A, B, C;
        Profile fallback() { return this == A ? B : C; }
        Profile limitedBy(Profile ceiling) { return ordinal() < ceiling.ordinal() ? ceiling : this; }
    }

    private static final String SESSION = "org.codeaurora.qcamera3.sessionParameters.";
    private static final String PLATFORM = "org.codeaurora.qcamera3.platformCapabilities.";
    private static final String SOFTWARE = "org.quic.camera.swcapabilities.";
    static final java.util.Map<String, Probe> APPROVED_FRONT = java.util.Collections.emptyMap();

    public enum Probe {
        STABILIZATION("com.oplus.video.stabilization.mode", 0),
        STEADY("com.oplus.eis.supersteady.enable", 1),
        QLL("enableQLL", SOFTWARE + "isQLLSupported"),
        DCG("EnableHDRDCGMode", PLATFORM + "EnableHDRDCGMode");

        final String key;
        final int value;
        final String capability;
        Probe(String key, int value) { this.key = key; this.value = value; capability = null; }
        Probe(String name, String capability) { this.key = SESSION + name; this.capability = capability; value = 1; }
        boolean eligible(boolean request, boolean session, int support, boolean explicit) {
            return request && session && (support>0 || explicit && support==-1);
        }
        static int scalar(Object value) {
            if (value instanceof Integer i) return i;
            if (value instanceof Byte b) return b;
            if (value instanceof int[] a && a.length == 1) return a[0];
            if (value instanceof byte[] a && a.length == 1) return a[0];
            return -1;
        }
        static Object declared(Class<?> type, int value) {
            if (type==Integer.class || type==int.class) return value;
            if (type==Byte.class || type==byte.class) return (byte)value;
            if (type==int[].class) return new int[]{value};
            if (type==byte[].class) return new byte[]{(byte)value};
            return null;
        }
        static Object typed(Object sample, int value) {
            if (sample instanceof Integer) return value;
            if (sample instanceof Byte) return (byte) value;
            if (sample instanceof int[] a && a.length == 1) return new int[]{value};
            if (sample instanceof byte[] a && a.length == 1) return new byte[]{(byte) value};
            return null;
        }
        String marker(String fingerprint) { return fingerprint + "/" + key; }
        boolean blocked(Set<String> markers, String fingerprint) {
            if (capability!=null) return markers.contains("service/"+marker(fingerprint));
            return markers.contains(marker(fingerprint)) || this == STABILIZATION && markers.contains(fingerprint);
        }
    }

    public enum Variant { STANDARD, STABILIZED, FPS60, WIDE60, FIXED24, DENOISE, SHADOWS, BEFORE, AFTER, QUALCOMM, LOW_LIGHT }

    public record Run(Profile profile, Probe probe, Variant variant) {
        public String name() {
            if (probe != null) return probe.key;
            return switch (variant) {
                case BEFORE -> "A_before";
                case AFTER -> "A_after";
                case LOW_LIGHT -> "A_low_light";
                case STABILIZED -> "A_stabilized";
                case FPS60 -> "A_60fps";
                case WIDE60 -> "A_60wide";
                case FIXED24 -> "A_24fps";
                case DENOISE -> "A_denoise";
                case SHADOWS -> "A_shadows";
                default -> profile.name();
            };
        }
    }

    static Profile select(String manufacturer, String brand, int level, boolean weak) {
        if (!RoundCameraPolicy.supported(level, weak)) return Profile.C;
        return "OnePlus".equalsIgnoreCase(manufacturer) || "OnePlus".equalsIgnoreCase(brand) ? Profile.A : Profile.B;
    }

    static List<Run> schedule(Profile available, Set<String> keys, Set<String> markers, String firmware,
                              boolean front, boolean vendor, boolean steady, boolean eis, boolean fps60) {
        List<Run> runs = new ArrayList<>();
        runs.add(new Run(Profile.C, null, Variant.STANDARD));
        if (available == Profile.C) return runs;
        runs.add(new Run(available, null, Variant.STANDARD));
        if (available != Profile.A) return runs;
        if (eis) runs.add(new Run(Profile.A, null, Variant.STABILIZED));
        if (fps60) runs.add(new Run(Profile.A, null, Variant.FPS60));
        if (vendor) {
            for (Probe probe : Probe.values()) {
                if (probe.capability != null || !keys.contains(probe.key) || probe.blocked(markers, firmware)) continue;
                if (probe == Probe.STEADY && (front || !steady)) continue;
                if (probe == Probe.STABILIZATION && !eis) continue;
                runs.add(new Run(Profile.A, probe, Variant.STABILIZED));
            }
        }
        return runs;
    }

    public static List<Run> compare(Run candidate) {
        if (candidate.variant==Variant.LOW_LIGHT)
            return java.util.Arrays.asList(new Run(candidate.profile,null,Variant.BEFORE),candidate);
        return java.util.Arrays.asList(new Run(candidate.profile,null,Variant.BEFORE),candidate,
                new Run(candidate.profile,null,Variant.AFTER));
    }

    static void extend(List<Run> runs, Profile profile, boolean fixed24, boolean interpolate) {
        if (profile == Profile.C) return;
        if (fixed24) runs.add(new Run(profile, null, Variant.FIXED24));
        runs.add(new Run(profile, null, Variant.DENOISE));
        runs.add(new Run(profile, null, Variant.SHADOWS));
        if (interpolate) runs.add(new Run(profile, null, Variant.WIDE60));
    }

    private RoundProfiles() {}
}
