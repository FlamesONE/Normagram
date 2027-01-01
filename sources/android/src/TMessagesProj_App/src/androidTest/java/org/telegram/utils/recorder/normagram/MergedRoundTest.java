package org.telegram.utils.recorder.normagram;

import org.telegram.tlgen.TLGen_VideoMessageTrackEventData_videoMessageTrackEventDataTrackMap;

public final class MergedRoundTest extends android.test.AndroidTestCase {
    public void testAvcSurfaceForSingleAndDual() throws Exception {
        for (boolean packed : new boolean[]{false,true}) {
            var encoding = new RoundEncoding(getContext(), RoundVideoSession.OutputResolution.P480,
                    1200000, 12000000, 60000, 64000);
            var started = encoding.start(30, packed);
            try {
                assertTrue(started.surface().isValid());
                int side = encoding.resolution.getSize();
                var format = started.codec().getInputFormat();
                assertEquals(side, format.getInteger(android.media.MediaFormat.KEY_WIDTH));
                assertEquals(packed ? RoundVideoFramePacking.frameHeight(side) : side,
                        format.getInteger(android.media.MediaFormat.KEY_HEIGHT));
            } finally {
                started.surface().release();
                started.codec().release();
            }
        }
    }

    public void testBothCamerasFitAllPresets() {
        for (int side : new int[]{360,480,640}) {
            int height = RoundVideoFramePacking.frameHeight(side);
            int[] big = new int[3], small = new int[3];
            RoundVideoFramePacking.slot(RoundVideoFramePacking.BIG, side, height, big);
            RoundVideoFramePacking.slot(RoundVideoFramePacking.SMALL, side, height, small);
            assertEquals(0, height % 16);
            assertEquals(height, big[1]+big[2]);
            assertTrue(small[1]+small[2] < big[1]);
            assertEquals(side, big[2]);
        }
    }

    public void testFastDraftPreservesPackedLayoutAfterTrim() {
        var log = new RoundVideoDisplayLog();
        var map = new TLGen_VideoMessageTrackEventData_videoMessageTrackEventDataTrackMap();
        map.primary = RoundVideoFramePacking.track(0,240,480);
        map.secondary = RoundVideoFramePacking.track(0,0,224);
        log.add(RoundTempo.output(1500000), true, map);
        log.onVideoSample(1000000,1000000);
        var restored = new RoundVideoDisplayLog();
        restored.restore(log);
        restored.startFile();
        assertEquals(1000L, restored.build(1000,480,720).events.get(0).pts);
        restored.keepRange(1200000,2000000);
        var first = restored.build(1000,480,720).events.get(0);
        assertEquals(0L, first.pts);
        assertSame(map, first.data);
    }

    public void testPlainRoundNeedsNoMetadata() {
        var log = new RoundVideoDisplayLog();
        var map = new TLGen_VideoMessageTrackEventData_videoMessageTrackEventDataTrackMap();
        map.primary = RoundVideoFramePacking.track(0,0,640);
        log.add(0,true,map);
        log.onVideoSample(0,0);
        assertNull(log.build(1000,640,640));
    }
}
