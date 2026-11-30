// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** LIVE: Flingport's keyboard on the TV (assets/tv-keyboard.apk, source android/tvkeyboard), so the
 *  TV's own on-screen keyboard does not cover the picture while the phone types, and Cyrillic
 *  goes in as it is. Switched on when the phone's keyboard opens; it talks over the LIVE ADB
 *  link to the TV keyboard's socket ("localabstract:fling-kb"), no extra process on the TV.
 *  The TV keyboard goes back to the TV's own keyboard by itself when a real remote is used or
 *  this link ends. */
final class TvKeyboard {
    static final String PKG = "app.fling.keyboard", ID = PKG + "/.FlingKeyboard";
    private static final String APK = "/data/local/tmp/fling-keyboard.apk";

    private final Context ctx;
    private final Scrcpy.Session s;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tv-keyboard");
        t.setDaemon(true);
        return t;
    });
    private volatile AdbLink.Stream line;
    private volatile boolean failed, installed;
    private volatile String pendingText;

    /** Where text held for the TV keyboard goes when it could not be switched on. */
    volatile java.util.function.Consumer<String> fallback;

    private final String host;
    private final int port;

    TvKeyboard(Context ctx, Scrcpy.Session s, String host, int port) {
        this.ctx = ctx.getApplicationContext(); this.s = s; this.host = host; this.port = port;
    }

    /** The TV's keyboard before Flingport's, kept per TV: put back later even if LIVE ended badly. */
    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tvkb", Context.MODE_PRIVATE);
    }

    /** LIVE screens using Flingport's keyboard right now (the main screen leaves it alone meanwhile). */
    static volatile int inUse;

    /** Flingport's keyboard still on the TV with no LIVE using it: back to the TV's own (the keyboard
     *  can switch itself only while a text field is focused). Blocking: off the main thread. */
    static void restoreIfLeft(Context c, Adb adb, String host, int port) {
        if (inUse > 0 || host == null) return;
        String prev = prefs(c).getString(host, null);
        if (prev == null) return;                                  // Flingport never switched this TV
        try (AdbLink link = AdbLink.open(adb, host, port)) {
            String cur = link.shell("settings get secure default_input_method", 5000).trim();
            if (cur.startsWith(PKG + "/")) link.shell("ime set " + prev, 5000);
            prefs(c).edit().remove(host).apply();
        } catch (Exception e) { Diag.log("live", "tv keyboard restore: " + e.getMessage()); }
    }

    /** The line to the TV keyboard is up: text goes through it. */
    boolean ready() { AdbLink.Stream l = line; return l != null && l.isOpen(); }

    /** Switched on (or on its way) and not given up: text goes to it (held until the line is up). */
    boolean usable() { return activated && !failed; }

    private volatile boolean activated;

    /** The phone's keyboard opened: the TV gets Flingport's keyboard (installed the first time). */
    void activate() {
        if (failed) return;
        if (!activated) inUse++;
        activated = true;
        io.execute(() -> {
            if (ready()) return;
            try {
                if (!installed) install();
                String prev = s.run("settings get secure default_input_method", 5000).trim();
                s.run("ime enable " + ID + " >/dev/null 2>&1; ime set " + ID, 5000);
                AdbLink.Stream l = null;
                for (int i = 0; i < 20 && l == null; i++) {           // the keyboard starts its socket
                    try { l = s.open("localabstract:fling-kb", 1500); }
                    catch (Exception e) { Thread.sleep(150); }
                }
                if (l == null) throw new java.io.IOException("no answer from the TV keyboard");
                line = l;
                // not the remote service's bridge: set by hand it crashes ("IME is already registered")
                if (!prev.isEmpty() && !prev.startsWith(PKG + "/") && !prev.equals("null")
                        && !prev.startsWith("com.google.android.tv.remote.service/")) {
                    write("V " + prev);
                    prefs(ctx).edit().putString(host, prev).apply();
                }
                String t = pendingText;
                if (t != null) { pendingText = null; write("S " + b64(t)); }
            } catch (Exception e) {
                Diag.log("live", "tv keyboard: " + e.getMessage());
                activated = false;                                  // meanwhile text goes the old way
                inUse = Math.max(0, inUse - 1);
                if (!installed) failed = true;                      // can't install: not again this LIVE
                String t = pendingText;
                pendingText = null;
                if (t != null && fallback != null) fallback.accept(t);
            }
        });
    }

    /** The TV's field becomes exactly this text. */
    void set(String text) {
        if (!ready()) {                                            // switched back (remote used): on again
            pendingText = text;
            activate();
            return;
        }
        io.execute(() -> write("S " + b64(text)));
    }

    void enter() { io.execute(() -> write("E")); }

    /** LIVE ends: the TV's own keyboard again, then the line closes. */
    void close() {
        final boolean was = activated;
        io.execute(() -> {
            write("X");
            AdbLink.Stream l = line;
            line = null;
            if (l != null) l.close();
            inUse = Math.max(0, inUse - (was ? 1 : 0));
            // with no text field focused the keyboard can't hand over by itself: do it over ADB
            // (a link of its own: LIVE's own session is closing at the same time)
            if (was) {
                try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                restoreIfLeft(ctx, new Adb(ctx), host, port);
            }
        });
        io.shutdown();
    }

    private void write(String cmd) {
        AdbLink.Stream l = line;
        if (l == null) return;
        try { l.write((cmd + "\n").getBytes(StandardCharsets.UTF_8)); }
        catch (Exception e) { line = null; l.close(); }
    }

    private static String b64(String t) {
        return Base64.encodeToString(t.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    /** Installs or updates the TV keyboard when the TV has another build of it. */
    private void install() throws Exception {
        byte[] apk;
        apk = Guard.asset(ctx, "tv-keyboard.apk");                       // the checksum from the build
        String sum = hex(MessageDigest.getInstance("SHA-256").digest(apk));
        String have = s.run("pm path " + PKG + " >/dev/null 2>&1 && cat " + APK + ".sha 2>/dev/null", 5000).trim();
        if (!have.equals(sum)) {
            s.push(apk, APK);
            String out = s.run("pm install -r " + APK, 60000);
            if (out.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || out.contains("signatures do not match")) {
                s.run("pm uninstall " + PKG, 20000);               // built with another key: fresh install
                out = s.run("pm install " + APK, 60000);
            }
            if (!out.contains("Success")) throw new java.io.IOException(out.trim());
            s.run("echo " + sum + " > " + APK + ".sha", 5000);
            for (int i = 0; i < 20; i++) {                          // the TV lists a new keyboard a moment later
                if (s.run("ime list -a -s", 5000).contains(ID)) break;
                Thread.sleep(500);
            }
        }
        installed = true;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
