package org.telegram.utils.recorder.normagram;

public class FrameZoomTest extends junit.framework.TestCase {
    public void testZoomAppliesToNextFrameWithoutAccumulation() {
        var zoom = new FrameZoom();
        float[] matrix = {0, -1, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 1, 0, 1};
        zoom.target(4);
        for (int i = 0; i < 3; i++) {
            var crop = zoom.transform(matrix, i);
            assertEquals(-.25f, crop[1], .0001f);
            assertEquals(.25f, crop[4], .0001f);
            assertEquals(.375f, crop[12], .0001f);
            assertEquals(.625f, crop[13], .0001f);
        }
        zoom.target(1);
        assertSame(matrix, zoom.transform(matrix, 4));
        assertEquals(-1f, matrix[1], 0);
    }

    public void testTransitionMatchesFrameTimestamp() {
        var zoom = new FrameZoom();
        float[] matrix = new float[16];
        matrix[0] = 1;
        zoom.target(6);
        zoom.captured(10, 1);
        zoom.captured(20, 3);
        assertEquals(1f / 6, zoom.transform(matrix, 10)[0], .0001f);
        assertEquals(.5f, zoom.transform(matrix, 20)[0], .0001f);
        zoom.target(2);
        assertSame(matrix, zoom.transform(matrix, 21));
        zoom.captured(25, 1);
        assertEquals(.5f, zoom.transform(matrix, 25)[0], .0001f);
    }
}
