// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** Touches on the phone → HID mouse reports (ScrcpyProto.HID_MOUSE), like a laptop touchpad:
 *  one finger moves the pointer (relative, faster swipes go further), tap = left click,
 *  two-finger tap = right click (Back on Android TV), two-finger drag = wheel (both axes),
 *  press and hold, then drag = drag with the left button held. Main thread only. */
final class MouseGestures {
    /** The UHID id of the mouse on the TV (the gamepad uses 1 and 2). */
    static final int UHID_ID = 3;
    static final int LEFT = 1, RIGHT = 2;

    interface Sink { void report(byte[] r); }

    // pointer counts per phone dp: slow = precise, fast = across the TV (Android adds its own curve)
    private static final float GAIN_SLOW = 1.0f, GAIN_FAST = 3.2f;
    /** The person's sensitivity, 0.5–2 (the slider under the mode switch). */
    static volatile float sens = 1f;
    private static final float SPEED_SLOW = 0.15f, SPEED_FAST = 1.2f;   // dp per ms
    private static final float NOTCH_DP = 22f;                         // finger travel per wheel step
    private static final int TAP_MS = 300, HOLD_MS = 420;

    private static final int IDLE = 0, PENDING = 1, MOVE = 2, DRAG = 3, TWO = 4, SCROLL = 5, DONE = 6;

    /** LIVE: TV pointer counts per phone dp, so a slow finger moves the pointer as far as it
     *  moves over the picture (the TV's 1920 logical px ÷ the picture's width in dp). 1 elsewhere. */
    float scale = 1f;
    /** The person's speed for this place (LIVE: 0.5–2.5, saved), on top of `sens`. */
    float speed = 1f;
    /** Flingport's own speed curve. Off in LIVE by default: the TV accelerates the pointer itself. */
    boolean accel = true;

    private final View view;
    private final Sink sink;
    private final float density, slop;
    private final Handler h = new Handler(Looper.getMainLooper());

    private int state = IDLE;
    private int buttons;            // held by a drag or by the on-screen buttons
    private boolean dragHeld;
    private int track;              // the moving finger's pointer id
    private float downX, downY, lastX, lastY;
    private long lastT, twoAt;
    private float resX, resY, resV, resH;

    MouseGestures(View view, Sink sink) {
        this.view = view;
        this.sink = sink;
        density = view.getResources().getDisplayMetrics().density;
        slop = 8 * density;
    }

    static byte[] released() { return ScrcpyProto.mouseReport(0, 0, 0, 0, 0); }

    /** Held still: the left button goes down, the next moves drag. */
    private final Runnable hold = this::holdStill;

    private void holdStill() {
        if (state != PENDING) return;
        state = DRAG;
        dragHeld = true;
        buttons |= LEFT;
        send(0, 0, 0, 0);
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    boolean onTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                state = PENDING;
                track = e.getPointerId(0);
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                lastT = e.getEventTime();
                resX = resY = 0;
                h.postDelayed(hold, HOLD_MS);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (state == PENDING || state == MOVE) {
                    if (e.getPointerCount() == 2) {
                        h.removeCallbacks(hold);
                        state = TWO;
                        twoAt = e.getEventTime();
                        downX = lastX = centerX(e);
                        downY = lastY = centerY(e);
                        resV = resH = 0;
                    }
                } else if (state == TWO || state == SCROLL) state = DONE;   // three fingers: nothing
                break;
            case MotionEvent.ACTION_MOVE:
                if (state == PENDING || state == MOVE || state == DRAG) {
                    int i = e.findPointerIndex(track);
                    if (i < 0) break;
                    float x = e.getX(i), y = e.getY(i);
                    if (state == PENDING) {
                        if (Math.hypot(x - downX, y - downY) < slop) break;
                        h.removeCallbacks(hold);
                        state = MOVE;
                    }
                    move(x - lastX, y - lastY, e.getEventTime() - lastT);
                    lastX = x;
                    lastY = y;
                    lastT = e.getEventTime();
                } else if (state == TWO || state == SCROLL) {
                    if (e.getPointerCount() < 2) break;
                    float x = centerX(e), y = centerY(e);
                    if (state == TWO) {
                        if (Math.hypot(x - downX, y - downY) < slop) break;
                        state = SCROLL;
                    }
                    scroll(x - lastX, y - lastY);
                    lastX = x;
                    lastY = y;
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (state == TWO) {
                    if (e.getEventTime() - twoAt < TAP_MS) click(RIGHT);
                    state = DONE;
                } else if (state == SCROLL) state = DONE;
                else if ((state == MOVE || state == DRAG) && e.getPointerId(e.getActionIndex()) == track) {
                    int keep = e.getActionIndex() == 0 ? 1 : 0;           // the other finger carries on
                    track = e.getPointerId(keep);
                    lastX = e.getX(keep);
                    lastY = e.getY(keep);
                }
                break;
            case MotionEvent.ACTION_UP:
                h.removeCallbacks(hold);
                if (state == PENDING && e.getEventTime() - e.getDownTime() < HOLD_MS) click(LEFT);
                endDrag();
                state = IDLE;
                break;
            case MotionEvent.ACTION_CANCEL:
                h.removeCallbacks(hold);
                endDrag();
                state = IDLE;
                break;
        }
        return true;
    }

    /** An on-screen button (ЛКМ / ПКМ) pressed or let go; held, the pad drags with it. */
    void button(int mask, boolean down) {
        int b = down ? buttons | mask : buttons & ~mask;
        if (b == buttons) return;
        buttons = b;
        send(0, 0, 0, 0);
        if (down) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** Lets go of everything; the caller sends released() itself when it needs to. */
    void reset() {
        h.removeCallbacks(hold);
        state = IDLE;
        buttons = 0;
        dragHeld = false;
    }

    private void endDrag() {
        if (!dragHeld) return;
        dragHeld = false;
        buttons &= ~LEFT;
        send(0, 0, 0, 0);
    }

    private void click(int mask) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        int held = buttons;
        sink.report(ScrcpyProto.mouseReport(held | mask, 0, 0, 0, 0));
        sink.report(ScrcpyProto.mouseReport(held & ~mask, 0, 0, 0, 0));
    }

    /** Finger travel in px over dt ms → pointer counts, with acceleration by finger speed. */
    private void move(float dxPx, float dyPx, long dt) {
        float dx = dxPx / density, dy = dyPx / density;
        float finger = (float) Math.hypot(dx, dy) / Math.max(1, dt);     // dp per ms (not `speed`: that's the person's)
        float t = Math.max(0f, Math.min(1f, (finger - SPEED_SLOW) / (SPEED_FAST - SPEED_SLOW)));
        float gain = accel ? GAIN_SLOW + (GAIN_FAST - GAIN_SLOW) * t * t * (3 - 2 * t) : GAIN_SLOW;
        float k = gain * sens * speed * scale;
        resX += dx * k;
        resY += dy * k;
        int cx = (int) resX, cy = (int) resY;            // whole counts; the rest waits for the next move
        resX -= cx;
        resY -= cy;
        while (cx != 0 || cy != 0) {                     // a report carries at most 127 each way
            int sx = Math.max(-127, Math.min(127, cx)), sy = Math.max(-127, Math.min(127, cy));
            send(sx, sy, 0, 0);
            cx -= sx;
            cy -= sy;
        }
    }

    /** Natural scrolling: the page follows the fingers. */
    private void scroll(float dxPx, float dyPx) {
        resV += dyPx / density / NOTCH_DP;               // fingers down → wheel up
        resH -= dxPx / density / NOTCH_DP;               // fingers right → pan left
        int v = (int) resV, p = (int) resH;
        resV -= v;
        resH -= p;
        if (v != 0 || p != 0) send(0, 0, v, p);
    }

    private void send(int dx, int dy, int wheel, int pan) {
        sink.report(ScrcpyProto.mouseReport(buttons, dx, dy, wheel, pan));
    }

    private static float centerX(MotionEvent e) {
        float s = 0;
        for (int i = 0; i < e.getPointerCount(); i++) s += e.getX(i);
        return s / e.getPointerCount();
    }

    private static float centerY(MotionEvent e) {
        float s = 0;
        for (int i = 0; i < e.getPointerCount(); i++) s += e.getY(i);
        return s / e.getPointerCount();
    }
}
