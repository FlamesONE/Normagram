package org.telegram.utils.recorder.normagram;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.SonicAudioProcessor;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 3:2 time compression. Video uses the same output timeline as the stretched PCM. */
final class RoundTempo {
    static long output(long input) { return input / 3 * 2 + input % 3 * 2 / 3; }
    static long capture(long output) { return output + output / 2; }

    private final SonicAudioProcessor sonic = new SonicAudioProcessor();
    private ByteBuffer pending = AudioProcessor.EMPTY_BUFFER;
    private boolean finished;

    RoundTempo(int sampleRate) {
        sonic.setSpeed(1.5f);
        sonic.setPitch(1f);
        try {
            sonic.configure(new AudioProcessor.AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT));
        } catch (AudioProcessor.UnhandledAudioFormatException error) {
            throw new IllegalStateException(error);
        }
        sonic.flush(AudioProcessor.StreamMetadata.DEFAULT);
    }

    void input(ByteBuffer source) {
        sonic.queueInput(source.order(ByteOrder.nativeOrder()));
    }

    void finish() {
        if (!finished) sonic.queueEndOfStream();
        finished = true;
    }

    int read(ByteBuffer dest) {
        if (!pending.hasRemaining()) pending = sonic.getOutput();
        int count = Math.min(pending.remaining(), dest.remaining()) & ~1;
        if (count == 0) return finished && sonic.isEnded() ? -1 : 0;
        int end = pending.limit();
        pending.limit(pending.position() + count);
        dest.put(pending);
        pending.limit(end);
        return count;
    }
}
