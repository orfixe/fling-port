// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The TV behind an Android TV box: its own volume, not the box's (as desktop/fling_tvaudio.py).
 *
 *  A box (Xiaomi Mi TV Stick and the like) plugged into a TV keeps its own volume at the top and
 *  the TV does the real volume. Over HDMI-CEC a Samsung TV takes the box's volume keys and does
 *  nothing. So when the box's CEC says its TV is a Samsung (vendor 0x0000F0, read once over ADB
 *  with `dumpsys hdmi_control` and remembered) and Fling knows exactly one Samsung it has a
 *  permission token for, the volume keys go to that TV over its own network remote, and the
 *  level is read back over UPnP (RenderingControl GetVolume / GetMute, port 9197). */
final class TvAudio {
    static final int SAMSUNG_CEC_VENDOR = 0xF0;
    private static final Pattern TV_LINE = Pattern.compile("logical_address: 0x00 .*?vendor_id: (\\d+)");
    private static final String RC = "urn:schemas-upnp-org:service:RenderingControl:1";

    private final SharedPreferences prefs;
    private final Samsung sam;
    /** The TV's level 0–100 and mute, as last read; -1: unknown. */
    volatile int level = -1;
    volatile boolean muted;
    volatile long readAt;
    private volatile String levelOf;

    TvAudio(Context c, Samsung sam) {
        this.prefs = c.getSharedPreferences("tvaudio", Context.MODE_PRIVATE);
        this.sam = sam;
    }

    /** The TV's CEC vendor id from `dumpsys hdmi_control` (logical address 0), or null. */
    static Integer tvVendor(String dumpsys) {
        if (dumpsys == null) return null;
        for (String line : dumpsys.split("\n")) {
            Matcher m = TV_LINE.matcher(line);
            if (m.find()) try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    boolean knowsVendor(String box) { return prefs.contains("cec_" + box); }

    /** Some box Fling saw says over CEC that its TV is a Samsung (the setting matters only then). */
    static boolean seenSamsungBox(Context c) {
        for (Object v : c.getSharedPreferences("tvaudio", Context.MODE_PRIVATE).getAll().values())
            if (v instanceof Integer && (Integer) v == SAMSUNG_CEC_VENDOR) return true;
        return false;
    }

    /** Over ADB, once per box (slow: off the main thread). */
    void probe(Adb adb, String box) {
        if (box == null || knowsVendor(box)) return;
        try {
            Integer v = tvVendor(adb.shell(box, "dumpsys hdmi_control | grep -m4 logical_address"));
            Diag.log("tvaudio", "cec " + box + ": TV vendor " + v);
            if (v != null) prefs.edit().putInt("cec_" + box, v).apply();
        } catch (Exception e) { Diag.log("tvaudio", "cec: " + e.getMessage()); }
    }

    /** The Samsung TV the box `box` is plugged into, or null (then the box's own volume is used). */
    String tv(String box, boolean enabled) {
        if (!enabled || box == null || sam.handles(box)) return null;
        if (prefs.getInt("cec_" + box, -1) != SAMSUNG_CEC_VENDOR) return null;
        // the Samsung TVs Fling was allowed on; none: the only one it knows (it asks "Allow?" once)
        List<String> c = new ArrayList<>(), all = new ArrayList<>();
        for (Discovery.Device d : sam.known()) {
            all.add(d.host);
            if (sam.hasToken(d.host)) c.add(d.host);
        }
        if (c.isEmpty()) c = all;
        return c.size() == 1 ? c.get(0) : null;
    }

    /** Reads the level and mute of `tv` (slow). False when the TV didn't answer. */
    boolean read(String tv) {
        try {
            Matcher m = Pattern.compile("<CurrentVolume>(\\d+)<").matcher(soap(tv, "GetVolume"));
            if (!m.find()) return false;
            boolean mu = false;
            try {
                Matcher mm = Pattern.compile("<CurrentMute>(\\d)<").matcher(soap(tv, "GetMute"));
                mu = mm.find() && mm.group(1).equals("1");
            } catch (Exception ignored) {}
            level = Math.max(0, Math.min(100, Integer.parseInt(m.group(1))));
            muted = mu;
            levelOf = tv;
            readAt = android.os.SystemClock.elapsedRealtime();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Some level of `tv` is known (maybe a little old): its volume line stays on screen. */
    boolean known(String tv) { return tv != null && tv.equals(levelOf) && level >= 0; }

    /** A fresh level of `tv` is known (read in the last 12 s). */
    boolean fresh(String tv) {
        return tv != null && tv.equals(levelOf) && level >= 0 && android.os.SystemClock.elapsedRealtime() - readAt < 12000;
    }

    /** Sets the TV's level at once (UPnP SetVolume): no key-by-key walk. False when it refused. */
    boolean set(String tv, int lvl) {
        int v = Math.max(0, Math.min(100, lvl));
        try {
            soap(tv, "SetVolume", "<DesiredVolume>" + v + "</DesiredVolume>");
            level = v;
            levelOf = tv;
            readAt = android.os.SystemClock.elapsedRealtime();
            return true;
        } catch (Exception e) {
            Diag.log("tvaudio", "SetVolume: " + e.getMessage());
            return false;
        }
    }

    private static String soap(String ip, String action) throws Exception { return soap(ip, action, ""); }

    private static String soap(String ip, String action, String args) throws Exception {
        String body = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:" + action + " xmlns:u=\"" + RC + "\"><InstanceID>0</InstanceID><Channel>Master</Channel>" + args
                + "</u:" + action + "></s:Body></s:Envelope>";
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + ip + ":9197/upnp/control/RenderingControl1").openConnection();
        c.setConnectTimeout(2500);
        c.setReadTimeout(2500);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
        c.setRequestProperty("SOAPACTION", "\"" + RC + "#" + action + "\"");
        try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
        try (InputStream in = c.getInputStream()) {
            return new String(Samsung.readAll(in, 8192), StandardCharsets.UTF_8);
        } finally { c.disconnect(); }
    }
}
