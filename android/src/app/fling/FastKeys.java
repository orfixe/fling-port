// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

import java.util.function.Supplier;

/** Fast keys: once debugging is allowed (Wi‑Fi pairing code), the remote's keys go to the TV over
 *  one open control channel (scrcpy, no video) as real key down / key up — no new connection or
 *  shell per press, so a press lands in a few milliseconds. Held keys repeat like a real remote's
 *  (first after 400 ms, then every 50 ms). Until the channel is up, the keys take the usual way.
 *  IR TVs keep their own hold handling. Calls on the main thread. */
final class FastKeys {
    private static final int FIRST_REPEAT_MS = 400, REPEAT_MS = 50;

    private final ControlSession cs;
    private final IrRemote ir;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int heldCode = -1, repeats;
    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (heldCode < 0) return;
            cs.send(ScrcpyProto.key(ScrcpyProto.KEY_DOWN, heldCode, ++repeats, 0));
            h.postDelayed(this, REPEAT_MS);
        }
    };

    FastKeys(Context c, IrRemote ir) {
        this.ir = ir;
        cs = ControlSession.shared(c);
        cs.listen(log);
    }

    private final ControlSession.Listener log = (ready, err) -> { if (err != null) Diag.log("fastkeys", err); };

    /** The screen is gone. */
    void destroy() { show(false, null); cs.unlisten(log); }

    /** The channel itself (the mouse plugs into it too). */
    ControlSession session() { return cs; }

    /** on: the remote is on screen, Fast keys are on in Settings and debugging works on this TV. */
    void show(boolean on, String host) {
        if (on && host != null) cs.hold(this, host, 5555);
        else { release(); cs.release(this); }
    }

    boolean ready(String host) { return cs.ready(host); }

    /** One press (down, up) over the channel; false when it isn't up for this TV. */
    boolean tap(String host, int code) {
        if (!cs.ready(host)) return false;
        cs.send(ScrcpyProto.key(ScrcpyProto.KEY_DOWN, code, 0, 0));
        cs.send(ScrcpyProto.key(ScrcpyProto.KEY_UP, code, 0, 0));
        return true;
    }

    /** Typed as keys (scrcpy maps only characters of the TV's key map: plain ASCII is sure);
     *  false when the channel isn't up or the text has other characters. */
    boolean text(String host, String t) {
        if (!cs.ready(host) || t == null || t.isEmpty() || t.length() > ScrcpyProto.TEXT_MAX) return false;
        for (int i = 0; i < t.length(); i++) { char c = t.charAt(i); if (c < 0x20 || c > 0x7E) return false; }
        cs.send(ScrcpyProto.text(t));
        return true;
    }

    /** Opens the app by package over the channel (its launcher activity, Leanback first): true
     *  once the server says it starts it; false if it found none or the channel isn't up.
     *  Blocking (up to a second): call off the main thread. */
    boolean startApp(String host, String pkg) {
        if (!cs.ready(host) || pkg == null || pkg.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 255) return false;
        long mark = cs.logMark();
        cs.send(ScrcpyProto.startApp(pkg));
        for (int i = 0; i < 20; i++) {                             // "Starting app …" or "No app found …"
            try { Thread.sleep(50); } catch (InterruptedException e) { return false; }
            String log = cs.logSince(mark);
            if (log.contains("Starting app")) return true;
            if (log.contains("No app found") || log.contains("Cannot create launch intent")) return false;
            if (!cs.ready(host)) return false;
        }
        return false;                                              // silent: the shell way decides
    }

    /** A shell command over the channel's link; null when it isn't up (use a new connection). */
    String run(String host, String command, long timeoutMs) throws java.io.IOException {
        return cs.run(host, command, timeoutMs);
    }

    /** The key: down and up over the channel when it is up; IR TVs as before; else the click. */
    View hold(View key, int code, Supplier<String> host) {
        key.setOnTouchListener((v, e) -> {
            String hh = host.get();
            if (ir.handles(hh)) {                                   // an IR TV: the phone's emitter repeats
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        disallow(v);
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        ir.down(hh, code);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        ir.up();
                        break;
                }
                return false;                                      // the ripple and the click go on
            }
            if (!cs.ready(hh)) {
                if (held == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        disallow(v);
                        v.setPressed(true);
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        held.down(code);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        held.up(code);
                        break;
                }
                return true;
            }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    disallow(v);
                    v.setPressed(true);
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    release();
                    heldCode = code;
                    repeats = 0;
                    cs.send(ScrcpyProto.key(ScrcpyProto.KEY_DOWN, code, 0, 0));
                    h.postDelayed(repeat, FIRST_REPEAT_MS);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    if (heldCode == code) release();
                    return true;
            }
            return true;
        });
        return key;
    }

    interface Held {
        void down(int code);
        void up(int code);
    }

    /** Where a held key goes when the channel isn't up. */
    Held held;

    private void release() {
        h.removeCallbacks(repeat);
        if (heldCode >= 0) cs.send(ScrcpyProto.key(ScrcpyProto.KEY_UP, heldCode, 0, 0));
        heldCode = -1;
    }

    private static void disallow(View v) {
        ViewParent p = v.getParent();
        if (p != null) p.requestDisallowInterceptTouchEvent(true);
    }
}
