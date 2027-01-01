package org.telegram.utils.recorder.normagram;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class RoundTempoTest extends junit.framework.TestCase {
    public void testNinetySecondsAndPitch() {
        var tempo = new RoundTempo(48000);
        var input = ByteBuffer.allocateDirect(2048).order(ByteOrder.nativeOrder());
        var output = ByteBuffer.allocateDirect(2048).order(ByteOrder.nativeOrder());
        int samples = 0, crossings = 0, last = 0;
        int total = 90 * 48000;
        for (int offset = 0; offset <= total;) {
            if (offset == total) {
                tempo.finish();
                offset++;
            } else {
                input.clear();
                while (input.hasRemaining() && offset < total) {
                    input.putShort((short)(16000 * Math.sin(2 * Math.PI * 220 * offset++ / 48000)));
                }
                input.flip();
                tempo.input(input);
            }
            while (true) {
                output.clear();
                int count = tempo.read(output);
                if (count <= 0) {
                    if (offset > total) assertEquals(-1, count);
                    break;
                }
                output.flip();
                while (output.hasRemaining()) {
                    int value = output.getShort();
                    if (last <= 0 && value > 0) crossings++;
                    last = value;
                    samples++;
                }
            }
        }
        assertEquals(60d, samples / 48000d, .06);
        assertEquals(220d, crossings * 48000d / samples, 1d);
        assertEquals(60000L, RoundTempo.output(90000));
        assertEquals(90000L, RoundTempo.capture(60000));
    }
}
