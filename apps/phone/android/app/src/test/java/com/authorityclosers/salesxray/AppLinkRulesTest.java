package com.authorityclosers.salesxray;

import static org.junit.Assert.*;
import org.junit.Test;

public class AppLinkRulesTest {
    private static final String APP = "https://app.salesxray.in";

    @Test public void canonicalAppLinksPreserveThePageAndQuery() {
        assertEquals("/leads/fictional?tab=notes", AppLinkRules.path(APP + "/leads/fictional?tab=notes", APP));
        assertEquals("/dashboard", AppLinkRules.path(APP + "/dashboard", APP));
    }

    @Test public void linksCannotCrossEnvironmentOrNavigateOutsideUserPages() {
        for (String value : new String[] {
            "https://app.salesxray.in.evil.example/leads", "https://user@app.salesxray.in/leads",
            APP + ":443/leads", APP + "/v1/auth/google/callback", APP + "/leads/../v1/auth",
            APP + "/%2F%2Fevil.example", APP + "/leads#redirect=evil", "http://app.salesxray.in/leads"
        }) assertNull(value, AppLinkRules.path(value, APP));
        assertNull(AppLinkRules.path(APP + "/leads", "https://app-staging.salesxray.in"));
    }
}
