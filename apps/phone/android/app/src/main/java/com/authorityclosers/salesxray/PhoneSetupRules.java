package com.authorityclosers.salesxray;

/** OEM routes are best-effort; an unavailable/private activity falls back to this app's settings. */
final class PhoneSetupRules {
    static final String[] BRANDS = { "xiaomi", "samsung", "oppo", "realme", "oneplus", "vivo", "huawei", "honor",
        "tecno", "infinix", "itel", "asus", "lenovo", "motorola", "nokia", "nothing", "google" };
    private PhoneSetupRules() {}

    static String guide(String family) {
        switch (family == null ? "other" : family) {
            case "oneplus": case "oppo": case "realme": return "oplus";
            case "huawei": case "honor": return "huawei";
            case "tecno": case "infinix": case "itel": return "transsion";
            case "motorola": case "nokia": case "nothing": case "google": return "google_share";
            case "xiaomi": case "samsung": case "vivo": return family;
            default: return "generic";
        }
    }

    static String[][] autostartScreens(String family) {
        switch (family == null ? "other" : family) {
            case "xiaomi": return new String[][] {
                { "com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity" } };
            case "oppo": case "realme": case "oneplus": return new String[][] {
                { "com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity" },
                { "com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity" },
                { "com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity" },
                { "com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity" } };
            case "vivo": return new String[][] {
                { "com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity" },
                { "com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity" } };
            case "huawei": return new String[][] {
                { "com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity" } };
            case "honor": return new String[][] {
                { "com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity" },
                { "com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity" } };
            case "tecno": case "infinix": case "itel": return new String[][] {
                { "com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity" },
                { "com.transsion.phonemaster", "com.cyin.himgr.MainActivity" } };
            case "asus": return new String[][] {
                { "com.asus.mobilemanager", "com.asus.mobilemanager.powersaver.PowerSaverSettings" },
                { "com.asus.mobilemanager", "com.asus.mobilemanager.MainActivity" } };
            case "lenovo": return new String[][] {
                { "com.lenovo.security", "com.lenovo.security.purebackground.PureBackgroundActivity" },
                { "com.lenovo.safecenter", "com.lenovo.safecenter.MainTab.LeSafeMainActivity" } };
            default: return new String[0][]; // Includes Samsung/Google/Motorola/Nokia/Nothing: App info > Battery.
        }
    }
}
