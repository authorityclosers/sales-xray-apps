package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.junit.Test;

public class DialerRoutesTest {
    private static final String SITE = "https://app.salesxray.in";
    private static final String ID = "11111111-1111-4111-8111-111111111111";

    @Test public void linksAndNoticesUseTheSameScreens() {
        for (String path : new String[]{"/dashboard/", "/analysis/calls", "/leads", "/leads?lead=" + ID,
                "/leads?view=follow_ups", "/settings", "/help/your-data", "/privacy", "/data-deletion",
                "/organisation/invites", "/organisation/invites/?invite_id=" + ID}) {
            assertEquals(path, DialerRoutes.screen(path));
            assertEquals(path, DialerRoutes.link(SITE + path, SITE));
        }
        assertEquals("/leads?lead=" + ID, DialerRoutes.screen("/leads#lead=" + ID));
        assertTrue(DialerRoutes.auth(SITE + "/auth/complete?flow=" + ID, SITE));
    }

    @Test public void noOtherPageOrActionIsDispatched() {
        for (String path : new String[]{"/chats", "/review", "/settings/apps", "/apps", "/analysis/new",
                "/analysis/calls?view=reports", "/analysis/calls/" + ID, "/ask-dipak", "/coaching",
                "/leads?tab=sources", "/leads/money", "/leads#lead=" + ID + "&report=" + ID,
                "/leads#add=upload", "/settings#billing", "/settings/../plans", "/leads%2f..%2fapps",
                "/plans", "/pricing", "/checkout", "/organisation/invites?next=/apps", "//elsewhere",
                "/download.apk", "/auth/complete", "/login?next=/checkout", "/settings/ai-apps"}) {
            assertNull(path, DialerRoutes.screen(path));
            assertNull(path, DialerRoutes.link(SITE + path, SITE));
        }
        assertNull(DialerRoutes.link(SITE + ".example/leads", SITE));
        assertNull(DialerRoutes.link("intent://open", SITE));
    }
}
