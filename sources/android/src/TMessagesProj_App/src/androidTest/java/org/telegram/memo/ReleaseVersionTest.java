package org.telegram.memo;

public final class ReleaseVersionTest extends junit.framework.TestCase {
    public void testStableOnly() {
        assertFalse(Releases.newer("v" + Releases.VERSION));
        assertFalse(Releases.newer("v0.99.99"));
        assertFalse(Releases.newer("v2.0.1-beta"));
        assertFalse(Releases.newer("v2.0.1/other"));
        assertTrue(Releases.newer("v999999.10.0"));
    }
}
