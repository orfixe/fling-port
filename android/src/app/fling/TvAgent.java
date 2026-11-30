// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fling Agent (app.fling.tv, assets/tv-agent.apk) put on the TV over ADB; the same steps as
 *  desktop/fling_tvagent.py ensure(). Background thread. */
final class TvAgent {
    private TvAgent() {}

    static final String PKG = "app.fling.tv";
    /** android/tvagent/AndroidManifest.xml versionCode. */
    static final int VERSION_CODE = 6;
    private static final String APK = "/data/local/tmp/fling-agent.apk";
    private static final Pattern CODE = Pattern.compile("versionCode=(\\d+)");

    /** The agent's versionCode on the TV, 0 when it isn't there. */
    static int installed(AdbLink link) throws IOException {
        Matcher m = CODE.matcher(link.shell("dumpsys package " + PKG + " | grep -m1 versionCode", 8000));
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    static int installed(Adb adb, String host) throws Exception {
        try (AdbLink link = AdbLink.open(adb, host, 5555)) { return installed(link); }
    }

    static void install(Context c, Adb adb, String host) throws Exception {
        byte[] apk = Guard.asset(c, "tv-agent.apk");
        try (AdbLink link = AdbLink.open(adb, host, 5555)) {
            if (installed(link) < VERSION_CODE) {
                link.push(apk, APK, 0100644);
                String out = link.shell("pm install -r " + APK, 120000);
                if (out.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || out.contains("signatures do not match")) {
                    link.shell("pm uninstall " + PKG, 30000);
                    out = link.shell("pm install " + APK, 120000);
                }
                link.shell("rm -f " + APK, 5000);
                if (!out.contains("Success")) throw new IOException(out.trim());
            }
            int sdk = 0;
            try { sdk = Integer.parseInt(link.shell("getprop ro.build.version.sdk", 5000).trim()); } catch (NumberFormatException ignored) {}
            link.shell("pm grant " + PKG + " android.permission.WRITE_SECURE_SETTINGS", 12000);
            link.shell("appops set " + PKG + " SYSTEM_ALERT_WINDOW allow", 12000);
            link.shell("appops set " + PKG + " GET_USAGE_STATS allow", 12000);
            if (sdk >= 27) link.shell("cmd notification allow_listener " + PKG + "/" + PKG + ".MediaListener", 12000);
            if (sdk >= 33) link.shell("pm grant " + PKG + " android.permission.POST_NOTIFICATIONS", 12000);
            link.shell("am " + (sdk >= 26 || sdk == 0 ? "start-foreground-service" : "startservice") + " -n " + PKG + "/.AgentService", 12000);
        }
    }
}
