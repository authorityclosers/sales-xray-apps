package com.authorityclosers.salesxray;

import java.net.URI;
import java.util.regex.Pattern;

/** Shared by Android links, notifications, shortcuts, popups and document loads. */
final class DialerRoutes {
    private static final String ID = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern SCREEN = Pattern.compile(
        "/(?:dashboard|calls|analysis/calls|settings|privacy|terms|contact|help/your-data|data-deletion|account-closed|login)/?"
        + "|/organisation/invites/?(?:\\?invite_id=" + ID + ")?"
        + "|/leads/?(?:\\?(?:lead=" + ID + "|view=follow_ups|nudge=1))?");

    static String screen(String path) {
        if (path == null) return null;
        if (path.startsWith("/leads#lead=")) path = path.replace('#', '?');
        return SCREEN.matcher(path).matches() ? path : null;
    }

    static String link(String url, String site) {
        if (site == null || url == null || !url.startsWith(site + "/")) return null;
        return screen(url.substring(site.length()));
    }

    static boolean auth(String url, String site) {
        if (site == null || !url.startsWith(site + "/")) return false;
        try {
            String path = URI.create(url).getRawPath();
            return "/auth/complete".equals(path) || "/auth/complete/".equals(path)
                || "/v1/auth/google/app-exchange".equals(path);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
