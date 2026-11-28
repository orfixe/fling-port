// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** TV cleanup (as desktop/fling_tvtweaks.py): switch off the maker's ad, promo and telemetry
 *  preinstalls on an Android TV, reversibly, only when the person asks.
 *
 *  Looks (read-only): getprop, settings get, `pm list packages` (and -d), what answers Home.
 *  Offers only packages from the lists (assets/tv-cleanup.json, the same lists as on the PC) that
 *  are installed on this TV, never Home, the keyboard in use or anything protected.
 *  Switches off with `pm disable-user --user 0 <pkg>`, one package per command. Never uninstalls,
 *  never clears data. Every change is remembered per TV, so "Restore all" turns exactly those
 *  back on. Optional: animation scales 0.5, the old values kept and put back. */
final class TvCleanup {
    static final String SAFE = "safe", CAUTION = "caution", EXPERT = "expert";
    static final String[] RISKS = {SAFE, CAUTION, EXPERT};
    static final String[] ANIM_KEYS = {"window_animation_scale", "transition_animation_scale", "animator_duration_scale"};
    static final String ANIM_FAST = "0.5";
    private static final Pattern PKG = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern ANIM_VAL = Pattern.compile("\\d{1,2}(?:\\.\\d{1,3})?");
    private static final Pattern SERIAL = Pattern.compile("[\\w.:-]{3,64}");

    static final class Tweak {
        String pkg, vendor, risk, name, ru, en;
        boolean matches(String p) {
            if (pkg.endsWith(".*")) return p.startsWith(pkg.substring(0, pkg.length() - 1)) && p.length() > pkg.length() - 1;
            return p.equals(pkg);
        }
        String desc() { return L.english() ? en : ru; }
    }

    static final class Offer {
        String pkg;
        Tweak tweak;
        boolean disabled;       // already off on the TV (by anyone)
    }

    static final class Detection {
        String ip = "", key = "", error;
        final Map<String, String> props = new LinkedHashMap<>();
        final List<String> vendors = new ArrayList<>();
        final Set<String> installed = new HashSet<>(), disabled = new HashSet<>(), guarded = new HashSet<>();
        final List<Offer> offers = new ArrayList<>();
        final Map<String, String> anim = new LinkedHashMap<>();   // key → value ("null": never set)

        Offer offer(String pkg) {
            for (Offer o : offers) if (o.pkg.equals(pkg)) return o;
            return null;
        }

        String title() {
            String maker = nz(props.get("maker"), nz(props.get("brand"), "")), model = nz(props.get("model"), "");
            if (!maker.isEmpty() && model.toLowerCase(Locale.ROOT).contains(maker.toLowerCase(Locale.ROOT))) return model;
            return (maker + " " + model).trim();
        }
    }

    static final class Result {
        final String pkg, msg;
        final boolean ok;
        Result(String pkg, boolean ok, String msg) { this.pkg = pkg; this.ok = ok; this.msg = msg; }
    }

    // ================================================================ the lists

    private static List<Tweak> tweaks;
    private static final List<String[]> VENDORS = new ArrayList<>();     // id, title, props regex, markers (tab-separated)
    private static final Set<String> PROTECTED = new HashSet<>();
    private static final List<String> PROTECTED_PREFIXES = new ArrayList<>();

    static synchronized void load(Context c) throws Exception {
        if (tweaks != null) return;
        byte[] raw;
        try (InputStream in = c.getAssets().open("tv-cleanup.json")) { raw = Samsung.readAll(in, 1 << 20); }
        JSONObject o = new JSONObject(new String(raw, StandardCharsets.UTF_8));
        JSONArray v = o.getJSONArray("vendors");
        for (int i = 0; i < v.length(); i++) {
            JSONObject x = v.getJSONObject(i);
            JSONArray m = x.getJSONArray("markers");
            StringBuilder mk = new StringBuilder();
            for (int k = 0; k < m.length(); k++) mk.append(k > 0 ? "\t" : "").append(m.getString(k));
            VENDORS.add(new String[]{x.getString("id"), x.getString("title"), x.getString("props"), mk.toString()});
        }
        JSONArray p = o.getJSONArray("protected");
        for (int i = 0; i < p.length(); i++) PROTECTED.add(p.getString(i));
        p = o.getJSONArray("protectedPrefixes");
        for (int i = 0; i < p.length(); i++) PROTECTED_PREFIXES.add(p.getString(i));
        List<Tweak> out = new ArrayList<>();
        JSONArray t = o.getJSONArray("tweaks");
        for (int i = 0; i < t.length(); i++) {
            JSONObject x = t.getJSONObject(i);
            Tweak w = new Tweak();
            w.pkg = x.getString("pkg"); w.vendor = x.getString("vendor"); w.risk = x.getString("risk");
            w.name = x.getString("name"); w.ru = x.getString("ru"); w.en = x.getString("en");
            out.add(w);
        }
        tweaks = out;
    }

    static boolean validPkg(String p) { return p != null && p.length() <= 255 && PKG.matcher(p).matches(); }

    static boolean isProtected(String pkg, Set<String> extra) {
        if (PROTECTED.contains(pkg) || extra.contains(pkg)) return true;
        for (String pre : PROTECTED_PREFIXES) if (pkg.startsWith(pre)) return true;
        return false;
    }

    /** The list entry that covers this package (exact names win over a family). */
    static Tweak tweakFor(String pkg, List<String> vendors) {
        Tweak best = null;
        for (Tweak t : tweaks) {
            if (!vendors.contains(t.vendor) || !t.matches(pkg)) continue;
            if (!t.pkg.endsWith(".*")) return t;
            if (best == null) best = t;
        }
        return best;
    }

    static String vendorTitle(String id) {
        for (String[] v : VENDORS) if (v[0].equals(id)) return v[1];
        return id;
    }

    // ================================================================ reading the TV (read-only)

    /** One fixed command line for the TV's sh (nothing from outside goes into it): key=value lines. */
    private static String probe() {
        String[][] p = {{"maker", "ro.product.manufacturer"}, {"brand", "ro.product.brand"}, {"model", "ro.product.model"},
                {"device", "ro.product.device"}, {"android", "ro.build.version.release"}, {"serial", "ro.serialno"},
                {"osname", "ro.build.version.name"}};
        StringBuilder b = new StringBuilder();
        for (String[] x : p) b.append("echo ").append(x[0]).append("=$(getprop ").append(x[1]).append("); ");
        b.append("echo ime=$(settings get secure default_input_method)");
        for (String k : ANIM_KEYS) b.append("; echo ").append(k).append("=$(settings get global ").append(k).append(")");
        return b.toString();
    }

    private static Set<String> packages(String out) {
        Set<String> s = new HashSet<>();
        for (String line : out.split("\n")) {
            String l = line.trim();
            if (l.startsWith("package:") && validPkg(l.substring(8))) s.add(l.substring(8));
        }
        return s;
    }

    static Detection detect(AdbLink link, String ip) {
        Detection d = new Detection();
        d.ip = ip;
        try {
            Map<String, String> kv = new LinkedHashMap<>();
            for (String line : link.shell(probe(), 15000).split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) kv.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
            for (String k : new String[]{"maker", "brand", "model", "device", "android", "serial", "osname"}) d.props.put(k, nz(kv.get(k), ""));
            for (String k : ANIM_KEYS) d.anim.put(k, nz(kv.get(k), "null").isEmpty() ? "null" : nz(kv.get(k), "null"));
            d.installed.addAll(packages(link.shell("pm list packages", 20000)));
            if (d.installed.size() < 10) { d.error = "pm list packages"; return d; }
            d.disabled.addAll(packages(link.shell("pm list packages -d", 20000)));
            String home = link.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME", 15000);
            for (String line : home.split("\n")) {
                String l = line.trim();
                int s = l.indexOf('/');
                if (s > 0 && validPkg(l.substring(0, s))) d.guarded.add(l.substring(0, s));
            }
            String ime = nz(kv.get("ime"), "");
            if (ime.indexOf('/') > 0) ime = ime.substring(0, ime.indexOf('/'));
            if (validPkg(ime)) d.guarded.add(ime);
        } catch (Exception e) {
            d.error = nz(e.getMessage(), e.getClass().getSimpleName());
            return d;
        }
        // who made the TV: props and marker packages; "android" is everyone
        StringBuilder hay = new StringBuilder();
        for (String k : new String[]{"maker", "brand", "model", "device"}) hay.append(d.props.get(k)).append(' ');
        String h = hay.toString().toLowerCase(Locale.ROOT);
        for (String[] v : VENDORS) {
            boolean hit = v[0].equals("android") || !v[2].isEmpty() && Pattern.compile(v[2]).matcher(h).find();
            if (!hit && !v[3].isEmpty())
                for (String m : v[3].split("\t")) { for (String p : d.installed) if (p.startsWith(m)) { hit = true; break; } if (hit) break; }
            if (!hit && v[0].equals("amazon")) hit = d.props.get("osname").toLowerCase(Locale.ROOT).contains("fire os");
            if (hit) d.vendors.add(v[0]);
        }
        String serial = d.props.get("serial");
        if (!SERIAL.matcher(serial).matches()) serial = ip;
        d.key = clean(d.props.get("maker")) + "|" + clean(d.props.get("model")) + "|" + serial;
        for (String pkg : new TreeSet<>(d.installed)) {
            if (isProtected(pkg, d.guarded)) continue;
            Tweak t = tweakFor(pkg, d.vendors);
            if (t == null) continue;
            Offer o = new Offer();
            o.pkg = pkg; o.tweak = t; o.disabled = d.disabled.contains(pkg);
            d.offers.add(o);
        }
        Collections.sort(d.offers, (a, b) -> {
            int x = rank(a.tweak.risk) - rank(b.tweak.risk);
            if (x == 0) x = d.vendors.indexOf(a.tweak.vendor) - d.vendors.indexOf(b.tweak.vendor);
            return x != 0 ? x : a.pkg.compareTo(b.pkg);
        });
        return d;
    }

    private static int rank(String risk) { return risk.equals(SAFE) ? 0 : risk.equals(CAUTION) ? 1 : 2; }
    private static String clean(String s) {
        String c = (s == null || s.isEmpty() ? "?" : s).replaceAll("[^\\w.-]+", "_");
        return c.length() > 40 ? c.substring(0, 40) : c;
    }
    private static String nz(String s, String d) { return s == null ? d : s; }
    private static String last(String out) {
        String o = out == null ? "" : out.trim();
        String l = o.isEmpty() ? "" : o.substring(o.lastIndexOf('\n') + 1).trim();
        return l.length() > 200 ? l.substring(0, 200) : l;
    }

    // ================================================================ changing the TV (only on request)

    /** Switches one offered package off. Refuses anything not offered for this TV. */
    static Result disable(AdbLink link, Detection det, String pkg) {
        if (!validPkg(pkg)) return new Result(String.valueOf(pkg), false, "bad package name");
        Offer o = det.offer(pkg);
        if (o == null || isProtected(pkg, det.guarded)) return new Result(pkg, false, "not offered for this TV");
        if (o.disabled) return new Result(pkg, true, "already off");
        try {
            String out = link.shell("pm disable-user --user 0 " + pkg, 20000);
            boolean ok = out.contains("disabled-user") && !out.contains("Error") && !out.contains("Exception");
            return new Result(pkg, ok, last(out));
        } catch (Exception e) { return new Result(pkg, false, nz(e.getMessage(), "?")); }
    }

    /** Turns a package Fling switched off back on (install-existing first if it went missing). */
    static Result enable(AdbLink link, String pkg) {
        if (!validPkg(pkg)) return new Result(String.valueOf(pkg), false, "bad package name");
        try {
            String out = link.shell("pm enable --user 0 " + pkg, 20000);
            if (out.contains("new state: enabled")) return new Result(pkg, true, last(out));
            link.shell("cmd package install-existing --user 0 " + pkg, 30000);
            String out2 = link.shell("pm enable --user 0 " + pkg, 20000);
            return new Result(pkg, out2.contains("new state: enabled"), last(out2.trim().isEmpty() ? out : out2));
        } catch (Exception e) { return new Result(pkg, false, nz(e.getMessage(), "?")); }
    }

    static boolean animApply(AdbLink link) {
        boolean ok = true;
        for (String k : ANIM_KEYS)
            try { ok &= link.shell("settings put global " + k + " " + ANIM_FAST, 10000).trim().isEmpty(); }
            catch (Exception e) { ok = false; }
        return ok;
    }

    static boolean animRestore(AdbLink link, Map<String, String> saved) {
        boolean ok = true;
        for (String k : ANIM_KEYS) {
            if (!saved.containsKey(k)) continue;
            String old = saved.get(k);
            String cmd;
            if (old == null || old.isEmpty() || old.equals("null")) cmd = "settings delete global " + k;
            else if (ANIM_VAL.matcher(old).matches()) cmd = "settings put global " + k + " " + old;
            else { ok = false; continue; }
            try { ok &= !link.shell(cmd, 10000).contains("Error"); } catch (Exception e) { ok = false; }
        }
        return ok;
    }

    // ================================================================ what Fling changed (kept per TV)

    private static SharedPreferences book(Context c) { return c.getSharedPreferences("tvcleanup", Context.MODE_PRIVATE); }

    private static JSONObject rec(Context c, String key) {
        try { return new JSONObject(book(c).getString(key, "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    private static void save(Context c, String key, JSONObject r) {
        JSONArray p = r.optJSONArray("pkgs");
        if ((p == null || p.length() == 0) && r.optJSONObject("anim") == null) book(c).edit().remove(key).commit();
        else book(c).edit().putString(key, r.toString()).commit();
    }

    /** Packages Fling switched off on this TV. */
    static List<String> mine(Context c, String key) {
        List<String> out = new ArrayList<>();
        JSONArray p = rec(c, key).optJSONArray("pkgs");
        for (int i = 0; p != null && i < p.length(); i++) if (validPkg(p.optString(i))) out.add(p.optString(i));
        return out;
    }

    /** Noted before they are switched off: a crash halfway still leaves a way back. */
    static void note(Context c, String key, List<String> pkgs) {
        try {
            JSONObject r = rec(c, key);
            Set<String> all = new TreeSet<>(mine(c, key));
            all.addAll(pkgs);
            r.put("pkgs", new JSONArray(all));
            save(c, key, r);
        } catch (Exception ignored) {}
    }

    static void drop(Context c, String key, List<String> pkgs) {
        try {
            JSONObject r = rec(c, key);
            Set<String> all = new TreeSet<>(mine(c, key));
            all.removeAll(pkgs);
            r.put("pkgs", new JSONArray(all));
            save(c, key, r);
        } catch (Exception ignored) {}
    }

    static Map<String, String> anim(Context c, String key) {
        Map<String, String> out = new LinkedHashMap<>();
        JSONObject a = rec(c, key).optJSONObject("anim");
        if (a != null) for (Iterator<String> it = a.keys(); it.hasNext(); ) { String k = it.next(); out.put(k, a.optString(k, "null")); }
        return out;
    }

    /** Keeps the values from before Fling's first change (never overwrites them with 0.5). */
    static void animNote(Context c, Detection det) {
        try {
            JSONObject r = rec(c, det.key);
            JSONObject a = r.optJSONObject("anim");
            if (a == null) a = new JSONObject();
            for (String k : ANIM_KEYS) if (!a.has(k)) a.put(k, nz(det.anim.get(k), "null"));
            r.put("anim", a);
            save(c, det.key, r);
        } catch (Exception ignored) {}
    }

    static void animClear(Context c, String key) {
        JSONObject r = rec(c, key);
        r.remove("anim");
        save(c, key, r);
    }
}
