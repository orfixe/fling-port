// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLSocket;

/** Android TV Remote protocol v2: pairing on 6467, session on 6466.
 *  Port of Fling's ATVPairingClient / ATVRemoteClient. */
final class Atv {
    /** Remote-protocol messages are a few KB at most. A bigger length prefix (anyone on the
     *  LAN can send one — the TLS here trusts any certificate) used to allocate it and OOM. */
    private static final int MAX_FRAME = 1 << 20;

    interface Listener {
        void onPower(Boolean on);
        void onApp(String pkg);
        void onPairing(String state, String message);   // starting | pin | verifying | idle | failed
        void onError(String message);
        /** A background (re)connect failed: the TV is off or away. Shown as status, not as an error. */
        default void onOffline(String message) {}
        /** A background (re)connect was refused (not a key press): shown, but never over an error
         *  the person caused. */
        default void onTrouble(String message) { onError(message); }
        /** The TV said its own volume (RemoteSetVolumeLevel): see volume(). */
        default void onVolume() {}
    }

    static final int POWER = 26, HOME = 3, BACK = 4, UP = 19, DOWN = 20, LEFT = 21, RIGHT = 22, OK = 23,
            VOL_UP = 24, VOL_DOWN = 25, MUTE = 164, PLAY_PAUSE = 85, SEARCH = 84, REWIND = 89, FFWD = 90,
            ENTER = 66, STOP = 86, NEXT = 87, PREV = 88, INFO = 165, CH_UP = 166, CH_DOWN = 167, GUIDE = 172,
            CAPTIONS = 175, INPUT = 178, RED = 183, GREEN = 184, YELLOW = 185, BLUE = 186, AUDIO = 222;
    /** KEYCODE_0..KEYCODE_9 are 7..16. */
    static int digit(int d) { return 7 + d; }

    private static final long F_PING = 1, F_KEY = 2, F_IME = 4, F_POWER = 32, F_VOLUME = 64, F_APPLINK = 512;

    private final Context ctx;
    private final Listener l;
    private final SharedPreferences prefs;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private SSLSocket sock;
    /** The session socket closed on purpose (disconnect, a new connect): its end is no drop. */
    private volatile SSLSocket quit;
    private OutputStream out;
    private volatile boolean connected;
    private String host;
    private long features = F_PING | F_KEY | F_IME | F_POWER | F_VOLUME | F_APPLINK;
    private long imeCounter, imeField;
    private CountDownLatch started;
    private volatile Boolean isOn;

    private SSLSocket pairSock;

    /** A TV right after it wakes or restarts can drop the first TLS handshakes, and Android TV
     *  says "pair again" with any TLS error. For a paired TV: try again after 2, 4 and 6 s before
     *  telling the user to pair; not again for a TV that refused this phone in the last minute
     *  (each queued key press would wait 12 s more). */
    private static final long[] RETRY_MS = {2000, 4000, 6000};
    private static final long REFUSED_MEMORY_MS = 60_000;
    private final Map<String, Long> refusedAt = new ConcurrentHashMap<>();
    /** Bumped by disconnect() and pairing: a retry waiting meanwhile gives up quietly. */
    private volatile int gen;

    /** A clear "no" to this phone's certificate (TLS alert bad_certificate / certificate_unknown),
     *  again and again for over a minute: only then the TV has forgotten this phone and the pairing
     *  mark goes. A TV waking up or restarting its remote service drops connections too: that is
     *  only retried. host → {first, times, last} (elapsedRealtime). */
    private static final long DISTRUST_MS = 60_000;
    private final Map<String, long[]> rejected = new ConcurrentHashMap<>();

    /** A connect made pointless by disconnect() / another TV / pairing: no error to show. */
    private static final class Superseded extends IOException {
        Superseded() { super("superseded"); }
    }

    /** The TV rejected this phone's certificate for over a minute: pair again. */
    private static final class Distrusted extends javax.net.ssl.SSLException {
        Distrusted(Throwable why) { super("the TV rejects this phone's certificate", why); }
    }

    /** While the app is on screen a dropped session comes back by itself: 1, 2, 4 … 30 s. */
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "atv-again");                // one for all screens: a recreated screen leaks no thread
        t.setDaemon(true);
        return t;
    });
    private volatile boolean foreground;
    private long backoff = 1000;
    private ScheduledFuture<?> again;
    /** "ТВ не принимает пульт" said once per run of failures, not at every retry. */
    private volatile boolean troubleSaid;
    /** Key presses waiting for the connection: at most 3, none older than 2 s is sent. */
    private final AtomicInteger pending = new AtomicInteger();
    private static final int MAX_PENDING = 3;
    private static final long KEY_STALE_MS = 2000;
    private volatile long errorAt;

    private boolean recentlyRefused(String host) {
        Long t = refusedAt.get(host);
        return t != null && SystemClock.elapsedRealtime() - t < REFUSED_MEMORY_MS;
    }

    Atv(Context ctx, Listener l) {
        this.ctx = ctx;
        this.l = l;
        Tls.init(ctx);                                     // TV certificate pins
        this.prefs = ctx.getSharedPreferences("atv", Context.MODE_PRIVATE);
    }

    /** TVs with a network remote of their own (Samsung, LG webOS: TvLink) are driven over it:
     *  every call for one of their addresses goes there, so the app's remote UI works on them
     *  unchanged. */
    TvLinks links;

    private TvLink link(String host) { return links == null ? null : links.of(host); }

    private boolean sam(String host) { return link(host) != null; }

    boolean paired(String host) {
        if (sam(host)) return true;       // no code to type: the TV asks "Allow?" on its own screen
        return host != null && prefs.getBoolean("paired_" + host, false);
    }

    /** Settings → Keys: no TV counts as paired any more (the certificate is new: Tls.resetIdentity). */
    static void forgetAll(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("atv", Context.MODE_PRIVATE);
        SharedPreferences.Editor e = p.edit();
        for (String k : p.getAll().keySet()) if (k.startsWith("paired_")) e.remove(k);
        e.apply();
    }

    /** True when this phone has been paired with any TV address. */
    boolean pairedAnywhere() {
        for (String k : prefs.getAll().keySet()) if (k.startsWith("paired_") && prefs.getBoolean(k, false)) return true;
        return false;
    }

    /** The TV trusts this phone's certificate, not an address: a TV paired at home is already
     *  paired when it is reached again by its Tailscale address. Tries a session quietly and,
     *  if the TV accepts it, remembers the new address as paired. No code on the TV screen. */
    void adopt(String host) {
        if (sam(host)) return;
        if (host == null || paired(host) || !pairedAnywhere()) return;
        io.execute(() -> {
            try {
                connectNow(host);
                prefs.edit().putBoolean("paired_" + host, true).apply();
                l.onPairing("idle", "");
            } catch (Exception e) {
                disconnectNow();   // not trusted at this address (or not reachable): pairing stays manual
            }
        });
    }

    // ------------------------------------------------------------ pairing

    void startPairing(String host) {
        TvLink k = link(host);
        if (k != null) { k.connect(host); return; }
        gen++;                                             // a connect retrying meanwhile gives up
        refusedAt.remove(host);
        io.execute(() -> {
            l.onPairing("starting", "");
            try {
                Tls.ensureIdentity(ctx);
                Tls.closeQuietly(pairSock);
                // the TV may have a new certificate: not checked against the old pin here (the code
                // proves it), and the old pins go only once the pairing is done
                pairSock = Tls.connectUnpinned(host, 6467, true, 8000);
                this.host = host;
                sendPair(outer().msg(10, new Proto.W().str(1, "atvremote").str(2, clientName())));
                if (!recvPair().has(11)) throw new IOException("unexpected reply");
                Proto.W enc = new Proto.W().varint(1, 3).varint(2, 6);
                sendPair(outer().msg(20, new Proto.W().msg(1, enc).varint(3, 1)));
                if (!recvPair().has(20)) throw new IOException("unexpected reply");
                sendPair(outer().msg(30, new Proto.W().msg(1, enc).varint(2, 1)));
                if (!recvPair().has(31)) throw new IOException("unexpected reply");
                l.onPairing("pin", "");
            } catch (Exception e) {
                Tls.closeQuietly(pairSock);
                pairSock = null;
                l.onPairing("failed", message(e));
            }
        });
    }

    void finishPairing(String pin) {
        io.execute(() -> {
            byte[] pinBytes;
            try { pinBytes = hex(pin); }
            catch (IOException e) { l.onPairing("pin", e.getMessage()); return; }   // a typo: the code on the TV still holds
            l.onPairing("verifying", "");
            try {
                if (pairSock == null) throw new IOException(L.t("Сначала нажмите «Связать с ТВ»"));
                RSAPublicKey c = Tls.clientPublic();
                RSAPublicKey s = (RSAPublicKey) ((X509Certificate) pairSock.getSession().getPeerCertificates()[0]).getPublicKey();
                MessageDigest h = MessageDigest.getInstance("SHA-256");
                h.update(Tls.unsigned(c.getModulus()));
                h.update(Tls.unsigned(c.getPublicExponent()));
                h.update(Tls.unsigned(s.getModulus()));
                h.update(Tls.unsigned(s.getPublicExponent()));
                h.update(pinBytes, 1, pinBytes.length - 1);
                byte[] digest = h.digest();
                if (digest[0] != pinBytes[0]) {             // nothing sent yet: the same code still works
                    l.onPairing("pin", L.t("Код не совпадает — посмотрите на экран ТВ ещё раз."));
                    return;
                }
                sendPair(outer().msg(40, new Proto.W().bytes(1, digest)));
                if (!recvPair().has(41)) throw new IOException("unexpected reply");
                prefs.edit().putBoolean("paired_" + host, true).apply();
                rejected.remove(host);
                refusedAt.remove(host);
                // paired: now the TV's old pins go, the code-checked one stays (the session's is learnt next)
                Tls.forget(host);
                Tls.learn(host, 6467, (X509Certificate) pairSock.getSession().getPeerCertificates()[0]);
                Tls.closeQuietly(pairSock);
                pairSock = null;
                l.onPairing("idle", "");
                connectNow(host);
            } catch (Exception e) {
                Tls.closeQuietly(pairSock);
                pairSock = null;
                l.onPairing("failed", message(e));
            }
        });
    }

    void cancelPairing() {
        io.execute(() -> { Tls.closeQuietly(pairSock); pairSock = null; l.onPairing("idle", ""); });
    }

    private Proto.W outer() { return new Proto.W().varint(1, 2).varint(2, 200); }

    private void sendPair(Proto.W m) throws IOException {
        byte[] d = m.out();
        OutputStream o = pairSock.getOutputStream();
        o.write(varint(d.length)); o.write(d); o.flush();
    }

    private Proto.R recvPair() throws IOException {
        pairSock.setSoTimeout(30000);
        InputStream in = pairSock.getInputStream();
        long n = Proto.readVarint(in);
        if (n < 0) throw new IOException(L.t("Телевизор закрыл соединение."));
        if (n > MAX_FRAME) throw new IOException("frame too large: " + n);
        Proto.R r = new Proto.R(Proto.readFully(in, (int) n));
        Long st = r.varint(2);
        if (st == null || st != 200) throw new IOException(L.f("Телевизор отклонил код (статус %s). Начните заново.", st));
        return r;
    }

    // ------------------------------------------------------------ session

    void connect(String host) {
        TvLink k = link(host);
        if (k != null) { k.connect(host); return; }
        if (!paired(host)) return;
        io.execute(() -> {
            try { connectNow(host); } catch (Exception e) { failedInBackground(host, e); }
        });
    }

    /** Connect again now even if a session seems up (it may hang): "Переподключить". */
    void reconnect(String host) {
        TvLink k = link(host);
        if (k != null) { k.connect(host); return; }
        if (!paired(host)) return;
        gen++;
        refusedAt.remove(host);
        synchronized (this) { backoff = 1000; if (again != null) again.cancel(false); }
        troubleSaid = false;
        io.execute(() -> {
            disconnectNow();
            try { connectNow(host); } catch (Exception e) { failedInBackground(host, e); }
        });
    }

    /** {level, max, muted 1/0} the TV said last over this session (its own volume, whatever the
     *  sound goes to), or null. */
    int[] volume(String host) { int[] v = vol; return v != null && connected && host != null && host.equals(this.host) ? v : null; }

    private volatile int[] vol;

    /** The remote session to this TV is up (the TV has said whether it is on). */
    boolean up(String host) { return connected && isOn != null && host != null && host.equals(this.host); }

    /** The app is on screen (true) or not: only then does a dropped session come back by itself. */
    void foreground(boolean on) {
        foreground = on;
        synchronized (this) {
            backoff = 1000;
            if (!on && again != null) { again.cancel(false); again = null; }
        }
    }

    /** A connect nobody pressed for failed: the TV away is only status; the TV refusing is said
     *  once (with "Повторить" / "Связать заново"); then it is tried again later. */
    private void failedInBackground(String host, Exception e) {
        if (e instanceof Superseded) return;
        Diag.log("atv", "connect " + host + ": " + e);
        if (e instanceof javax.net.ssl.SSLException) {
            if (!troubleSaid || e instanceof Distrusted) l.onTrouble(message(e));
            troubleSaid = true;
        } else l.onOffline(message(e));
        if (!(e instanceof Distrusted)) again(host);
    }

    /** The next try after a drop or a failed connect, while the app is on screen. */
    private synchronized void again(String host) {
        if (!foreground || host == null || sam(host) || !paired(host)) return;
        if (again != null && !again.isDone()) return;
        final int g = gen;
        final long wait = backoff;
        backoff = Math.min(30_000, backoff * 2);
        Diag.log("atv", "reconnecting to " + host + " in " + wait / 1000.0 + " s");
        again = timer.schedule(() -> io.execute(() -> {
            if (g != gen || !foreground || connected && host.equals(this.host)) return;
            try { connectNow(host); } catch (Exception e) { failedInBackground(host, e); }
        }), wait, TimeUnit.MILLISECONDS);
    }

    private void connectNow(String host) throws Exception {
        if (connected && host.equals(this.host)) return;
        final int g = gen;
        long[] waits = paired(host) && !recentlyRefused(host) ? RETRY_MS : new long[0];
        for (int i = 0; ; i++) {
            try {
                connectOnce(host);
                refusedAt.remove(host);
                rejected.remove(host);
                troubleSaid = false;
                synchronized (this) { backoff = 1000; }
                return;
            } catch (javax.net.ssl.SSLException e) {
                if (g != gen) throw new Superseded();
                boolean gone = rejection(e) && rejectedLong(host);
                if (gone || i >= waits.length) {
                    refusedAt.put(host, SystemClock.elapsedRealtime());
                    if (gone && paired(host) && !sam(host)) {
                        // a clear "no" for over a minute: the screen shows "Pair with TV" instead of
                        // a remote that sends keys nowhere
                        prefs.edit().remove("paired_" + host).apply();
                        rejected.remove(host);
                        Diag.log("atv", host + " rejects this phone's certificate: pairing mark removed");
                        l.onPairing("idle", "");
                        throw new Distrusted(e);
                    }
                    throw e;                                // the pairing stays: tried again later
                }
                Diag.log("atv", "TLS refused by " + host + " (" + e.getMessage() + "), retrying in " + waits[i] / 1000 + " s");
                Thread.sleep(waits[i]);
                if (g != gen) throw new Superseded();
            }
        }
    }

    /** A TLS alert that names this phone's certificate: the TV says no to it (not a hiccup). */
    static boolean rejection(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT);
            if (m.contains("bad_certificate") || m.contains("certificate_unknown")
                    || m.contains("bad certificate") || m.contains("certificate unknown")) return true;
        }
        return false;
    }

    /** Counts one clear rejection; true when they have gone on for over a minute (3 at least). */
    private boolean rejectedLong(String host) {
        long now = SystemClock.elapsedRealtime();
        long[] r = rejected.get(host);
        if (r == null || now - r[2] > 5 * 60_000) rejected.put(host, r = new long[]{now, 0, now});   // an old streak: start over
        r[1]++;
        r[2] = now;
        Diag.log("atv", host + " rejected the certificate (" + r[1] + " times in " + (now - r[0]) / 1000 + " s)");
        return r[1] >= 3 && now - r[0] > DISTRUST_MS;
    }

    private void connectOnce(String host) throws Exception {
        disconnectNow();
        Tls.ensureIdentity(ctx);
        this.host = host;
        vol = null;                                          // the last TV's level isn't this one's
        sock = Tls.connect(host, 6466, true, 8000);
        out = new BufferedOutputStream(sock.getOutputStream());
        final CountDownLatch st = started = new CountDownLatch(1);
        final boolean[] closedEarly = new boolean[1];
        final Exception[] why = new Exception[1];
        final SSLSocket s = sock;
        Thread t = new Thread(() -> readLoop(s, st, closedEarly, why), "atv-read");
        t.setDaemon(true);
        t.start();
        if (!st.await(16, TimeUnit.SECONDS)) {
            disconnectNow();
            throw new IOException(L.t("ТВ не отвечает."));
        }
        if (closedEarly[0]) {
            // The TV took the TLS handshake and hung up before the session started. Either it has
            // forgotten this phone (TLS 1.3 says so here, with an alert) or its remote service is
            // only starting (after waking up): retried, the pairing stays.
            disconnectNow();
            if (why[0] instanceof javax.net.ssl.SSLException) throw why[0];
            throw new javax.net.ssl.SSLException("the TV closed the session at once");
        }
        connected = true;
    }

    private void disconnectNow() {
        connected = false;
        SSLSocket s = sock;
        quit = s;                                           // closed by us: no reconnect for it
        sock = null;
        Tls.closeQuietly(s);
    }

    void disconnect() {
        gen++;                                              // a retry waiting gives up at once
        if (links != null) links.disconnect();
        io.execute(this::disconnectNow);
    }

    private void readLoop(SSLSocket s, CountDownLatch st, boolean[] closedEarly, Exception[] why) {
        try {
            InputStream in = s.getInputStream();
            while (true) {
                long n = Proto.readVarint(in);
                if (n < 0) break;
                if (n > MAX_FRAME) break;   // garbage or hostile peer: drop the session, don't OOM
                handle(new Proto.R(Proto.readFully(in, (int) n)));
            }
        } catch (Exception e) {
            why[0] = e;
        } finally {
            boolean early = st.getCount() > 0;
            if (early) {                             // ended before the TV said it's on: not a session
                closedEarly[0] = true;
                st.countDown();
            }
            boolean mine = s == quit;
            if (s == sock || mine && sock == null) {         // not over a newer session's state
                connected = false;
                vol = null;
                isOn = null;
                l.onPower(null);
                l.onApp(null);
            }
            // the TV dropped a working session (its remote service restarted, it slept and woke):
            // back by itself, not at the next key press
            if (!mine && !early && host != null) again(host);
        }
    }

    private synchronized void send(byte[] d) throws IOException {
        if (out == null) throw new IOException(L.t("Нет соединения с ТВ"));
        out.write(varint(d.length));
        out.write(d);
        out.flush();
    }

    private void handle(Proto.R m) throws IOException {
        Proto.R c = m.msg(1);
        if (c != null) {
            Long sup = c.varint(1);
            if (sup != null) features &= sup;
            Proto.W dev = new Proto.W().varint(3, 1).str(4, "1").str(5, "atvremote").str(6, "1.0.0");
            Proto.W cfg = new Proto.W();
            if (features != 0) cfg.varint(1, features);
            cfg.msg(2, dev);
            send(new Proto.W().msg(1, cfg).out());
        }
        if (m.has(2)) {
            Proto.W a = new Proto.W();
            if (features != 0) a.varint(1, features);
            send(new Proto.W().msg(2, a).out());
        }
        Proto.R ping = m.msg(8);
        if (ping != null) {
            Long v = ping.varint(1);
            Proto.W p = new Proto.W();
            if (v != null && v != 0) p.varint(1, v);
            send(new Proto.W().msg(9, p).out());
        }
        Proto.R st = m.msg(40);
        if (st != null) {
            Long v = st.varint(1);
            isOn = v != null && v != 0;
            l.onPower(isOn);
            if (started != null) started.countDown();
        }
        // RemoteSetVolumeLevel: player_model 3, volume_max 6, volume_level 7, volume_muted 8
        Proto.R sv = m.msg(50);
        if (sv != null) {
            Long mx = sv.varint(6), lv = sv.varint(7), mu = sv.varint(8);
            if (mx != null && mx > 0 && mx <= 1000) {
                vol = new int[]{(int) Math.max(0, Math.min(mx, lv == null ? 0 : lv)), (int) (long) mx, mu != null && mu != 0 ? 1 : 0};
                l.onVolume();
            }
        }
        Proto.R ime = m.msg(20);
        Proto.R tf = ime == null ? null : ime.msg(2);        // RemoteImeKeyInject.text_field_status.counter_field
        if (tf != null) { Long f = tf.varint(1); if (f != null && f != 0) imeField = f; }
        if (ime != null) {
            Proto.R app = ime.msg(1);
            if (app != null) {
                Long ac = app.varint(1);                          // RemoteAppInfo.counter: the TV's IME counter for edits
                if (ac != null && ac != 0) imeCounter = ac;
                String pkg = app.str(12);
                l.onApp(pkg == null || pkg.isEmpty() ? null : pkg);
            }
        }
        Proto.R batch = m.msg(21);
        if (batch != null) {
            Long a = batch.varint(1), b = batch.varint(2);
            if (a != null && a > imeCounter) imeCounter = a;
            if (b != null && b > imeField) imeField = b;
        }
        // a text field opened on the TV (RemoteImeShowRequest.remote_text_field_status.counter_field):
        // edits must carry its number, else the TV drops them ("the input field has changed from 1 to 24")
        Proto.R show = m.msg(22);
        Proto.R field = show == null ? null : show.msg(2);
        if (field != null) {
            Long f = field.varint(1);
            if (f != null) imeField = f;
        }
    }

    private void command(String host, ThrowingSend body) { command(host, false, body); }

    /** A key (stale = true) waits for the connection like the others, but at most 3 wait, and one
     *  pressed over 2 s ago is not sent late: it would land on whatever is on the TV by then. */
    private void command(String host, boolean stale, ThrowingSend body) {
        if (!paired(host) && recentlyRefused(host)) {       // refused a moment ago: say it, don't knock again
            l.onError(L.t("Телевизор больше не доверяет этому телефону — свяжите его с ТВ заново."));
            return;
        }
        final long t0 = SystemClock.elapsedRealtime();
        if (stale && pending.get() >= MAX_PENDING) { Diag.log("atv", "key dropped: 3 keys wait already"); return; }
        if (stale) pending.incrementAndGet();
        io.execute(() -> {
            if (stale) pending.decrementAndGet();
            try {
                if (stale && SystemClock.elapsedRealtime() - t0 > KEY_STALE_MS) { Diag.log("atv", "key dropped: pressed over 2 s ago"); return; }
                connectNow(host);
                if (stale && SystemClock.elapsedRealtime() - t0 > KEY_STALE_MS) { Diag.log("atv", "key dropped: sent after reconnect would be late"); return; }
                body.run();
            } catch (Exception e) {
                disconnectNow();
                if (e instanceof Superseded) return;
                Diag.log("atv", "send to " + host + ": " + e);
                long now = SystemClock.elapsedRealtime();
                if (now - errorAt > 3000) l.onError(message(e));   // a burst of keys: one message
                errorAt = now;
                if (!(e instanceof Distrusted)) again(host);
            }
        });
    }

    private interface ThrowingSend { void run() throws Exception; }

    /** The TV keeps one pairing per client name, so every phone pairs under its own:
     *  the name the person gave the phone, else its model. */
    private String clientName() {
        String n = null;
        try { n = android.provider.Settings.Global.getString(ctx.getContentResolver(), "device_name"); } catch (Exception ignored) {}
        if (n == null || n.trim().isEmpty()) n = android.os.Build.MODEL;
        n = n == null ? "" : n.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (n.length() > 28) n = n.substring(0, 28).trim();
        return "Fling (" + (n.isEmpty() ? "Android" : n) + ")";
    }

    void key(String host, int code) {
        TvLink k = link(host);
        if (k != null) { k.key(host, code); return; }
        command(host, true, () -> send(new Proto.W().msg(10, new Proto.W().varint(1, code).varint(2, 3)).out()));
    }

    /** The key held down (true) or let go: the TV repeats it itself, as with its own remote. */
    void hold(String host, int code, boolean down) {
        command(host, down, () -> send(new Proto.W().msg(10, new Proto.W().varint(1, code).varint(2, down ? 1 : 2)).out()));
    }

    /** Sleep timer: turns the TV off only if it is on (POWER toggles, so a sleeping TV must not get it).
     *  Runs done() in every case, on the remote's thread. */
    void powerOff(String host, Runnable done) {
        TvLink k = link(host);
        if (k != null) { k.powerOff(host); done.run(); return; }       // the sleep timer: the TV is on if it answers
        io.execute(() -> {
            try {
                connectNow(host);   // returns after the TV has reported its power state
                if (Boolean.TRUE.equals(isOn)) send(new Proto.W().msg(10, new Proto.W().varint(1, POWER).varint(2, 3)).out());
            } catch (Exception e) {
                disconnectNow();
            } finally {
                done.run();
            }
        });
    }

    void launch(String host, String link) {
        TvLink k = link(host);
        if (k != null) { k.launch(host, link); return; }
        command(host, () -> send(new Proto.W().msg(90, new Proto.W().str(1, link)).out()));
    }

    void text(String host, String text) {
        if (text == null || text.isEmpty()) return;
        TvLink k = link(host);
        if (k != null) { k.text(host, text); return; }
        textLive(host, text);
    }

    /** Sets the text of the TV's focused field to exactly this (empty clears it): typing is sent
     *  as it happens, each change replacing the whole field. */
    void textLive(String host, String text) {
        if (text == null) return;
        TvLink k = link(host);
        if (k != null) { k.textLive(host, text); return; }
        command(host, () -> {
            int cursor = Math.max(0, text.codePointCount(0, text.length()) - 1);
            Proto.W obj = new Proto.W();
            if (cursor != 0) obj.varint(1, cursor).varint(2, cursor);
            obj.str(3, text);
            Proto.W b = new Proto.W();
            if (imeCounter != 0) b.varint(1, imeCounter);
            if (imeField != 0) b.varint(2, imeField);
            b.msg(3, new Proto.W().varint(1, 1).msg(2, obj));
            send(new Proto.W().msg(21, b).out());
        });
    }

    // ------------------------------------------------------------ helpers

    private static byte[] varint(long v) { Proto.W w = new Proto.W(); w.raw(v); return w.out(); }

    private static byte[] hex(String s) throws IOException {
        s = s.trim().toUpperCase(Locale.ROOT).replace('O', '0');
        if (s.length() != 6) throw new IOException(L.t("Код должен состоять из 6 символов"));
        byte[] b = new byte[3];
        try {
            for (int i = 0; i < 3; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        } catch (NumberFormatException e) { throw new IOException(L.t("Код состоит из цифр 0–9 и букв A–F")); }
        return b;
    }

    static String message(Exception e) {
        if (e instanceof Distrusted)
            return L.t("Телевизор больше не доверяет этому телефону — свяжите его с ТВ заново.");
        if (e instanceof javax.net.ssl.SSLException) return L.t("ТВ не принимает пульт.");
        if (e instanceof java.net.SocketTimeoutException) return L.t("ТВ не отвечает.");
        if (e instanceof java.net.ConnectException || e instanceof java.net.NoRouteToHostException)
            return L.t("Не удалось связаться с ТВ. Он включён и в той же сети Wi‑Fi или Tailscale?");
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }
}
