// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The TV behind an Android TV box: its own volume, not the box's (as desktop/fling_tvaudio.py).
 *
 *  A box (Xiaomi Mi TV Stick and the like) plugged into a TV keeps its own volume at the top and
 *  the TV does the real volume. Over HDMI-CEC many TVs take the box's volume keys and do
 *  nothing. So the box's CEC names its TV's maker (the vendor id of logical address 0, read once
 *  over ADB with `dumpsys hdmi_control` and remembered; TvAudioProto has the table), and when
 *  Flingport knows exactly one TV of that maker on the Wi‑Fi, the volume goes to that TV over its
 *  own network remote:
 *    Samsung — its remote for the keys, UPnP on port 9197 for the level (as before);
 *    LG — webOS (the level, the keys); Philips — JointSpace audio/volume and its keys;
 *    Panasonic — Viera's RenderingControl and its keys; a Roku TV of that maker — its volume
 *    keys only (it says no level); anyone else (Sony, …) — the plain UPnP RenderingControl
 *    the TV answers a MediaRenderer search with.
 *  An AV receiver or soundbar on the box's CEC (address 5; the sound goes through it when
 *  mSystemAudioActivated) is looked for the same way among the UPnP renderers by its maker, and
 *  whether the box passes its own volume keys on over HDMI-CEC is read from the box (then its own
 *  level stays at the top). AudioChain picks which of them the volume goes to.
 *  Nothing but the volume is ever sent there, and nothing on the box is changed. */
final class TvAudio {
    static final int SAMSUNG_CEC_VENDOR = TvAudioProto.SAMSUNG;
    private static final String RC = "urn:schemas-upnp-org:service:RenderingControl:1";

    /** A TV of another maker found behind a box. via: webos | philips | viera | roku | upnp. */
    static final class Found {
        final String host, via, name, ctl;
        Found(String host, String via, String name, String ctl) { this.host = host; this.via = via; this.name = name; this.ctl = ctl; }
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final TvLinks links;
    private final Samsung sam;
    private final Map<String, Found> found = new ConcurrentHashMap<>();      // box → its TV
    private final Map<String, Found> avrs = new ConcurrentHashMap<>();       // box → its receiver / soundbar on the network
    private final Map<String, Long> avrTriedAt = new ConcurrentHashMap<>();
    private final Map<String, TvAudioProto.Cec> cecs = new ConcurrentHashMap<>();   // box → what its HDMI-CEC says
    private final Map<String, Long> triedAt = new ConcurrentHashMap<>();     // box → when it was looked for
    private final Map<String, int[]> scale = new ConcurrentHashMap<>();      // Philips: host → its own min, max
    private final ExecutorService io = Executors.newSingleThreadExecutor();  // keys, in order
    /** host → {level 0–100, mute 1/0, when read (elapsedRealtime)}: the TV's and the receiver's. */
    private final Map<String, long[]> levels = new ConcurrentHashMap<>();

    TvAudio(Context c, TvLinks links) {
        this.ctx = c.getApplicationContext();
        this.prefs = c.getSharedPreferences("tvaudio", Context.MODE_PRIVATE);
        this.links = links;
        this.sam = links.samsung.sam;
    }

    /** The TV's CEC vendor id from `dumpsys hdmi_control` (logical address 0), or null. */
    static Integer tvVendor(String dumpsys) { return TvAudioProto.tvVendor(dumpsys); }

    boolean knowsVendor(String box) { return prefs.contains("cec_" + box); }

    private String kindOf(String box) { return TvAudioProto.kind(prefs.getInt("cec_" + box, -1)); }

    /** Some box Flingport saw says over CEC that its TV is one Flingport can drive (the setting matters only then). */
    static boolean seenBox(Context c) {
        for (Object v : c.getSharedPreferences("tvaudio", Context.MODE_PRIVATE).getAll().values()) {
            if (v instanceof Integer && TvAudioProto.kind((Integer) v) != null) return true;
            if (v instanceof String && TvAudioProto.avrBrand(TvAudioProto.cec((String) v).avrVendor) != null) return true;   // a receiver on the network
        }
        return false;
    }

    /** Over ADB (slow: off the main thread), read-only: nothing on the box changes. The TV's maker
     *  is remembered; the receiver and the box's CEC volume forwarding can change (a soundbar
     *  switched on, the box's own Settings), so they are read again every minute. */
    void probe(Adb adb, String box) {
        if (!wantsProbe(box)) return;
        probedAt.put(box, SystemClock.elapsedRealtime());
        try {
            String out = adb.shell(box, TvAudioProto.CEC_GREP);
            TvAudioProto.Cec c = TvAudioProto.cec(out);
            Integer v = c.tvVendor;
            if (!knowsVendor(box) || c.avr != cec(box).avr || c.avrActive != cec(box).avrActive || !java.util.Objects.equals(c.forwards, cec(box).forwards))
                Diag.log("tvaudio", "cec " + box + ": type " + c.type + ", TV vendor " + v + " (" + (v == null ? null : TvAudioProto.kind(v)) + ")"
                        + (c.avr ? ", receiver " + c.avrVendor + (c.avrActive ? " (sound through it)" : "") : "") + ", forwards " + c.forwards);
            if (v == null && !c.avr && c.type < 0) return;                 // no answer: asked again in 10 minutes
            cecs.put(box, c);
            SharedPreferences.Editor e = prefs.edit().putString("cecx_" + box, out.length() > 4000 ? out.substring(0, 4000) : out);
            if (v != null) e.putInt("cec_" + box, v);
            e.apply();
        } catch (Exception e) { Diag.log("tvaudio", "cec " + box + ": " + e); }
    }

    /** It's time to read the box's CEC again: every minute once it answered, else every 10 minutes
     *  (an `adb shell` each time, and a log line each time). */
    boolean wantsProbe(String box) {
        if (box == null) return false;
        Long at = probedAt.get(box);
        return at == null || SystemClock.elapsedRealtime() - at > (cecs.containsKey(box) ? CEC_AGAIN_MS : PROBE_AGAIN_MS);
    }

    /** What the box's HDMI-CEC said last (remembered over restarts); empty when nothing yet. */
    TvAudioProto.Cec cec(String box) {
        if (box == null) return new TvAudioProto.Cec();
        TvAudioProto.Cec c = cecs.get(box);
        if (c == null) {
            String t = prefs.getString("cecx_" + box, null);
            c = TvAudioProto.cec(t);
            if (t != null) cecs.put(box, c);
        }
        return c;
    }

    private static final long PROBE_AGAIN_MS = 10 * 60_000, CEC_AGAIN_MS = 60_000;
    private final Map<String, Long> probedAt = new java.util.concurrent.ConcurrentHashMap<>();

    /** The TV the box `box` is plugged into, or null (then the box's own volume is used). Quick:
     *  a maker other than Samsung is looked for by find(). */
    String tv(String box, boolean enabled) {
        if (!enabled || box == null || links.of(box) != null || cec(box).type == 0) return null;   // type 0: a TV itself
        int vendor = prefs.getInt("cec_" + box, -1);
        if (vendor == SAMSUNG_CEC_VENDOR) {
            // the Samsung TVs Flingport was allowed on; none: the only one it knows (it asks "Allow?" once)
            List<String> c = new ArrayList<>(), all = new ArrayList<>();
            for (Discovery.Device d : sam.known()) {
                all.add(d.host);
                if (sam.hasToken(d.host)) c.add(d.host);
            }
            if (c.isEmpty()) c = all;
            return c.size() == 1 ? c.get(0) : null;
        }
        if (TvAudioProto.kind(vendor) == null) return null;
        Found f = found.get(box);
        return f == null || f.host.equals(box) ? null : f.host;
    }

    /** The box's TV is of a maker other than Samsung and hasn't been looked for in the last minute. */
    boolean needsFind(String box, boolean enabled) {
        if (!enabled || box == null || links.of(box) != null || found.containsKey(box) || cec(box).type == 0) return false;
        String k = kindOf(box);
        if (k == null || k.equals("samsung")) return false;
        Long t = triedAt.get(box);
        return t == null || SystemClock.elapsedRealtime() - t > 60_000;
    }

    /** Looks for the box's TV among the TVs Flingport knows, then on the Wi‑Fi (slow: off the main
     *  thread). Exactly one of that maker: it is the one; none or more: nothing is used. */
    void find(String box) {
        String kind = box == null ? null : kindOf(box);
        if (kind == null || kind.equals("samsung")) return;
        triedAt.put(box, SystemClock.elapsedRealtime());
        List<Found> c = new ArrayList<>();
        if (kind.equals("lg")) c = of(links.webos, "webos", null, box);
        else if (kind.equals("philips")) c = of(links.philips, "philips", null, box);
        else if (kind.equals("panasonic")) c = of(links.viera, "viera", null, box);
        if (c.isEmpty()) c = of(links.roku, "roku", kind, box);              // a Roku TV of that maker
        if (c.isEmpty()) c = renderers(box, null, r -> TvAudioProto.ofBrand(kind, r[0], r[1]));
        Diag.log("tvaudio", "behind " + box + " (" + kind + "): " + c.size() + (c.size() == 1 ? " " + c.get(0).via + " " + c.get(0).host : ""));
        if (c.size() == 1) found.put(box, c.get(0));
    }

    /** The TVs of `link` (of the maker `brand` by name or model, when given); the allowed ones
     *  first: none allowed, all of them. */
    private static List<Found> of(TvLink link, String via, String brand, String box) {
        List<Found> ok = new ArrayList<>(), all = new ArrayList<>();
        for (Discovery.Device d : link.known()) {
            if (d.host.equals(box) || (brand != null && !TvAudioProto.ofBrand(brand, d.name, d.model))) continue;
            Found f = new Found(d.host, via, d.name, null);
            all.add(f);
            if (link.allowed(d.host)) ok.add(f);
        }
        return ok.isEmpty() ? all : ok;
    }

    /** The box's receiver or soundbar (CEC address 5) when it answers on the network too: its
     *  maker's UPnP renderer, not the box's TV (slow: off the main thread). Exactly one, or none. */
    void findAvr(String box) {
        TvAudioProto.Cec c = cec(box);
        String brand = TvAudioProto.avrBrand(c.avrVendor);
        if (!c.avr || brand == null) return;
        avrTriedAt.put(box, SystemClock.elapsedRealtime());
        String tv = tv(box, true);
        List<Found> r = renderers(box, tv, x -> TvAudioProto.isAvr(brand, c.avrName, x[0], x[1], x[3]));
        Diag.log("tvaudio", "receiver behind " + box + " (" + brand + "): " + r.size());
        if (r.size() == 1) avrs.put(box, r.get(0));
    }

    /** A receiver to look for on the network, not looked for in the last 10 minutes. */
    boolean needsFindAvr(String box) {
        if (box == null || avrs.containsKey(box)) return false;
        TvAudioProto.Cec c = cec(box);
        if (!c.avr || TvAudioProto.avrBrand(c.avrVendor) == null) return false;
        Long t = avrTriedAt.get(box);
        return t == null || SystemClock.elapsedRealtime() - t > 10 * 60_000;
    }

    /** The box's receiver / soundbar on the network (its address), or null: over HDMI-CEC only. */
    String avr(String box) {
        Found f = box == null ? null : avrs.get(box);
        return f == null || !cec(box).avr ? null : f.host;
    }

    /** The media renderers that answer an SSDP search, with a RenderingControl, `fits` their
     *  {manufacturer, name, control URL, model}; not the box and not `skip`. */
    private List<Found> renderers(String box, String skip, java.util.function.Predicate<String[]> fits) {
        List<Found> out = new ArrayList<>();
        for (Map.Entry<String, String> e : ssdp(2500).entrySet()) {
            if (e.getKey().equals(box) || e.getKey().equals(skip) || out.size() > 1) continue;
            try {
                String[] r = TvAudioProto.renderer(NetTv.http("GET", e.getValue(), null, null, null, 2000), e.getValue());
                if (r == null || !fits.test(r)) continue;
                if (!e.getKey().equals(new URL(r[2]).getHost())) continue;   // a control URL elsewhere: not this TV's
                boolean dup = false;
                for (Found f : out) if (f.host.equals(e.getKey())) dup = true;
                if (!dup) out.add(new Found(e.getKey(), "upnp", r[1], r[2]));
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** address → description URL of the renderers that answer a search. */
    private Map<String, String> ssdp(int waitMs) {
        Map<String, String> out = new LinkedHashMap<>();
        WifiManager.MulticastLock lock = null;
        try {
            WifiManager wifi = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            lock = wifi.createMulticastLock("fling-ssdp-tvaudio");
            lock.setReferenceCounted(false);
            lock.acquire();
            try (DatagramSocket s = new DatagramSocket()) {
                s.setSoTimeout(400);
                InetAddress to = InetAddress.getByName("239.255.255.250");
                for (String st : new String[]{WebOsProto.ST_RENDERER, RC}) {
                    byte[] m = WebOsProto.search(st).getBytes(StandardCharsets.US_ASCII);
                    for (int k = 0; k < 2; k++) s.send(new DatagramPacket(m, m.length, to, 1900));
                }
                long end = System.currentTimeMillis() + waitMs;
                byte[] buf = new byte[4096];
                while (System.currentTimeMillis() < end && out.size() < 32) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try { s.receive(p); } catch (SocketTimeoutException t) { continue; }
                    String loc = TvAudioProto.location(new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8));
                    String a = p.getAddress().getHostAddress();
                    if (loc != null && !out.containsKey(a)) out.put(a, loc);
                }
            }
        } catch (Exception e) {
            Diag.log("tvaudio", "ssdp: " + e.getMessage());
        } finally {
            if (lock != null) try { lock.release(); } catch (Exception ignored) {}
        }
        return out;
    }

    private Found foundAt(String tv) {
        if (tv == null) return null;
        for (Found f : found.values()) if (f.host.equals(tv)) return f;
        for (Found f : avrs.values()) if (f.host.equals(tv)) return f;
        return null;
    }

    /** The TV's name as Flingport found it (its description, its remote's list), else null. */
    String name(String tv) {
        Found f = foundAt(tv);
        return f == null || f.name == null || f.name.isEmpty() ? null : f.name;
    }

    /** LG's remote is open for a box's TV: its events belong to the box's screen, not to a TV's. */
    boolean drives(TvLink link) {
        if (link != links.webos) return false;
        for (Found f : found.values()) if (f.via.equals("webos")) return true;
        return false;
    }

    /** Its link is open: a key goes at once (Samsung, LG), not all at once later. */
    boolean ready(String tv) {
        Found f = foundAt(tv);
        if (f == null) return sam.ready(tv);
        return !f.via.equals("webos") || links.webos.volume(tv) >= 0;
    }

    /** Keeps the TV's remote open while the box's screen shows (Samsung, an allowed LG). */
    void keep(String tv) {
        Found f = foundAt(tv);
        if (f == null) { sam.keep(tv); return; }
        if (f.via.equals("webos") && links.webos.allowed(tv) && !links.webos.linked(tv)) links.webos.connect(tv);
    }

    /** Reads the level and mute of `tv` (slow). False when the TV didn't answer or tells no level. */
    boolean read(String tv) {
        Found f = foundAt(tv);
        try {
            int lv, mu = 0;
            if (f == null) {                                   // Samsung, UPnP on port 9197
                Matcher m = Pattern.compile("<CurrentVolume>(\\d+)<").matcher(soap(tv, "GetVolume"));
                if (!m.find()) return false;
                try {
                    Matcher mm = Pattern.compile("<CurrentMute>(\\d)<").matcher(soap(tv, "GetMute"));
                    mu = mm.find() && mm.group(1).equals("1") ? 1 : 0;
                } catch (Exception ignored) {}
                lv = Integer.parseInt(m.group(1));
            } else switch (f.via) {
                case "webos":
                    keep(tv);
                    lv = links.webos.volume(tv);               // its subscription keeps it
                    break;
                case "philips": {
                    int[] v = NetTvProto.philipsVolume(NetTv.http("GET", philipsApi(tv) + "audio/volume", null, null, null, 2500));
                    lv = v[0];
                    mu = v[1];
                    if (lv >= 0) scale.put(tv, new int[]{v[2], v[3]});
                    break;
                }
                case "viera": case "upnp":
                    lv = NetTvProto.volumeOf(upnp(f, NetTvProto.getVolume()));
                    try { mu = Math.max(0, TvAudioProto.muteOf(upnp(f, TvAudioProto.getMute()))); } catch (Exception ignored) {}
                    break;
                default:                                       // Roku: keys only
                    return false;
            }
            if (lv < 0) return false;
            levels.put(tv, new long[]{Math.max(0, Math.min(100, lv)), mu == 1 ? 1 : 0, SystemClock.elapsedRealtime()});
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Some level of `tv` is known (maybe a little old): its volume line stays on screen. */
    boolean known(String tv) { return tv != null && levels.containsKey(tv); }

    /** A fresh level of `tv` is known (read in the last 12 s). */
    boolean fresh(String tv) {
        long[] l = tv == null ? null : levels.get(tv);
        return l != null && SystemClock.elapsedRealtime() - l[2] < 12000;
    }

    /** The level 0–100 of `tv` as last read or set, -1 unknown. */
    int level(String tv) {
        long[] l = tv == null ? null : levels.get(tv);
        return l == null ? -1 : (int) l[0];
    }

    boolean muted(String tv) {
        long[] l = tv == null ? null : levels.get(tv);
        return l != null && l[1] == 1;
    }

    /** Sets the TV's level at once: no key-by-key walk. False when it refused or can't (slow). */
    boolean set(String tv, int lvl) {
        int v = Math.max(0, Math.min(100, lvl));
        Found f = foundAt(tv);
        try {
            if (f == null) soap(tv, "SetVolume", "<DesiredVolume>" + v + "</DesiredVolume>");
            else switch (f.via) {
                case "webos":
                    if (links.webos.volume(tv) < 0) return false;
                    links.webos.setVolume(tv, v);
                    break;
                case "philips": {
                    int[] s = scale.get(tv);
                    if (s == null) { if (!read(tv)) return false; s = scale.get(tv); }
                    NetTv.http("POST", philipsApi(tv) + "audio/volume", NetTvProto.philipsVolumeBody(v, s[0], s[1]), "application/json", null, 4000);
                    break;
                }
                case "viera": case "upnp":
                    upnp(f, NetTvProto.setVolume(v));
                    break;
                default:
                    return false;
            }
            long[] was = levels.get(tv);
            levels.put(tv, new long[]{v, was == null ? 0 : was[1], SystemClock.elapsedRealtime()});
            return true;
        } catch (Exception e) {
            Diag.log("tvaudio", "set volume: " + e.getMessage());
            return false;
        }
    }

    /** A volume key (up, down, mute) to the TV; any other key is never sent there. */
    void key(String tv, int code) {
        if (code != Atv.VOL_UP && code != Atv.VOL_DOWN && code != Atv.MUTE) return;
        final Found f = foundAt(tv);
        if (f == null) { sam.key(tv, code); return; }
        if (f.via.equals("webos")) { links.webos.key(tv, code); return; }
        io.execute(() -> {
            try {
                switch (f.via) {
                    case "philips":
                        NetTv.http("POST", philipsApi(tv) + "input/key", NetTvProto.philipsKeyBody(TvAudioProto.philipsVolumeKey(code)), "application/json", null, 4000);
                        break;
                    case "viera":
                        upnp(f, NetTvProto.vieraSendKey(TvAudioProto.vieraVolumeKey(code)), NetTvProto.VIERA_NRC_PATH);
                        break;
                    case "roku":
                        NetTv.http("POST", "http://" + tv + ":" + NetTvProto.ROKU_PORT + NetTvProto.rokuKeyPath(TvAudioProto.rokuVolumeKey(code)), "", null, null, 4000);
                        break;
                    case "upnp":                               // no keys: one step of the level, or the mute turned over
                        if (code == Atv.MUTE) upnp(f, TvAudioProto.setMute(TvAudioProto.muteOf(upnp(f, TvAudioProto.getMute())) != 1));
                        else {
                            int now = fresh(tv) ? level(tv) : NetTvProto.volumeOf(upnp(f, NetTvProto.getVolume()));
                            int to = TvAudioProto.stepped(now, code);
                            if (to >= 0 && to != now) set(tv, to);
                        }
                        break;
                    default:
                }
            } catch (Exception e) {
                Diag.log("tvaudio", f.via + " key: " + e.getMessage());
            }
        });
    }

    private String philipsApi(String tv) {
        JSONObject e = links.philips.entry(tv);
        String v = e == null ? "" : e.optString("api");
        return "http://" + tv + ":" + NetTvProto.PHILIPS_PORT + "/" + (v.matches("[1-9]") ? v : "1") + "/";
    }

    private static String upnp(Found f, String[] soap) throws Exception { return upnp(f, soap, null); }

    /** A SOAP call to the TV's RenderingControl (Viera: on its port; `vieraPath` for its keys). */
    private static String upnp(Found f, String[] soap, String vieraPath) throws Exception {
        String url = f.via.equals("viera")
                ? "http://" + f.host + ":" + NetTvProto.VIERA_PORT + (vieraPath != null ? vieraPath : NetTvProto.VIERA_DMR_PATH)
                : f.ctl;
        return NetTv.http("POST", url, soap[1], "text/xml; charset=\"utf-8\"", new String[]{"SOAPACTION", soap[0]}, 2500);
    }

    /** A Samsung TV's own level 0–100 over UPnP (port 9197), -1 when it tells none. Slow. */
    static int samsungLevel(String ip) {
        try {
            Matcher m = Pattern.compile("<CurrentVolume>(\\d+)<").matcher(soap(ip, "GetVolume"));
            return m.find() ? Integer.parseInt(m.group(1)) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    static void samsungSet(String ip, int level) throws Exception {
        soap(ip, "SetVolume", "<DesiredVolume>" + Math.max(0, Math.min(100, level)) + "</DesiredVolume>");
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
