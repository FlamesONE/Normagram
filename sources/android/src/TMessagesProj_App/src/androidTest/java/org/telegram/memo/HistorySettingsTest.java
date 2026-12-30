package org.telegram.memo;

import android.test.AndroidTestCase;

public final class HistorySettingsTest extends AndroidTestCase {
    public void testReadAfterReplacementAndReset() throws Exception {
        var prefs = getContext().getSharedPreferences("memo",0);
        String previous = prefs.getString("history",null);
        try {
            MemoSettings.importJson(getContext(), "{\"save_deleted\":false}");
            assertFalse(Memo.settings().saveDeleted());
            assertSame(Memo.settings(), Memo.settings());
            prefs.edit().putString("history", "{\"save_edits\":false}").apply();
            assertTrue(Memo.settings().saveDeleted());
            assertFalse(Memo.settings().saveEdits());
            prefs.edit().remove("history").apply();
            assertEquals(MemoSettings.DEFAULT, Memo.settings());
        } finally {
            prefs.edit().putString("history",previous).commit();
        }
    }
}
