// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.util.Base64;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** LIVE: Fling's keyboard on the TV (assets/tv-keyboard.apk, source android/tvkeyboard), so the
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

    TvKeyboard(Context ctx, Scrcpy.Session s) { this.ctx = ctx.getApplicationContext(); this.s = s; }

    /** The line to the TV keyboard is up: text goes through it. */
    boolean ready() { AdbLink.Stream l = line; return l != null && l.isOpen(); }

    /** Switched on (or on its way) and not given up: text goes to it (held until the line is up). */
    boolean usable() { return activated && !failed; }

    private volatile boolean activated;

    /** The phone's keyboard opened: the TV gets Fling's keyboard (installed the first time). */
    void activate() {
        if (failed) return;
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
                        && !prev.startsWith("com.google.android.tv.remote.service/")) write("V " + prev);
                String t = pendingText;
                if (t != null) { pendingText = null; write("S " + b64(t)); }
            } catch (Exception e) {
                Diag.log("live", "tv keyboard: " + e.getMessage());
                activated = false;                                  // meanwhile text goes the old way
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
        io.execute(() -> {
            write("X");
            AdbLink.Stream l = line;
            line = null;
            if (l != null) l.close();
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
        try (InputStream in = ctx.getAssets().open("tv-keyboard.apk")) { apk = Samsung.readAll(in, 1 << 20); }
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
