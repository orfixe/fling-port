// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** LIVE's gamepad: the phone's screen as a game controller for the TV, multi-touch. The TV
 *  sees a wired gamepad (a HID device made by scrcpy-server over UHID, see ScrcpyProto); each
 *  change of the controls is one 15-byte input report:
 *  left x, y, right x, y (u16, centre 0x8000), L2, R2 (0..32767), buttons (u16), hat (0..8). */
final class GamepadView extends View {
    interface Listener {
        void report(byte[] r);
        void close();
        /** A button went down (hold = false), or has been held for a moment (hold = true). */
        void haptic(boolean hold);
        /** The gear under the pad: Fling's settings. */
        default void settings() {}
    }

    // button bits of the report (the usual layout of a wired pad)
    static final int A = 0x0001, B = 0x0002, X = 0x0008, Y = 0x0010, LB = 0x0040, RB = 0x0080,
            BACK = 0x0400, START = 0x0800, GUIDE = 0x1000, LS = 0x2000, RS = 0x4000;
    private static final int C_BUTTON = 1, C_STICK_L = 2, C_STICK_R = 3, C_DPAD = 4, C_LT = 5, C_RT = 6, C_CLOSE = 7, C_SETTINGS = 8;

    private static final class Ctl {
        final int kind, bit;
        final String label;
        float cx, cy, r;                         // circles; shoulders are drawn as rounded bars
        Ctl(int kind, int bit, String label) { this.kind = kind; this.bit = bit; this.label = label; }
    }

    private final Ctl[] ctls = {
            new Ctl(C_STICK_L, LS, ""), new Ctl(C_STICK_R, RS, ""), new Ctl(C_DPAD, 0, ""),
            new Ctl(C_BUTTON, A, "A"), new Ctl(C_BUTTON, B, "B"), new Ctl(C_BUTTON, X, "X"), new Ctl(C_BUTTON, Y, "Y"),
            new Ctl(C_BUTTON, LB, "LB"), new Ctl(C_LT, 0, "LT"), new Ctl(C_BUTTON, RB, "RB"), new Ctl(C_RT, 0, "RT"),
            new Ctl(C_BUTTON, BACK, "SELECT"), new Ctl(C_BUTTON, GUIDE, "HOME"), new Ctl(C_BUTTON, START, "START"),
            new Ctl(C_CLOSE, 0, "✕"), new Ctl(C_BUTTON, LS, "LTS"), new Ctl(C_BUTTON, RS, "RTS"),
            new Ctl(C_SETTINGS, 0, "⚙")};
    private static final Map ABXY_COLORS = new Map();
    private static final class Map {
        int of(String l) {
            switch (l) {
                case "A": return 0xFF5BC236;
                case "B": return 0xFFE5484D;
                case "X": return 0xFF3E8BFF;
                case "Y": return 0xFFF2B636;
                default: return 0xFFFFFFFF;
            }
        }
    }

    private final Listener l;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    /** Which control each finger holds (pointer id → index in ctls, -1 none). */
    private final int[] held = new int[16];
    private final boolean[] pressed = new boolean[ctls.length];
    private float lx, ly, rx, ry;                // -1..1
    private int hat;                             // 0 none, 1 up … 8 up-left
    private byte[] last;
    /** Per finger: the "still held" buzz waiting to fire. */
    private final Runnable[] holdBuzz = new Runnable[16];
    private static final long HOLD_MS = 450;

    private final Ui ui;

    GamepadView(Context c, Ui ui, Listener l) {
        super(c);
        this.l = l;
        this.ui = ui;
        dp = c.getResources().getDisplayMetrics().density;
        java.util.Arrays.fill(held, -1);
        setHapticFeedbackEnabled(true);
        setContentDescription(L.t("Геймпад"));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        // laid out as the owner's picture (1560 x 720), scaled to this screen held sideways
        float fx = w / 1560f, fy = h / 720f, f = Math.min(fx, fy);
        place(0, 232 * fx, 277 * fy, 137 * f);                    // left stick
        place(1, 1105 * fx, 545 * fy, 137 * f);                   // right stick
        place(2, 454 * fx, 545 * fy, 137 * f);                    // d-pad
        place(3, 1327 * fx, 363 * fy, 57 * f);                    // A
        place(4, 1413 * fx, 277 * fy, 57 * f);                    // B
        place(5, 1241 * fx, 277 * fy, 57 * f);                    // X
        place(6, 1327 * fx, 191 * fy, 57 * f);                    // Y
        place(7, 153 * fx, 72 * fy, 57 * f);                      // LB
        place(8, 311 * fx, 72 * fy, 57 * f);                      // LT
        place(9, 1406 * fx, 72 * fy, 57 * f);                     // RB
        place(10, 1248 * fx, 72 * fy, 57 * f);                    // RT
        place(11, 644 * fx, 353 * fy, 57 * f);                    // select
        place(12, 780 * fx, 353 * fy, 57 * f);                    // home
        place(13, 916 * fx, 353 * fy, 57 * f);                    // start
        place(14, 865 * fx, 651 * fy, 26 * f);                    // close the gamepad
        place(15, 652 * fx, 478 * fy, 43 * f);                    // left stick click
        place(16, 906 * fx, 478 * fy, 43 * f);                    // right stick click
        place(17, 695 * fx, 651 * fy, 26 * f);                    // settings
    }

    private void place(int i, float x, float y, float r) { ctls[i].cx = x; ctls[i].cy = y; ctls[i].r = r; }

    // ------------------------------------------------------------ touch

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN) {
            int i = e.getActionIndex(), id = e.getPointerId(i);
            if (id < held.length) {
                int c = hit(e.getX(i), e.getY(i));
                held[id] = c;
                if (c >= 0) {
                    if (ctls[c].kind == C_CLOSE) { held[id] = -1; l.close(); return true; }
                    if (ctls[c].kind == C_SETTINGS) { held[id] = -1; l.settings(); return true; }
                    int k = ctls[c].kind;
                    if (k != C_STICK_L && k != C_STICK_R) {         // sticks move freely, no buzz
                        l.haptic(false);
                        final int pid = id;
                        Runnable r = () -> { if (held[pid] >= 0) l.haptic(true); };
                        holdBuzz[id] = r;
                        postDelayed(r, HOLD_MS);
                    }
                }
            }
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_POINTER_UP || a == MotionEvent.ACTION_CANCEL) {
            if (a == MotionEvent.ACTION_CANCEL) {
                java.util.Arrays.fill(held, -1);
                for (int k = 0; k < holdBuzz.length; k++) cancelBuzz(k);
            } else {
                int id = e.getPointerId(e.getActionIndex());
                if (id < held.length) { held[id] = -1; cancelBuzz(id); }
            }
        }
        update(e, a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1);
        return true;
    }

    private void cancelBuzz(int id) {
        if (holdBuzz[id] != null) { removeCallbacks(holdBuzz[id]); holdBuzz[id] = null; }
    }

    /** The control under (x, y): the nearest one within reach (a bit beyond its circle). */
    private int hit(float x, float y) {
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < ctls.length; i++) {
            Ctl c = ctls[i];
            float reach = c.kind == C_STICK_L || c.kind == C_STICK_R || c.kind == C_DPAD ? c.r * 1.5f : c.r * 1.35f;
            float d = (float) Math.hypot(x - c.cx, y - c.cy);
            if (d < reach && d / reach < bestD) { bestD = d / reach; best = i; }
        }
        return best;
    }

    /** Rebuilds the whole state from the fingers down now; sends a report when it changed. */
    private void update(MotionEvent e, int lifted) {
        java.util.Arrays.fill(pressed, false);
        float nlx = 0, nly = 0, nrx = 0, nry = 0;
        int nhat = 0;
        for (int k = 0; k < e.getPointerCount(); k++) {
            if (k == lifted) continue;
            int id = e.getPointerId(k);
            if (id >= held.length || held[id] < 0) continue;
            int i = held[id];
            Ctl c = ctls[i];
            float dx = (e.getX(k) - c.cx) / c.r, dy = (e.getY(k) - c.cy) / c.r;
            pressed[i] = true;
            if (c.kind == C_STICK_L || c.kind == C_STICK_R) {
                float m = (float) Math.hypot(dx, dy);
                if (m > 1) { dx /= m; dy /= m; }
                if (c.kind == C_STICK_L) { nlx = dx; nly = dy; } else { nrx = dx; nry = dy; }
                pressed[i] = false;              // a stick is not a click (that's a double tap below)
            } else if (c.kind == C_DPAD) {
                nhat = direction(dx, dy);
            }
        }
        boolean moved = nlx != lx || nly != ly || nrx != rx || nry != ry || nhat != hat;
        lx = nlx; ly = nly; rx = nrx; ry = nry; hat = nhat;
        byte[] r = report();
        if (last == null || !java.util.Arrays.equals(r, last)) {
            last = r;
            l.report(r);
            invalidate();
        } else if (moved) invalidate();
    }

    /** 8-way: 1 up, 2 up-right … 8 up-left; 0 in the dead middle. */
    private static int direction(float dx, float dy) {
        if (Math.hypot(dx, dy) < 0.3) return 0;
        double ang = Math.toDegrees(Math.atan2(dx, -dy));          // 0 = up, clockwise
        if (ang < 0) ang += 360;
        return 1 + (int) Math.round(ang / 45.0) % 8;
    }

    private byte[] report() {
        int buttons = 0, lt = 0, rt = 0;
        for (int i = 0; i < ctls.length; i++) {
            if (!pressed[i]) continue;
            if (ctls[i].kind == C_BUTTON) buttons |= ctls[i].bit;
            else if (ctls[i].kind == C_LT) lt = 32767;
            else if (ctls[i].kind == C_RT) rt = 32767;
        }
        byte[] b = new byte[15];
        put(b, 0, axis(lx)); put(b, 2, axis(ly)); put(b, 4, axis(rx)); put(b, 6, axis(ry));
        put(b, 8, lt); put(b, 10, rt); put(b, 12, buttons);
        b[14] = (byte) hat;
        return b;
    }

    /** The neutral report: everything released. */
    static byte[] neutral() {
        byte[] b = new byte[15];
        put(b, 0, 0x8000); put(b, 2, 0x8000); put(b, 4, 0x8000); put(b, 6, 0x8000);
        return b;
    }

    private static int axis(float v) { return Math.max(0, Math.min(65535, Math.round(v * 32767f) + 0x8000)); }

    private static void put(byte[] b, int at, int v) { b[at] = (byte) v; b[at + 1] = (byte) (v >> 8); }

    // ------------------------------------------------------------ drawing

    @Override protected void onDraw(Canvas c) {
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int key = ui.tonal, keyText = ui.onTonal;                       // Monet: the tonal keys
        int knob = ui.accent, knobText = ui.onAccent;                   // the sticks' caps, and keys held
        int edge = Ui.alpha(ui.onTonal, 0.35f);
        int arrow = Ui.blend(ui.tonal, ui.onTonal, 0.45f);
        for (int i = 0; i < ctls.length; i++) {
            Ctl k = ctls[i];
            switch (k.kind) {
                case C_STICK_L:
                case C_STICK_R: {
                    ring(c, k.cx, k.cy, k.r, key, edge);
                    float sx = k.kind == C_STICK_L ? lx : rx, sy = k.kind == C_STICK_L ? ly : ry;
                    float x = k.cx + sx * k.r * 0.45f, y = k.cy + sy * k.r * 0.45f, r = k.r * 0.55f;
                    disc(c, x, y, r, knob);
                    label(c, k.kind == C_STICK_L ? "L" : "R", x, y, r * 0.95f, knobText);
                    break;
                }
                case C_DPAD: {
                    ring(c, k.cx, k.cy, k.r, key, edge);
                    float a = k.r * 0.26f;
                    int[][] dirs = {{0, -1, 1}, {1, 0, 3}, {0, 1, 5}, {-1, 0, 7}};   // dx, dy, its hat value
                    for (int[] d : dirs) {
                        // lit for its own direction and both diagonals next to it (up: 8, 1, 2)
                        boolean on = hat != 0 && ((hat - d[2] + 8) % 8 <= 1 || (d[2] - hat + 8) % 8 <= 1);
                        float x = k.cx + d[0] * k.r * 0.52f, y = k.cy + d[1] * k.r * 0.52f;
                        RectF r = new RectF(x - a, y - a, x + a, y + a);
                        p.setStyle(Paint.Style.FILL);
                        p.setColor(on ? knob : arrow);
                        c.drawRoundRect(r, a * 0.35f, a * 0.35f, p);
                    }
                    break;
                }
                case C_CLOSE:
                case C_SETTINGS:
                    label(c, k.label, k.cx, k.cy, k.r * 1.5f, pressed[i] ? knob : ui.fg);   // plain icons, no key
                    break;
                case C_LT:
                case C_RT:
                case C_BUTTON: {
                    int fill = pressed[i] ? knob : key;
                    int text = pressed[i] ? knobText : keyText;
                    boolean wide = k.label.length() >= 2 && !k.label.equals("LTS") && !k.label.equals("RTS");
                    if (wide) {                                             // shoulders and SELECT / HOME / START
                        boolean mid = k.label.length() > 2;
                        float hw = k.r * (mid ? 1.1f : 1.25f), hh = k.r * (mid ? 0.55f : 0.63f);
                        RectF r = new RectF(k.cx - hw, k.cy - hh, k.cx + hw, k.cy + hh);
                        p.setStyle(Paint.Style.FILL);
                        p.setColor(fill);
                        c.drawRoundRect(r, k.r * 0.28f, k.r * 0.28f, p);
                        label(c, k.label, k.cx, k.cy, k.r * (mid ? 0.32f : 0.45f), text);
                    } else {
                        disc(c, k.cx, k.cy, k.r, fill);
                        label(c, k.label, k.cx, k.cy, k.r * (k.label.length() > 1 ? 0.5f : 0.62f), text);
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }

    private void label(Canvas c, String s, float x, float y, float size, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setTextSize(size);
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(s, x, y - (fm.ascent + fm.descent) / 2, p);
    }

    private void disc(Canvas c, float x, float y, float r, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawCircle(x, y, r, p);
    }

    private void ring(Canvas c, float x, float y, float r, int fill, int edge) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(fill);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * dp);
        p.setColor(edge);
        c.drawCircle(x, y, r, p);
    }
}
