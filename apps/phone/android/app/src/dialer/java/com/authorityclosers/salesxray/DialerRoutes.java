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

    // Only Android intents get translated. Never load an alert's action in the WebView.
    private static final Pattern LEAD_ALERT = Pattern.compile("/leads/?[?#]lead=(" + ID + ")(?:&.*)?");

    static String alert(String path) {
        if (path == null) return null;
        java.util.regex.Matcher lead = LEAD_ALERT.matcher(path);
        if (lead.matches()) return "/leads?lead=" + lead.group(1);
        if (path.matches("/leads/?[?]due=[a-z_]+(?:&.*)?")) return "/leads";
        return screen(path);
    }

    static String intentLink(String url, String site) {
        if (site == null || url == null || !url.startsWith(site + "/")) return null;
        return alert(url.substring(site.length()));
    }

    static String screen(String path) {
        if (path == null) return null;
        if (path.startsWith("/leads#lead=")) path = path.replace('#', '?');
        return SCREEN.matcher(path).matches() ? path : null;
    }

    static String link(String url, String site) {
        if (site == null || url == null || !url.startsWith(site + "/")) return null;
        return screen(url.substring(site.length()));
    }

    // Called only for BundledWeb responses. Cleanup and network callbacks are separate.
    static boolean inlineChannel(String url, String site, boolean mainFrame, String mime) {
        return mainFrame && "text/html".equals(mime) && link(url, site) != null;
    }

    static String withChannel(String html, String script) {
        // The export checks this structure too. Never put code ahead of a page policy.
        String lower = html.toLowerCase(java.util.Locale.ROOT);
        int head = html.indexOf("<head>");
        int first = lower.indexOf("<script");
        if (head < 0 || first < head + 6 || lower.contains("content-security-policy")
                || script.toLowerCase(java.util.Locale.ROOT).contains("</script")) return null;
        return html.substring(0, head + 6) + "<script>" + script + "</script>" + html.substring(head + 6);
    }

    static boolean appUpdate(String url, boolean gesture, boolean redirect, String method) {
        return gesture && !redirect && "GET".equals(method)
            && "https://play.google.com/store/apps/details?id=com.authorityclosers.salesxray".equals(url);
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
