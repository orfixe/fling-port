// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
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
        cs = new ControlSession(c, new byte[0][], new byte[0][], (ready, err) -> {
            if (err != null) Diag.log("fastkeys", err);
        });
    }

    /** on: the remote is on screen, Fast keys are on in Settings and debugging works on this TV. */
    void show(boolean on, String host) {
        if (on && host != null) cs.open(host, 5555);
        else if (cs.host() != null) { release(); cs.close(); }
    }

    boolean ready() { return cs.ready(); }

    /** One press (down, up) over the channel; false when it isn't up for this TV. */
    boolean tap(String host, int code) {
        if (!cs.ready() || host == null || !host.equals(cs.host())) return false;
        cs.send(ScrcpyProto.key(ScrcpyProto.KEY_DOWN, code, 0, 0));
        cs.send(ScrcpyProto.key(ScrcpyProto.KEY_UP, code, 0, 0));
        return true;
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
            if (!cs.ready() || hh == null || !hh.equals(cs.host())) return false;   // the usual way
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
