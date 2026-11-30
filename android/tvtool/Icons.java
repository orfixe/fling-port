// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.Base64;
import android.util.DisplayMetrics;

import java.io.ByteArrayOutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Flingport's helper on the TV (app_process as the shell user; pushed over ADB, a few KB).
 *    <size> <pkg|component>...  each package's label and icon (PNG, base64) — the tiles
 *    apps <size>                every app the TV's launcher shows, with label and icon
 *    info                       the TV: model, Android, screen, memory, storage, uptime
 *    list                       every installed package (the app manager): see list()
 *    perms <pkg>                its runtime permissions: name, granted (1/0), label
 *  One line per item, fields split by tabs. Reads only; changes nothing on the TV. */
public final class Icons {
    private static PackageManager pm;

    public static void main(String[] args) throws Exception {
        android.os.Looper.prepareMainLooper();
        Object at = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Context ctx = (Context) at.getClass().getMethod("getSystemContext").invoke(at);
        pm = ctx.getPackageManager();
        if (args.length > 0 && args[0].equals("info")) info(ctx);
        else if (args.length > 1 && args[0].equals("apps")) apps(Integer.parseInt(args[1]));
        else if (args.length > 0 && args[0].equals("list")) list();
        else if (args.length > 1 && args[0].equals("perms")) perms(args[1]);
        else {
            int size = Integer.parseInt(args[0]);
            for (int i = 1; i < args.length; i++) one(args[i], size);
        }
        System.out.flush();
        System.exit(0);
    }

    private static void one(String pkg, int size) {
        if (pkg.indexOf('/') > 0) {                     // a component (the screensaver): its own name
            try {
                android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(pkg);
                System.out.println(pkg + "\t" + clean(pm.getServiceInfo(cn, 0).loadLabel(pm)) + "\t");
            } catch (Throwable t) {
                System.out.println(pkg + "\t\t");
            }
            return;
        }
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            System.out.println(pkg + "\t" + clean(pm.getApplicationLabel(ai)) + "\t" + png(icon(ai), size));
        } catch (Throwable t) {
            System.out.println(pkg + "\t\t");
        }
    }

    /** What the launcher lists (Leanback first, then phone-style apps), each once. */
    private static void apps(int size) {
        Set<String> seen = new HashSet<>();
        for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            List<ResolveInfo> l = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0);
            for (ResolveInfo r : l) {
                String pkg = r.activityInfo.packageName;
                if (seen.add(pkg)) one(pkg, size);
            }
        }
    }

    /** The sharpest icon the app has: its xxxhdpi drawable, not whatever the TV's density picks. */
    private static Drawable icon(ApplicationInfo ai) {
        try {
            if (ai.icon != 0) {
                Drawable d = pm.getResourcesForApplication(ai).getDrawableForDensity(ai.icon, DisplayMetrics.DENSITY_XXXHIGH, null);
                if (d != null) return d;
            }
        } catch (Throwable ignored) {}
        return pm.getApplicationIcon(ai);
    }

    private static String png(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, size, size);
        d.draw(new Canvas(b));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
    }

    private static void info(Context ctx) {
        kv("manufacturer", Build.MANUFACTURER);
        kv("model", Build.MODEL);
        kv("android", Build.VERSION.RELEASE);
        kv("security", Build.VERSION.SECURITY_PATCH);
        try {
            DisplayMetrics m = new DisplayMetrics();
            android.view.Display d = ((android.hardware.display.DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(0);
            d.getRealMetrics(m);
            kv("screen", m.widthPixels + "x" + m.heightPixels);
            kv("refresh", String.valueOf(Math.round(d.getRefreshRate())));
        } catch (Throwable ignored) {}
        try {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            ((ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mi);
            kv("ram_total", String.valueOf(mi.totalMem));
            kv("ram_free", String.valueOf(mi.availMem));
        } catch (Throwable ignored) {}
        try {
            StatFs s = new StatFs("/data");
            kv("disk_total", String.valueOf(s.getTotalBytes()));
            kv("disk_free", String.valueOf(s.getAvailableBytes()));
        } catch (Throwable ignored) {}
        kv("uptime", String.valueOf(SystemClock.elapsedRealtime() / 1000));
        kv("apps", String.valueOf(pm.getInstalledPackages(0).size()));
    }

    /** One line per package, tab-separated:
     *  pkg, label, versionName, versionCode, flags, firstInstall ms, lastUpdate ms, size bytes
     *  (-1 unknown), launch component (empty: none), APK count.
     *  flags: s system, u updated system app, d disabled, r removed for this user (still on the TV). */
    private static void list() {
        java.util.Map<String, Long> sizes = diskstats();
        int match = PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_UNINSTALLED_PACKAGES;
        for (android.content.pm.PackageInfo p : pm.getInstalledPackages(match)) {
            try {
                ApplicationInfo ai = p.applicationInfo;
                if (ai == null) continue;
                StringBuilder f = new StringBuilder();
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) f.append('s');
                if ((ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) f.append('u');
                int st = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
                try { st = pm.getApplicationEnabledSetting(p.packageName); } catch (Throwable ignored) {}
                if (st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED || st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                        || (st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && !ai.enabled)) f.append('d');
                if ((ai.flags & ApplicationInfo.FLAG_INSTALLED) == 0) f.append('r');
                Intent li = null;
                try { li = pm.getLeanbackLaunchIntentForPackage(p.packageName); } catch (Throwable ignored) {}
                if (li == null) try { li = pm.getLaunchIntentForPackage(p.packageName); } catch (Throwable ignored) {}
                String comp = li != null && li.getComponent() != null ? li.getComponent().flattenToShortString() : "";
                Long size = sizes.get(p.packageName);
                int apks = 1 + (ai.splitSourceDirs == null ? 0 : ai.splitSourceDirs.length);
                long code = Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
                System.out.println(p.packageName + "\t" + clean(pm.getApplicationLabel(ai)) + "\t" + clean(p.versionName == null ? "" : p.versionName)
                        + "\t" + code + "\t" + f + "\t" + p.firstInstallTime + "\t" + p.lastUpdateTime
                        + "\t" + (size == null ? -1 : size) + "\t" + comp + "\t" + apks);
            } catch (Throwable t) {
                System.out.println(p.packageName + "\t\t\t0\t\t0\t0\t-1\t\t1");
            }
        }
    }

    /** App + data + cache size of each package, as Android last counted it (dumpsys diskstats, about daily). */
    private static java.util.Map<String, Long> diskstats() {
        java.util.Map<String, Long> m = new java.util.HashMap<>();
        try {
            Process pr = Runtime.getRuntime().exec(new String[]{"dumpsys", "diskstats"});
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(pr.getInputStream(), "UTF-8"));
            String[] names = null;
            long[][] parts = new long[3][];
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("Package Names: ")) names = arr(line).split(",");
                else if (line.startsWith("App Sizes: ")) parts[0] = nums(line);
                else if (line.startsWith("App Data Sizes: ")) parts[1] = nums(line);
                else if (line.startsWith("Cache Sizes: ")) parts[2] = nums(line);
            }
            pr.waitFor();
            if (names == null) return m;
            for (int i = 0; i < names.length; i++) {
                long sum = 0;
                boolean any = false;
                for (long[] p : parts) if (p != null && i < p.length) { sum += p[i]; any = true; }
                if (any) m.put(names[i].trim().replace("\"", ""), sum);
            }
        } catch (Throwable ignored) {}
        return m;
    }

    private static String arr(String line) {
        int a = line.indexOf('['), b = line.lastIndexOf(']');
        return a >= 0 && b > a ? line.substring(a + 1, b) : "";
    }

    private static long[] nums(String line) {
        String[] s = arr(line).split(",");
        long[] out = new long[s.length];
        for (int i = 0; i < s.length; i++) try { out[i] = Long.parseLong(s[i].trim()); } catch (NumberFormatException e) { out[i] = 0; }
        return out;
    }

    /** The runtime ("dangerous") permissions the package asks for: name, 1 granted / 0 not, label. */
    private static void perms(String pkg) throws Exception {
        android.content.pm.PackageInfo p = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS
                | PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_UNINSTALLED_PACKAGES);
        if (p.requestedPermissions == null) return;
        for (int i = 0; i < p.requestedPermissions.length; i++) {
            String name = p.requestedPermissions[i];
            try {
                android.content.pm.PermissionInfo pi = pm.getPermissionInfo(name, 0);
                int base = Build.VERSION.SDK_INT >= 28 ? pi.getProtection() : pi.protectionLevel & android.content.pm.PermissionInfo.PROTECTION_MASK_BASE;
                if (base != android.content.pm.PermissionInfo.PROTECTION_DANGEROUS) continue;
                boolean granted = p.requestedPermissionsFlags != null
                        && (p.requestedPermissionsFlags[i] & android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                System.out.println(name + "\t" + (granted ? 1 : 0) + "\t" + clean(pi.loadLabel(pm)));
            } catch (Throwable ignored) {}           // a permission no one defines on this TV
        }
    }

    private static void kv(String k, String v) { System.out.println(k + "\t" + (v == null ? "" : v)); }

    private static String clean(CharSequence s) { return String.valueOf(s).replace('\t', ' ').replace('\n', ' '); }
}
