// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** What the TV systems driven by plain HTTP requests share (Roku, Philips JointSpace, Panasonic
 *  Viera): the TVs seen before (prefs "tv_<id>": [{name, host, model, mac, …}]), finding them
 *  (SSDP), one command thread, Wake-on-LAN. There is no lasting connection and nothing to allow
 *  on the TV: "connected" means the TV answered the last request.
 *
 *  An address where an Android TV remote answers (port 6466) is never taken: such a TV keeps
 *  Flingport's normal remote, even when it also speaks one of these protocols. */
abstract class NetTv implements TvLink {
    protected final Context ctx;
    protected final Listener l;
    private final Consumer<String> claim;
    protected final SharedPreferences prefs;
    protected final ExecutorService io = Executors.newSingleThreadExecutor();
    protected static final ExecutorService bg = Executors.newCachedThreadPool();

    private volatile Set<String> hosts;                     // known() addresses, read once
    private volatile String host;                           // the TV in use
    private volatile boolean up;
    private String failedHost;                              // the last TV that didn't answer, and when:
    private long failedAt;                                  // keys pressed right after don't each wait for it again
    protected volatile int vol = -1;

    /** The TV answered with an HTTP error: it is there, it refused. */
    static final class Refused extends IOException {
        final int code;
        Refused(int code) { super("HTTP " + code); this.code = code; }
    }

    NetTv(Context ctx, Listener l, Consumer<String> claim) {
        this.ctx = ctx.getApplicationContext();
        this.l = l;
        this.claim = claim;
        this.prefs = ctx.getSharedPreferences("tv_" + id(), Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ what each system says

    /** SSDP search targets that find this system's TVs. */
    abstract String[] searchTargets();
    /** What to remember about the TV at this address ({name, model, …}; "host" is added here);
     *  null when it isn't one of this system. Blocking. */
    abstract JSONObject identify(String h) throws Exception;
    /** After the TV answered on connect: read what the remote shows (volume, apps). Blocking. */
    void opened(String h) {}

    @Override public String askText() { return ""; }
    @Override public boolean allowed(String h) { return handles(h); }      // nothing to allow on these TVs
    @Override public boolean linked(String h) { return h != null && h.equals(host) && up; }
    @Override public long pingMs(String h, int timeoutMs) { return Tailnet.connectMs(h, ports()[0], timeoutMs); }
    @Override public int volume(String h) { return linked(h) ? vol : -1; }
    @Override public void text(String h, String s) { say(L.t("Этот ТВ не принимает текст")); }
    @Override public void textLive(String h, String s) {}
    @Override public void launch(String h, String link) { say(L.t("Этот ТВ не открывает ссылки")); }
    @Override public void play(String h, String url, String title, String mime) throws Exception {
        throw new IOException(L.t("Этот ТВ не принимает файлы"));
    }
    @Override public void wake(String h) {
        if (!wol(h)) say(L.t("Не знаю MAC-адрес ТВ — включите его один раз пультом, чтобы Flingport его запомнил."));
    }

    protected void say(String message) { l.onLink(this, "info", message); }

    private volatile long offAt = -60_000;
    private volatile String offHost;

    /** Power is a toggle on most of these TVs, and the sleep timer asks twice (once at once, once
     *  when the remote says "ready"): the second "off" within 15 s would turn the TV back on. */
    protected boolean offOnce(String h) {
        long now = SystemClock.elapsedRealtime();
        if (h != null && h.equals(offHost) && now - offAt < 15_000) return false;
        offHost = h;
        offAt = now;
        return true;
    }

    // ------------------------------------------------------------ the TVs Flingport knows

    @Override public List<Discovery.Device> known() {
        List<Discovery.Device> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("tvs", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Discovery.Device(o.getString("name"), o.getString("host"), o.optString("model", "")));
            }
        } catch (Exception ignored) {}
        return out;
    }

    @Override public boolean handles(String h) {
        if (h == null) return false;
        Set<String> s = hosts;
        if (s == null) {
            s = new HashSet<>();
            for (Discovery.Device d : known()) s.add(d.host);
            hosts = s;
        }
        return s.contains(h);
    }

    protected JSONObject entry(String h) {
        try {
            JSONArray a = new JSONArray(prefs.getString("tvs", "[]"));
            for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).optString("host").equals(h)) return a.getJSONObject(i);
        } catch (Exception ignored) {}
        return null;
    }

    /** Adds the TV or renews what is known about it; what `info` doesn't say stays as it was. */
    protected synchronized void remember(JSONObject info) {
        try {
            String h = info.optString("host");
            if (h.isEmpty()) return;
            JSONArray a = new JSONArray(prefs.getString("tvs", "[]")), out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (!o.optString("host").equals(h)) { out.put(o); continue; }
                for (java.util.Iterator<String> k = o.keys(); k.hasNext(); ) {
                    String key = k.next();
                    if (info.optString(key).isEmpty() && !o.optString(key).isEmpty()) info.put(key, o.get(key));
                }
            }
            if (info.optString("name").isEmpty()) info.put("name", tag());
            out.put(info);
            prefs.edit().putString("tvs", out.toString()).apply();
            hosts = null;
        } catch (Exception ignored) {}
    }

    @Override public void forget(String h) {
        if (h != null && h.equals(host)) disconnect();
        synchronized (this) {
            try {
                JSONArray a = new JSONArray(prefs.getString("tvs", "[]")), out = new JSONArray();
                for (int i = 0; i < a.length(); i++) if (!a.getJSONObject(i).optString("host").equals(h)) out.put(a.getJSONObject(i));
                prefs.edit().putString("tvs", out.toString()).apply();
                hosts = null;
            } catch (Exception ignored) {}
        }
    }

    // ------------------------------------------------------------ finding TVs

    private static boolean androidTv(String h) { return Tailnet.connectMs(h, 6466, 500) >= 0; }

    private JSONObject ours(String h) {
        try {
            if (androidTv(h)) return null;                 // Flingport's normal remote drives it
            JSONObject i = identify(h);
            return i == null ? null : i.put("host", h);
        } catch (Exception e) {
            return null;
        }
    }

    @Override public boolean probe(String h) {
        if (pingMs(h, 1500) < 0) return false;
        JSONObject i = ours(h);
        if (i == null) return false;
        remember(i);
        claim.accept(h);
        return true;
    }

    @Override public void discover(Runnable changed) {
        bg.execute(() -> {
            boolean any = false;
            for (String h : ssdp(searchTargets(), 3000)) {
                if (pingMs(h, 800) < 0) continue;          // another maker's device answered the search
                JSONObject i = ours(h);
                if (i == null) continue;
                boolean fresh = !handles(h);
                remember(i);
                if (fresh) claim.accept(h);
                any = true;
            }
            if (any && changed != null) changed.run();
        });
    }

    /** The addresses that answer an SSDP search for these targets. */
    protected List<String> ssdp(String[] targets, int waitMs) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        WifiManager.MulticastLock lock = null;
        try {
            WifiManager wifi = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            lock = wifi.createMulticastLock("fling-ssdp-" + id());
            lock.setReferenceCounted(false);
            lock.acquire();
            try (DatagramSocket s = new DatagramSocket()) {
                s.setSoTimeout(400);
                InetAddress to = InetAddress.getByName("239.255.255.250");
                for (String st : targets) {
                    byte[] m = WebOsProto.search(st).getBytes(StandardCharsets.US_ASCII);
                    for (int k = 0; k < 2; k++) s.send(new DatagramPacket(m, m.length, to, 1900));
                }
                long end = System.currentTimeMillis() + waitMs;
                byte[] buf = new byte[4096];
                while (System.currentTimeMillis() < end && out.size() < 64) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try { s.receive(p); } catch (SocketTimeoutException t) { continue; }
                    out.put(p.getAddress().getHostAddress(), true);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (lock != null) try { lock.release(); } catch (Exception ignored) {}
        }
        return new ArrayList<>(out.keySet());
    }

    // ------------------------------------------------------------ requests

    /** One HTTP request to the TV; the answer's text. Refused when the TV says no. */
    protected static String http(String method, String url, String body, String type, String[] headers, int timeoutMs) throws IOException {
        return new String(httpBytes(method, url, body, type, headers, timeoutMs, 512 * 1024), StandardCharsets.UTF_8);
    }

    protected static byte[] httpBytes(String method, String url, String body, String type, String[] headers, int timeoutMs, int limit) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            if (headers != null) for (int i = 0; i + 1 < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
            if (!"GET".equals(method)) {
                byte[] b = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(b.length);
                if (type != null) c.setRequestProperty("Content-Type", type);
                try (OutputStream o = c.getOutputStream()) { o.write(b); }
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new Refused(code);
            try (InputStream in = c.getInputStream()) { return Samsung.readAll(in, limit); }
        } finally {
            c.disconnect();
        }
    }

    protected interface Call { void run() throws Exception; }

    /** A command on the command thread. The TV not answering makes the remote "offline" (and
     *  keys pressed in the next 3 s don't each wait for it); a refusal is said once. */
    protected void send(String h, Call c) {
        if (h == null) return;
        io.execute(() -> {
            if (h.equals(failedHost) && SystemClock.elapsedRealtime() - failedAt < 3000) return;
            try {
                c.run();
                if (!h.equals(host) || !up) { host = h; up = true; l.onLink(this, "ready", ""); }
            } catch (Refused e) {
                Diag.log(id(), "refused: " + e.getMessage());
                say(L.t("ТВ отклонил команду"));
            } catch (Exception e) {
                down(h, e);
            }
        });
    }

    private void down(String h, Exception e) {
        Diag.log(id(), "no answer: " + e);
        failedHost = h;
        failedAt = SystemClock.elapsedRealtime();
        boolean was = up && h.equals(host);
        host = h;
        up = false;
        vol = -1;
        if (was || failedAt > 0) l.onLink(this, "offline", L.t("ТВ не отвечает — он выключен или в другой сети."));
    }

    @Override public void connect(String h) {
        if (h == null) return;
        io.execute(() -> {
            if (h.equals(host) && up) return;
            if (h.equals(failedHost) && SystemClock.elapsedRealtime() - failedAt < 3000) return;
            try {
                JSONObject i = identify(h);
                if (i == null) throw new IOException("not a " + tag());
                remember(i.put("host", h));
                host = h;
                up = true;
                l.onLink(this, "ready", "");
                bg.execute(() -> { try { opened(h); } catch (Exception ignored) {} });
            } catch (Exception e) {
                down(h, e);
            }
        });
    }

    @Override public void disconnect() {
        up = false;
        vol = -1;
    }

    // ------------------------------------------------------------ turning the TV on

    /** Wake-on-LAN to the TV's network cards ("mac", "mac2" of its entry); false when none is known. */
    protected boolean wol(String h) {
        JSONObject e = entry(h);
        final List<byte[]> packets = new ArrayList<>();
        if (e != null) for (String k : new String[]{"mac", "mac2"}) {
            byte[] p = WebOsProto.magic(e.optString(k));
            if (p != null) packets.add(p);
        }
        if (packets.isEmpty()) return false;
        bg.execute(() -> {
            try (DatagramSocket s = new DatagramSocket()) {
                s.setBroadcast(true);
                List<String> targets = new ArrayList<>();
                targets.add("255.255.255.255");
                String[] parts = h.split("\\.");
                if (parts.length == 4 && h.matches("[\\d.]+")) targets.add(parts[0] + "." + parts[1] + "." + parts[2] + ".255");
                for (int k = 0; k < 3; k++)
                    for (byte[] p : packets) for (String t : targets) for (int port : new int[]{9, 7})
                        s.send(new DatagramPacket(p, p.length, InetAddress.getByName(t), port));
            } catch (Exception ignored) {}
        });
        return true;
    }
}
