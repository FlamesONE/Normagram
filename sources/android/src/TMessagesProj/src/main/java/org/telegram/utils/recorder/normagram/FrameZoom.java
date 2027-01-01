package org.telegram.utils.recorder.normagram;

// Render the requested field of view on the current frame. Camera2 can deliver
// buffers from the previous lens for several frames after a lens change.
final class FrameZoom {
    private final long[] timestamps = new long[16];
    private final float[] ratios = new float[16];
    private int next;
    private volatile float target = 1f;
    private final float[] cropped = new float[16];

    void target(float value) {
        target = value;
    }

    synchronized void captured(long timestamp, float hardware) {
        timestamps[next] = timestamp;
        ratios[next] = hardware;
        next = (next + 1) % timestamps.length;
    }

    private synchronized float hardwareAt(long timestamp) {
        for (int i = 1; i <= timestamps.length; i++) {
            int index = (next + timestamps.length - i) % timestamps.length;
            if (timestamps[index] > 0 && timestamps[index] <= timestamp) return ratios[index];
        }
        return 1f;
    }

    // Post-multiply the SurfaceTexture transform by a centred crop. Keep the
    // source intact because a low-light frame can be sampled more than once.
    float[] transform(float[] source, long timestamp) {
        float ratio = target;
        if (ratio <= 1f) return source;
        float scale = hardwareAt(timestamp) / ratio;
        if (scale >= 1f) return source;
        float inset = (1f - scale) * .5f;
        for (int row = 0; row < 4; row++) {
            cropped[row] = source[row] * scale;
            cropped[4 + row] = source[4 + row] * scale;
            cropped[8 + row] = source[8 + row];
            cropped[12 + row] = source[12 + row] + (source[row] + source[4 + row]) * inset;
        }
        return cropped;
    }
}
