package org.telegram.utils.recorder.normagram;

public class LowLightTest {
    private static void check(boolean ok) {if (!ok) throw new AssertionError();}
    public static void main(String[] args) {
        var gate=new LightGate();
        gate.sample(8,1);
        check(!gate.dark(750_000_000));
        gate.sample(17,760_000_000);
        check(!gate.dark(1_000_000_000));
        gate.sample(12,1_100_000_000);
        check(gate.dark(1_950_000_000));
        gate.sample(24,2_000_000_000);
        check(gate.dark(2_000_000_000));
        gate.sample(27,2_050_000_000);
        check(!gate.dark(2_050_000_000));
        var frames=new BoostFrames();
        check(!frames.choose(1,1));
        frames.enhanced(100,200);
        check(frames.choose(33_000_100,33_000_200));
        check(!frames.choose(66_000_100,66_000_200));
        frames.enhanced(200,201);
        check(!frames.choose(190,250));
        check(!frames.choose(105_000_000,210));
        check(!frames.choose(1000,75_000_000));
        System.out.println("PASS stable low light, hysteresis, direct fallback on stale, repeated and future frames");
    }
}
