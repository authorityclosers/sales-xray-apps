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

    @Test public void alertsOpenOnlyTheLeadOrList() {
        for (String path : new String[]{"/leads#lead=" + ID + "&call=1", "/leads?lead=" + ID + "&call=1&n=5",
                "/leads/#lead=" + ID + "&report=" + ID, "/leads#lead=" + ID + "&after_call=" + ID,
                "/leads#lead=" + ID + "&chat=whatsapp", "/leads?lead=" + ID + "&next=/apps"}) {
            assertEquals("/leads?lead=" + ID, DialerRoutes.alert(path));
            assertEquals("/leads?lead=" + ID, DialerRoutes.intentLink(SITE + path, SITE));
            assertNull(DialerRoutes.link(SITE + path, SITE));
        }
        assertEquals("/leads", DialerRoutes.alert("/leads?due=late"));
        assertEquals("/leads", DialerRoutes.intentLink(SITE + "/leads/?due=today&call=1", SITE));
        for (String path : new String[]{"/leads#lead=invalid&call=1", "/leads?lead=" + ID + "x&call=1",
                "/leads#report=" + ID, "/leads/other?lead=" + ID, "/leads?call=1", "/growth/"}) {
            assertNull(DialerRoutes.alert(path));
            assertNull(DialerRoutes.intentLink(SITE + path, SITE));
        }
        assertNull(DialerRoutes.intentLink(SITE + ".example/leads#lead=" + ID + "&call=1", SITE));
    }

    @Test public void onlyTopLevelCompanyHtmlGetsTheInlineChannel() {
        String url = SITE + "/leads?lead=" + ID;
        assertTrue(DialerRoutes.inlineChannel(url, SITE, true, "text/html"));
        assertFalse(DialerRoutes.inlineChannel(url, SITE, false, "text/html"));
        assertFalse(DialerRoutes.inlineChannel(url, SITE, true, "text/x-component"));
        for (String path : new String[]{"/", "/auth/complete", "/dashboard/?_rsc=abc",
                "/leads/index.txt", ".example/dashboard/", ":444/dashboard/", "@example.org/dashboard/"})
            assertFalse(path, DialerRoutes.inlineChannel(SITE + path, SITE, true, "text/html"));
    }

    @Test public void channelPrecedesEveryPageScriptAndRespectsPagePolicy() {
        String prefix = "<!doctype html><html><head>";
        String rest = "<meta charset=utf-8><script async src='first.js'></script></head><body>✓</body></html>";
        assertEquals(prefix + "<script>init()</script>" + rest, DialerRoutes.withChannel(prefix + rest, "init()"));
        assertNull(DialerRoutes.withChannel(prefix + "<meta http-equiv='Content-Security-Policy'>" + rest, "init()"));
        assertNull(DialerRoutes.withChannel("<SCRIPT></SCRIPT>" + prefix + rest, "init()"));
        assertNull(DialerRoutes.withChannel(rest, "init()"));
        assertNull(DialerRoutes.withChannel(prefix + rest, "</ScRiPt>"));
    }

    @Test public void appUpdateOnlyOpensOurListingFromATap() {
        String listing = "https://play.google.com/store/apps/details?id=com.authorityclosers.salesxray";
        assertTrue(DialerRoutes.appUpdate(listing, true, false, "GET"));
        assertFalse(DialerRoutes.appUpdate(listing, false, false, "GET"));
        assertFalse(DialerRoutes.appUpdate(listing, true, true, "GET"));
        assertFalse(DialerRoutes.appUpdate(listing, true, false, "POST"));
        assertNull(DialerRoutes.link(listing, SITE));
        for (String url : new String[]{null, listing + ".dev", listing + "&id=other", listing + "#other",
                listing.replace("play.google.com", "play.google.com.example"), listing.replace("https:", "http:"),
                "market://details?id=com.authorityclosers.salesxray", "intent://open"})
            assertFalse(url, DialerRoutes.appUpdate(url, true, false, "GET"));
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
