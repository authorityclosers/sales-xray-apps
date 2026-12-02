package com.authorityclosers.salesxray;

import java.net.URI;

/** Public app links carry a path, never credentials or an arbitrary navigation origin. */
final class AppLinkRules {
    static String path(String value, String server) {
        try {
            URI url = new URI(value);
            URI base = new URI(server);
            if (!"https".equals(url.getScheme()) || !"app.salesxray.in".equals(url.getHost())
                || !url.getHost().equals(base.getHost()) || url.getUserInfo() != null
                || url.getPort() != -1 || url.getFragment() != null) return null;
            String path = url.getRawPath();
            if (path == null || path.contains("%") || path.contains("..") || path.contains("\\")) return null;
            if (!(path.equals("/leads") || path.startsWith("/leads/")
                || path.equals("/analysis") || path.startsWith("/analysis/")
                || path.equals("/dashboard") || path.equals("/dashboard/"))) return null;
            return path + (url.getRawQuery() == null ? "" : "?" + url.getRawQuery());
        } catch (Exception invalid) {
            return null;
        }
    }
}
