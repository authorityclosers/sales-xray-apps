package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;

public class PhoneSetupRulesTest {
    @Test public void familyAliasesChooseTheSameRecordingGuide() {
        String[][] cases = { {"Redmi", "xiaomi"}, {"POCO", "xiaomi"}, {"iQOO", "vivo"}, {"OnePlus", "oplus"},
            {"OPPO", "oplus"}, {"realme", "oplus"}, {"HONOR", "huawei"}, {"HUAWEI", "huawei"},
            {"TECNO", "transsion"}, {"Infinix", "transsion"}, {"itel", "transsion"}, {"Samsung", "samsung"},
            {"Motorola", "google_share"}, {"HMD", "google_share"}, {"CMF", "google_share"}, {"Google", "google_share"},
            {"ASUS", "generic"}, {"Lenovo", "generic"} };
        for (String[] c : cases) assertEquals(c[0], c[1], PhoneSetupRules.guide(CallLogRules.family(c[0], c[0])));
        assertEquals("generic", PhoneSetupRules.guide(null));
    }
    @Test public void allSeventeenNamedBrandsHaveRoutesOrAnExplicitAppInfoFallback() {
        Set<String> seen = new HashSet<>();
        for (String brand : PhoneSetupRules.BRANDS) {
            assertTrue(seen.add(brand));
            String[][] screens = PhoneSetupRules.autostartScreens(brand);
            assertEquals(brand, CallLogRules.hasAutostart(brand), screens.length > 0);
            for (String[] screen : screens) {
                assertEquals(2, screen.length);
                assertTrue(screen[0].startsWith("com."));
                assertTrue(screen[1].startsWith("com."));
            }
        }
        assertEquals(17, seen.size());
        assertTrue(seen.containsAll(Arrays.asList("huawei", "honor", "tecno", "infinix", "itel", "asus", "lenovo", "motorola")));
    }
    @Test public void autostartNeverLaunchesAnotherBrandsSecurityApp() {
        assertEquals("com.hihonor.systemmanager", PhoneSetupRules.autostartScreens("honor")[0][0]);
        assertEquals("com.transsion.phonemaster", PhoneSetupRules.autostartScreens("itel")[0][0]);
        assertEquals("com.asus.mobilemanager", PhoneSetupRules.autostartScreens("asus")[0][0]);
        assertEquals("com.lenovo.security", PhoneSetupRules.autostartScreens("lenovo")[0][0]);
        for (String brand : new String[] { "google", "samsung", "motorola", "nokia", "nothing", "other" })
            assertEquals(0, PhoneSetupRules.autostartScreens(brand).length);
    }
}
