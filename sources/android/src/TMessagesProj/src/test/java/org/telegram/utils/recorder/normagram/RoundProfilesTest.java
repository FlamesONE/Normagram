package org.telegram.utils.recorder.normagram;

import static android.hardware.camera2.CameraMetadata.*;
import static org.telegram.utils.recorder.normagram.RoundProfiles.*;
import static org.telegram.utils.recorder.normagram.RoundProfiles.Profile.*;

import java.util.Set;
import java.util.HashSet;

public final class RoundProfilesTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        String firmware = "OnePlus/CPH2747/36";
        var phone = select("OnePlus", "OnePlus", INFO_SUPPORTED_HARDWARE_LEVEL_3, false);
        Set<String> keys = new HashSet<>();
        for (Probe p : Probe.values()) keys.add(p.key);
        keys.add("com.oplus.camera.mode");
        keys.add("com.oplus.original.zoomRatio");
        check(phone == A && A.fallback() == B && B.fallback() == C && C.fallback() == C);
        check(A.limitedBy(B) == B && C.limitedBy(A) == C);
        var runs = schedule(phone, keys, Set.of(), firmware, false, true, true, true, true);
        check(runs.size() == 6 && runs.get(0).profile() == C && runs.get(1).profile() == A);
        check(runs.stream().map(Run::name).distinct().count() == runs.size());
        check(runs.stream().noneMatch(run -> run.profile() == B));
        check(runs.get(2).variant() == Variant.STABILIZED && runs.get(3).variant() == Variant.FPS60);
        check(schedule(A, keys, Set.of(), firmware, true, false, false, true, true).size() == 4);
        check(schedule(A, Set.of(), Set.of(), firmware, true, true, false, false, false).size() == 2);
        Set<String> markers = Set.of(Probe.STABILIZATION.marker(firmware));
        check(schedule(A, keys, markers, firmware, true, true, true, true, false).size() == 3);
        check(schedule(A, keys, markers, firmware + ".1", true, true, true, true, false).size() == 4);
        check(schedule(B, keys, markers, firmware, false, true, true, true, true).size() == 2);
        check(schedule(C, keys, markers, firmware, false, true, true, true, true).size() == 1);
        check(select("OnePlus", "OnePlus", INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED, false) == A);
        check(select("OnePlus", "OnePlus", INFO_SUPPORTED_HARDWARE_LEVEL_FULL, true) == C);
        check(select("OnePlus", "OnePlus", INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY, false) == C);
        check(select("Samsung", "Samsung", INFO_SUPPORTED_HARDWARE_LEVEL_FULL, false) == B);
        check(Probe.QLL.eligible(true, true, 1,false) && !Probe.QLL.eligible(false, true, 1,true)
                && !Probe.DCG.eligible(true, false, 1,true) && !Probe.QLL.eligible(true, true, 0,true));
        check(Probe.typed(0, 1) instanceof Integer && Probe.typed((byte) 0, 1) instanceof Byte);
        check(Probe.typed(new byte[]{0}, 1) instanceof byte[] && Probe.typed(new int[]{0}, 1) instanceof int[]);
        check(Probe.typed(null, 1) == null && Probe.typed(0L, 1) == null && Probe.typed(new int[3], 1) == null);
        Set<String> blocked = Set.of(Probe.QLL.marker(firmware));
        check(!Probe.QLL.blocked(blocked,firmware));
        check(Probe.QLL.blocked(Set.of("service/"+Probe.QLL.marker(firmware)),firmware));
        var extended = new java.util.ArrayList<Run>();
        extend(extended,A,true,true);
        check(extended.size()==4 && extended.stream().noneMatch(run->run.probe()!=null));
        check(Probe.declared(null,1)==null && Probe.declared(Long.class,1)==null);
        check(Probe.declared(Byte.class,1) instanceof Byte && Probe.declared(int[].class,1) instanceof int[]);
        int candidates=0;
        for (Probe probe:Probe.values()) if (probe.capability!=null) {
            candidates++;
            check(probe.eligible(true,true,-1,true) && !probe.eligible(true,true,-1,false));
            check(!probe.eligible(true,true,0,true) && !probe.eligible(false,true,-1,true));
            var sequence=compare(new Run(A,probe,Variant.QUALCOMM));
            check(sequence.size()==3 && sequence.get(0).name().equals("A_before") && sequence.get(2).name().equals("A_after"));
            check(sequence.get(1).probe()==probe && sequence.get(0).probe()==null && sequence.get(2).probe()==null);
        }
        check(candidates==2);
        check(!Probe.QLL.blocked(blocked, firmware + ".2") && APPROVED_FRONT.isEmpty());
        System.out.println("PASS extended probes, byte/int32, missing types and capabilities, firmware lockout");
        System.out.println("PASS C, A HQ, A stabilized, A 60 fps, vendor keys, firmware guard, no duplicate B");
    }
}
