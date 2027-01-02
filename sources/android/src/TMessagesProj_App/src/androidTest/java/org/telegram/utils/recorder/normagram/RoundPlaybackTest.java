package org.telegram.utils.recorder.normagram;

import android.media.MediaCodec;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.os.SystemClock;
import org.telegram.tlgen.TLGen_VideoMessageTrackEventData_videoMessageTrackEventDataTrackMap;
import org.telegram.utils.roundvideo.RoundVideoTimeline;
import java.io.File;
import java.util.concurrent.atomic.AtomicReference;

public class RoundPlaybackTest extends android.test.AndroidTestCase {
    public void testOldBottomSlotAndDual() {
        var log = new RoundVideoDisplayLog();
        var map = new TLGen_VideoMessageTrackEventData_videoMessageTrackEventDataTrackMap();
        map.primary = RoundVideoFramePacking.track(0, 240, 480);
        log.add(0, true, map);
        log.onVideoSample(0, 0);
        var metadata = log.build(1000, 480, 720);
        assertEquals(1.5f, RoundVideoTimeline.compile(metadata,480,720,1000).bottomSquareScale,0f);
        assertEquals(0f, RoundVideoTimeline.compile(metadata,480,740,1000).bottomSquareScale,0f);
        map.secondary = RoundVideoFramePacking.track(0,0,224);
        assertEquals(0f, RoundVideoTimeline.compile(metadata,480,720,1000).bottomSquareScale,0f);
    }

    public void testFilteredFramesReachDecoder() throws Exception {
        checkRecording(false);
    }

    public void testTwoInputsInOneSquare() throws Exception {
        checkRecording(true);
    }

    private void checkRecording(boolean dual) throws Exception {
        var file = File.createTempFile("round-test", ".mp4", getContext().getCacheDir());
        var encoding = new RoundEncoding(getContext(), RoundVideoSession.OutputResolution.P360,
                1200000,12000000,60000,64000);
        encoding.variant = RoundProfiles.Variant.DENOISE;
        var diagnostics = new RoundVideoDiagnostics();
        var failure = new AtomicReference<Exception>();
        var writer = new RoundVideoMp4Writer(file,encoding,false,false,diagnostics,n -> {});
        var listener = new RoundVideoCodecRecorder(writer,0,360,360,1200000,30,diagnostics,failure::set,failure::set);
        var started = encoding.start(30,false);
        var codec = started.codec();
        var gl = new RoundVideoGlProcessor(new android.util.Size(360,360), started.surface(),null,dual,360,360,
                false,false,diagnostics,SystemClock.elapsedRealtimeNanos(),listener,failure::set);
        var mux = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            var input = gl.start();
            if (dual) {
                gl.configureSecondaryInput(new android.util.Size(360,360),360,false);
                var other = gl.getSecondaryCameraSurface();
                var canvas = other.lockCanvas(null);
                canvas.drawColor(android.graphics.Color.BLUE);
                other.unlockCanvasAndPost(canvas);
                gl.setDualPip(true,.7f,.3f,.15f,1f,0f);
            }
            int track = -1, frames = 0;
            var info = new MediaCodec.BufferInfo();
            for (int i = 0; i < 90; i++) {
                if (failure.get()!=null) throw failure.get();
                if (i < 40) {
                    var canvas = input.lockCanvas(null);
                    canvas.drawColor(i < 15 ? android.graphics.Color.RED : android.graphics.Color.GREEN);
                    input.unlockCanvasAndPost(canvas);
                    Thread.sleep(45);
                } else if (i == 40) {
                    gl.stop();
                    codec.signalEndOfInputStream();
                }
                int index = codec.dequeueOutputBuffer(info, i < 40 ? 1000 : 50000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(codec.getOutputFormat());
                    mux.start();
                } else if (index >= 0) {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                        mux.writeSampleData(track, codec.getOutputBuffer(index),info);
                        frames++;
                    }
                    codec.releaseOutputBuffer(index,false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) break;
                }
            }
            assertTrue("Encoded frames: " + frames, frames > 8);
            mux.stop();
            try (var reader = new MediaMetadataRetriever()) {
                reader.setDataSource(file.getPath());
                var frame = reader.getFrameAtTime(1400000, MediaMetadataRetriever.OPTION_CLOSEST);
                assertNotNull(frame);
                assertTrue(android.graphics.Color.green(frame.getPixel(180,180)) > 160);
                assertEquals(360,frame.getHeight());
                if (dual) assertTrue(android.graphics.Color.blue(frame.getPixel(252,108)) > 160);
                frame.recycle();
            }
        } finally {
            gl.stop();
            codec.release();
            started.surface().release();
            mux.release();
            file.delete();
        }
    }
}
