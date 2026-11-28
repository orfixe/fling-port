// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A control-only scrcpy session (no video, no audio: the TV captures and encodes nothing) for a
 *  device plugged into the TV through /dev/uhid. `hello` goes out once connected (UHID_CREATE …),
 *  `bye` before closing (a released report, UHID_DESTROY). Messages go out in order on one thread;
 *  a write error reconnects once. Calls and callbacks on the main thread. */
final class ControlSession {
    interface Listener {
        /** ready: the device is on the TV; else connecting (error null) or failed (error set). */
        void state(boolean ready, String error);
    }

    private final Context ctx;
    private final byte[][] hello, bye;
    private final Listener l;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "control");
        t.setDaemon(true);
        return t;
    });
    private volatile Scrcpy.Session session;
    private String host;
    private int port, gen;
    private boolean wanted;

    ControlSession(Context ctx, byte[][] hello, byte[][] bye, Listener l) {
        this.ctx = ctx.getApplicationContext();
        this.hello = hello;
        this.bye = bye;
        this.l = l;
    }

    String host() { return wanted ? host : null; }
    boolean ready() { return session != null; }

    /** Connects to this TV (or stays connected if it already is). */
    void open(String host, int port) {
        if (wanted && host.equals(this.host) && port == this.port) return;
        close();
        this.host = host;
        this.port = port;
        wanted = true;
        connect();
    }

    /** Tries again after an error. */
    void retry() { if (wanted && session == null) connect(); }

    private void connect() {
        final int g = ++gen;
        final String hh = host;
        final int pp = port;
        l.state(false, null);
        io.execute(() -> {
            Scrcpy.Session s = null;
            String err = null;
            try {
                Scrcpy.Options o = new Scrcpy.Options();
                o.video = false;
                s = Scrcpy.open(ctx, hh, pp, o);
                for (byte[] m : hello) s.control(m);
            } catch (Exception e) {
                err = Scrcpy.message(e);
                if (s != null) closeQuietly(s);
                s = null;
            }
            final Scrcpy.Session ok = s;
            final String why = err;
            h.post(() -> {
                if (g != gen) { if (ok != null) closeQuietly(ok); return; }
                session = ok;
                l.state(ok != null, why);
            });
        });
    }

    /** Unplugs the device (after `bye`) and stops the server. */
    void close() {
        wanted = false;
        gen++;
        Scrcpy.Session s = session;
        session = null;
        if (s == null) return;
        io.execute(() -> {
            try { for (byte[] m : bye) s.control(m); } catch (Exception ignored) {}
            s.close();                                             // the server exits; the device is gone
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

    private static void closeQuietly(Scrcpy.Session s) {
        Thread t = new Thread(() -> { try { s.close(); } catch (Exception ignored) {} }, "control-close");
        t.setDaemon(true);
        t.start();
    }
}
