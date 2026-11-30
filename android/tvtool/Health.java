// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

/** The TV's state and its problems, for Fling Agent (the app on the TV) and for the one-off
 *  `app_process … app.fling.tv.Agent health` over ADB. Plain Java, Android 5.0 (API 21) on.
 *
 *  Problem codes (Flingport words them for people and fixes the ones it can):
 *    net_standby_off  Android's Low Power Standby is on: the network goes off in standby
 *    vendor_suspend   the maker's deep sleep (Xiaomi) turns the network off in standby
 *    wifi_sleeps      the Wi-Fi sleep policy lets Wi-Fi sleep with the screen off
 *    disk_low         little free storage (apps fail to update / install)
 *    ram_low          little free memory right now (apps get closed, LIVE stutters)
 *    hot              a temperature sensor at 85 °C or more
 *    wifi_weak        weak Wi-Fi signal (below −75 dBm): the remote and LIVE lag
 *    adb_off          ADB switched off on the TV (Flingport loses apps, LIVE, files) */
public final class Health {
    private Health() {}

    /** The settings that keep the network on in standby: name, the value to keep. */
    public static final String[][] KEEP = {
            {"low_power_standby_enabled", "0"},
            {"wifi_sleep_policy", "2"},
            {"sleep_mode_mitv_go_suspend", "0"},
    };
    /** Problems the agent can fix by itself (with WRITE_SECURE_SETTINGS granted over ADB). */
    public static final String[] FIXABLE = {"net_standby_off", "wifi_sleeps", "vendor_suspend"};

    /** [key, value] rows; problems as ["problem", "<code>\t<detail>"]. */
    public static List<String[]> collect(Context ctx) {
        List<String[]> out = new ArrayList<>();
        ContentResolver cr = ctx.getContentResolver();
        kv(out, "manufacturer", Build.MANUFACTURER);
        kv(out, "model", Build.MODEL);
        kv(out, "android", Build.VERSION.RELEASE);
        kv(out, "sdk", String.valueOf(Build.VERSION.SDK_INT));
        kv(out, "abis", join(Build.SUPPORTED_ABIS));
        kv(out, "uptime", String.valueOf(SystemClock.elapsedRealtime() / 1000));
        try {
            kv(out, "interactive", ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive() ? "1" : "0");
        } catch (Throwable ignored) {}

        // Android 13+: apps may not read this hidden setting any more (null) — PowerManager tells
        String lps = lowPowerStandby(ctx, cr);
        kv(out, "low_power_standby", lps);
        if ("1".equals(lps)) problem(out, "net_standby_off", "low_power_standby_enabled=1");
        String suspend = global(cr, "sleep_mode_mitv_go_suspend");
        kv(out, "vendor_suspend", suspend);
        if ("1".equals(suspend)) problem(out, "vendor_suspend", "sleep_mode_mitv_go_suspend=1");
        String wsp = global(cr, "wifi_sleep_policy");
        kv(out, "wifi_sleep_policy", wsp);
        if (wsp != null && !"2".equals(wsp)) problem(out, "wifi_sleeps", "wifi_sleep_policy=" + wsp);
        String adb = global(cr, "adb_enabled");
        kv(out, "adb_enabled", adb);
        if ("0".equals(adb)) problem(out, "adb_off", "adb_enabled=0");

        try {
            StatFs s = new StatFs("/data");
            long total = s.getTotalBytes(), free = s.getAvailableBytes();
            kv(out, "disk_total", String.valueOf(total));
            kv(out, "disk_free", String.valueOf(free));
            if (free < 500L * 1024 * 1024 || (total > 0 && free * 100 / total < 5)) {
                problem(out, "disk_low", (free / (1024 * 1024)) + " MB");
            }
        } catch (Throwable ignored) {}
        try {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            ((ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
            kv(out, "ram_total", String.valueOf(mi.totalMem));
            kv(out, "ram_free", String.valueOf(mi.availMem));
            if (mi.lowMemory || mi.availMem < 150L * 1024 * 1024) {
                problem(out, "ram_low", (mi.availMem / (1024 * 1024)) + " MB");
            }
        } catch (Throwable ignored) {}

        try {
            NetworkInfo ni = ((ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE)).getActiveNetworkInfo();
            kv(out, "network", ni == null ? "none" : ni.getTypeName().toLowerCase(java.util.Locale.ROOT));
        } catch (Throwable ignored) {}
        int rssi = wifiRssi();
        if (rssi != Integer.MIN_VALUE) {
            kv(out, "wifi_rssi", String.valueOf(rssi));
            if (rssi < -75) problem(out, "wifi_weak", rssi + " dBm");
        }

        int hottest = Integer.MIN_VALUE;
        String where = "";
        File[] zones = new File("/sys/class/thermal").listFiles();
        if (zones != null) {
            for (File z : zones) {
                if (!z.getName().startsWith("thermal_zone")) continue;
                String t = read(new File(z, "temp"));
                if (t == null) continue;
                try {
                    int v = Integer.parseInt(t.trim());
                    if (v > 1000) v /= 1000;                  // most report milli-degrees
                    if (v > hottest && v < 150) {
                        hottest = v;
                        String type = read(new File(z, "type"));
                        where = type == null ? z.getName() : type.trim();
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        if (hottest != Integer.MIN_VALUE) {
            kv(out, "temp_c", String.valueOf(hottest));
            kv(out, "temp_zone", where);
            if (hottest >= 85) problem(out, "hot", hottest + " °C");
        }
        return out;
    }

    /** Put the KEEP settings back where they differ (needs WRITE_SECURE_SETTINGS); what changed. */
    public static List<String> fix(Context ctx) {
        List<String> done = new ArrayList<>();
        ContentResolver cr = ctx.getContentResolver();
        for (String[] k : KEEP) {
            String have = k[0].equals("low_power_standby_enabled") ? lowPowerStandby(ctx, cr) : global(cr, k[0]);
            if (k[0].startsWith("sleep_mode_mitv") && have == null) continue;   // not a Xiaomi box
            if (k[0].equals("low_power_standby_enabled") && have.isEmpty()) continue;   // none on this TV
            if (k[1].equals(have)) continue;
            try {
                if (Settings.Global.putString(cr, k[0], k[1])) done.add(k[0] + "=" + k[1]);
            } catch (SecurityException e) {
                return done;                                 // the permission isn't granted
            } catch (Throwable ignored) {}
        }
        return done;
    }

    /** "1" / "0" for Low Power Standby, "" when the TV has none or it can't be told. */
    static String lowPowerStandby(Context ctx, ContentResolver cr) {
        if (Build.VERSION.SDK_INT < 33) return "";
        try {
            Object pm = ctx.getSystemService(Context.POWER_SERVICE);
            Object on = pm.getClass().getMethod("isLowPowerStandbyEnabled").invoke(pm);
            return Boolean.TRUE.equals(on) ? "1" : "0";
        } catch (Throwable ignored) {}
        String v = global(cr, "low_power_standby_enabled");     // the shell (app_process) may read it
        return v == null ? "" : v;
    }

    static int wifiRssi() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/net/wireless"))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.contains(":") || line.startsWith("Inter") || line.startsWith("face")) continue;
                String[] f = line.split("\\s+");
                if (f.length >= 4) {
                    int dbm = Math.round(Float.parseFloat(f[3].replace(".", "")));
                    if (dbm > 0) dbm -= 256;                   // some drivers report unsigned
                    if (dbm < 0 && dbm > -120) return dbm;
                }
            }
        } catch (Throwable ignored) {}
        return Integer.MIN_VALUE;
    }

    static String global(ContentResolver cr, String name) {
        try {
            return Settings.Global.getString(cr, name);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String read(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            return r.readLine();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String join(String[] a) {
        StringBuilder b = new StringBuilder();
        for (String s : a) {
            if (b.length() > 0) b.append(',');
            b.append(s);
        }
        return b.toString();
    }

    private static void kv(List<String[]> out, String k, String v) {
        out.add(new String[]{k, v == null ? "" : clean(v)});
    }

    private static void problem(List<String[]> out, String code, String detail) {
        out.add(new String[]{"problem", code + "\t" + clean(detail)});
    }

    static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ');
    }
}
