package com.authorityclosers.salesxray;

import static org.junit.Assert.*;

import java.util.TimeZone;
import org.json.JSONObject;
import org.junit.Test;

public class DirectNumbersTest {
    private static final String INDIA = "+916581234567";
    private static final String SINGAPORE = "+6581234567";

    @Test public void historyAndDialsUseTheCountry() {
        assertEquals(SINGAPORE, CallLogRules.key("00 65 8123-4567"));
        assertEquals(INDIA, CallLogRules.key("6581234567"));
        assertTrue(CallTracker.sameNumber(INDIA, "0 6581234567"));
        assertTrue(CallTracker.sameNumber(SINGAPORE, "006581234567"));
        assertFalse(CallTracker.sameNumber(INDIA, SINGAPORE));
        assertFalse(CallTracker.sameNumber("006581234567", "6581234567"));
        assertFalse(CallTracker.sameNumber("+16581234567", INDIA));
        assertTrue(CallTracker.sameNumber("18001234567", "+9118001234567"));
        assertTrue(CallTracker.sameNumber("1860123456", "+911860123456"));
    }

    @Test public void onlyCompleteNumbersMatch() {
        for (String raw : new String[] { null, "", "123456", "++6581234567", "+006581234567",
                "6581234567#5", "0006581234567", "1234567890123456", "ext. 6581234567" }) {
            assertEquals("", CallLogRules.key(raw));
            assertFalse(CallTracker.sameNumber(raw, raw));
        }
    }

    @Test public void markersRetainTheirCountry() {
        String stored = CallLogRules.inAppLine(SINGAPORE, 100);
        assertTrue(CallLogRules.placedInApp(stored, SINGAPORE, 100));
        assertFalse(CallLogRules.placedInApp(stored, INDIA, 100));
        assertFalse(CallLogRules.placedInApp("6581234567,100", INDIA, 100));
        assertFalse(CallLogRules.isIgnored("6581234567", INDIA));
    }

    @Test public void numberedOffersUseCompleteKeys() throws Exception {
        JSONObject item = new JSONObject().put("addedMs", 10000);
        TimeZone zone = TimeZone.getTimeZone("UTC");
        for (String name : new String[] { "+6581234567", "006581234567", "Call (+65 8123-4567)" }) {
            item.put("name", name + ".m4a");
            assertEquals(RecordingMatch.NUMBER, RecordingMatch.fit(item, SINGAPORE, 1000, 9, zone));
            assertEquals(RecordingMatch.NONE, RecordingMatch.fit(item, INDIA, 1000, 9, zone));
            assertEquals(RecordingMatch.NONE, RecordingMatch.fit(item, "6581234567", 1000, 9, zone));
        }
        item.put("name", INDIA + "_" + SINGAPORE + ".amr");
        assertEquals(RecordingMatch.NONE, RecordingMatch.fit(item, INDIA, 1000, 9, zone));
        assertFalse(CallLogRules.stillLooking(new JSONObject().put("startedMs", 1000).put("key", "6581234567"), 10000));
    }
}
