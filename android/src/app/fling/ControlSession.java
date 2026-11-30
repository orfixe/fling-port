// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The one control-only scrcpy session of the app (no video, no audio: the TV captures and
 *  encodes nothing). The remote's keys, the mouse and the gamepad share it: each holds it while
 *  on screen, so switching between them, or to the gamepad screen, starts no new server on the
 *  TV. A device plugged in through /dev/uhid sends its `hello` once connected (UHID_CREATE …)
 *  and `bye` when unplugged (a released report, UHID_DESTROY). When nobody holds it, it closes
 *  a few seconds later (a quick switch keeps it). Messages go out in order on one thread; a
 *  write error reconnects once. Calls and callbacks on the main thread. */
final class ControlSession {
    interface Listener {
        /** ready: the channel is up; else connecting (error null) or failed (error set). */
        void state(boolean ready, String error);
    }

    /** Nobody holds it: the server on the TV stops after this long. */
    private static final long GRACE_MS = 5000;
    /** After a failure, a new hold tries again no sooner than this. */
    private static final long RETRY_MS = 30000;

    private static ControlSession shared;

    static ControlSession shared(Context c) {
        if (shared == null) shared = new ControlSession(c);
        return shared;
    }

    private final Context ctx;
    private final List<Listener> listeners = new ArrayList<>();
    private final Set<Object> holders = new HashSet<>();
    private final Map<Object, byte[][][]> plugged = new LinkedHashMap<>();   // who → {hello, bye}
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "control");
        t.setDaemon(true);
        return t;
    });
    private final Runnable closeLater = this::close;
    private volatile Scrcpy.Session session;
    private volatile String host;
    private String error;
    private int port, gen;
    private boolean wanted, connecting;
    private long failedAt = -RETRY_MS;

    private ControlSession(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    void listen(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    void unlisten(Listener l) { listeners.remove(l); }

    String host() { return wanted ? host : null; }
    boolean ready() { return session != null; }
    /** Up for this TV. */
    boolean ready(String host) { return session != null && host != null && host.equals(this.host); }
    /** The last failure (null while up or connecting). */
    String error() { return session == null && !connecting ? error : null; }

    /** `who` needs the channel to this TV: connects (or stays connected). */
    void hold(Object who, String host, int port) {
        h.removeCallbacks(closeLater);
        if (wanted && host.equals(this.host) && port == this.port) {
            holders.add(who);
            if (session == null && !connecting && SystemClock.elapsedRealtime() - failedAt > RETRY_MS) connect();
            return;
        }
        close();
        holders.add(who);
        this.host = host;
        this.port = port;
        wanted = true;
        connect();
    }

    /** `who` no longer needs it (its device is unplugged); nobody left: closes after GRACE_MS. */
    void release(Object who) {
        unplug(who);
        if (!holders.remove(who) || !holders.isEmpty() || !wanted) return;
        h.removeCallbacks(closeLater);
        h.postDelayed(closeLater, GRACE_MS);
    }

    /** A device on the TV for `who`: plugged in now if the channel is up, else once it is. */
    void plug(Object who, byte[][] hello, byte[][] bye) {
        if (plugged.containsKey(who)) return;
        plugged.put(who, new byte[][][]{hello, bye});
        for (byte[] m : hello) send(m);
    }

    void unplug(Object who) {
        byte[][][] d = plugged.remove(who);
        if (d != null) for (byte[] m : d[1]) send(m);
    }

    /** Tries again after an error. */
    void retry() { if (wanted && session == null && !connecting) connect(); }

    private void connect() {
        final int g = ++gen;
        final String hh = host;
        final int pp = port;
        connecting = true;
        error = null;
        tell(false, null);
        io.execute(() -> {
            Scrcpy.Session s = null;
            String err = null;
            try {
                Scrcpy.Options o = new Scrcpy.Options();
                o.video = false;
                s = Scrcpy.open(ctx, hh, pp, o);
            } catch (Exception e) {
                err = Scrcpy.message(e);
            }
            final Scrcpy.Session ok = s;
            final String why = err;
            h.post(() -> {
                if (g != gen) { if (ok != null) closeQuietly(ok); return; }
                connecting = false;
                session = ok;
                error = why;
                if (ok == null) failedAt = SystemClock.elapsedRealtime();
                else for (byte[][][] d : plugged.values()) for (byte[] m : d[0]) send(m);   // the devices plug in
                tell(ok != null, why);
            });
        });
    }

    private void tell(boolean ready, String err) {
        for (Listener l : new ArrayList<>(listeners)) l.state(ready, err);
    }

    /** Unplugs every device and stops the server. */
    void close() {
        h.removeCallbacks(closeLater);
        boolean was = wanted;
        wanted = false;
        connecting = false;
        holders.clear();
        gen++;
        Scrcpy.Session s = session;
        session = null;
        List<byte[]> bye = new ArrayList<>();
        for (byte[][][] d : plugged.values()) for (byte[] m : d[1]) bye.add(m);
        plugged.clear();
        if (was) tell(false, null);
        if (s == null) return;
        io.execute(() -> {
            try { for (byte[] m : bye) s.control(m); } catch (Exception ignored) {}
            s.close();                                             // the server exits; the devices are gone
        });
    }

    void send(byte[] msg) {
        Scrcpy.Session s = session;
        if (s == null) return;
        io.execute(() -> {
            try { s.control(msg); }
            catch (Exception e) {
                h.post(() -> {
                    if (session != s) return;
                    session = null;
                    closeQuietly(s);
                    if (wanted) connect();
                });
            }
        });
    }

    /** A shell command over the channel's own ADB link (no new connection, no new handshake).
     *  Null when the channel isn't up for this TV; throws if the link fails on the way.
     *  Blocking: call off the main thread. */
    String run(String host, String command, long timeoutMs) throws IOException {
        Scrcpy.Session s = session;
        if (s == null || host == null || !host.equals(this.host)) return null;
        AdbLink.Stream st;
        try { st = s.open("shell:" + command, Math.min(timeoutMs, 5000)); }
        catch (IOException e) {                                    // the link is gone: nothing ran; reconnect
            h.post(() -> {
                if (session != s) return;
                session = null;
                closeQuietly(s);
                if (wanted) connect();
            });
            return null;
        }
        Runnable cut = st::close;                                  // a command that hangs ends at the deadline
        WATCH.postDelayed(cut, timeoutMs);
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = st.in.read(b, 0, b.length)) > 0; ) out.write(b, 0, n);
            return out.toString("UTF-8");
        } finally {
            WATCH.removeCallbacks(cut);
            st.close();
        }
    }

    private static final Handler WATCH;
    static {
        android.os.HandlerThread t = new android.os.HandlerThread("control-watch");
        t.start();
        WATCH = new Handler(t.getLooper());
    }

    /** How much the server has logged so far; logSince(mark) is what came after (scrcpy says
     *  there why an app didn't start). Any thread. */
    long logMark() { Scrcpy.Session s = session; return s == null ? -1 : s.logged(); }
    String logSince(long mark) { Scrcpy.Session s = session; return s == null || mark < 0 ? "" : s.logSince(mark); }

    private static void closeQuietly(Scrcpy.Session s) {
        Thread t = new Thread(() -> { try { s.close(); } catch (Exception ignored) {} }, "control-close");
        t.setDaemon(true);
        t.start();
    }
}
