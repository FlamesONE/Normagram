package org.telegram.memo;

import junit.framework.TestCase;
import org.telegram.messenger.StatsController;

public class ArchiveDownloadTest extends TestCase {
    public void testMeteredNetworksFollowAutomaticDownload() {
        assertTrue(MemoMedia.fetches(StatsController.TYPE_WIFI,0));
        assertFalse(MemoMedia.fetches(StatsController.TYPE_MOBILE,0));
        assertFalse(MemoMedia.fetches(StatsController.TYPE_ROAMING,0));
        assertTrue(MemoMedia.fetches(StatsController.TYPE_MOBILE,1));
    }
}
