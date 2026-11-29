// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** A stick inside a ring. Stick: lean it for an arrow key, further for faster repeats; tap is OK,
 *  a long press is Back. Ring: turn it for the volume, one step per 18 degrees. */
final class AnalogPad extends View {
    interface Listener {
        void key(int code);
        void volume(int dir);
    }

    private static final int NONE = 0, STICK = 1, RING = 2;
    private static final float STEP = (float) Math.toRadians(18);
    private static final long SLOW = 360, FAST = 70, LONG = 500;

    private final Ui ui;
    private final Listener l;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF arc = new RectF();

    private int mode = NONE, dir;
    private float ox, oy, kx, ky, lastAngle, turned, ringGlow;
    private boolean moved, held;

    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (dir == 0) return;
            fire(dir);
            postDelayed(this, interval());
        }
    };
    private final Runnable longPress = this::longPress;

    private void longPress() {
        if (mode != STICK || moved) return;
        held = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        l.key(Atv.BACK);
    }

    AnalogPad(Context c, Ui ui, Listener l) {
        super(c);
        this.ui = ui;
        this.l = l;
        setHapticFeedbackEnabled(Ui.haptics);
        setContentDescription(L.t("Аналоговый пульт"));
    }

    private float outer() { return Math.min(getWidth(), getHeight()) / 2f; }
    private float rim() { return outer() * 0.24f; }
    private float inner() { return outer() - rim() - ui.dp(6); }
    private float dead() { return inner() * 0.22f; }
    private float reach() { return inner() * 0.62f; }

    private long interval() {
        float t = (float) (Math.hypot(kx, ky) - dead()) / Math.max(1f, reach() - dead());
        t = Math.max(0f, Math.min(1f, t));
        return (long) (SLOW + (FAST - SLOW) * t * t);
    }

    private void fire(int code) {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        l.key(code);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                double r = Math.hypot(x - cx, y - cy);
                if (r > outer() + ui.dp(8)) return false;
                getParent().requestDisallowInterceptTouchEvent(true);
                if (r > inner()) {
                    mode = RING;
                    lastAngle = (float) Math.atan2(y - cy, x - cx);
                    turned = 0;
                    ringGlow = 1;
                } else {
                    mode = STICK;
                    ox = x; oy = y; kx = ky = 0;
                    moved = held = false;
                    dir = 0;
                    postDelayed(longPress, LONG);
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (mode == RING) turn((float) Math.atan2(y - cy, x - cx));
                else if (mode == STICK) lean(x - ox, y - oy);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                removeCallbacks(repeat);
                if (mode == STICK && !moved && !held && e.getActionMasked() == MotionEvent.ACTION_UP) fire(Atv.OK);
                mode = NONE;
                dir = 0;
                kx = ky = 0;
                ringGlow = 0;
                invalidate();
                return true;
        }
        return true;
    }

    private void turn(float a) {
        float d = a - lastAngle;
        if (d > Math.PI) d -= 2 * Math.PI;
        if (d < -Math.PI) d += 2 * Math.PI;
        lastAngle = a;
        turned += d;
        while (Math.abs(turned) >= STEP) {
            int s = turned > 0 ? 1 : -1;
            turned -= s * STEP;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            l.volume(s);
        }
    }

    private void lean(float dx, float dy) {
        float m = (float) Math.hypot(dx, dy), max = reach();
        if (m > max) { dx *= max / m; dy *= max / m; m = max; }
        kx = dx; ky = dy;
        if (m < dead()) {
            if (dir != 0) { dir = 0; removeCallbacks(repeat); }
            return;
        }
        if (held) return;
        moved = true;
        removeCallbacks(longPress);
        float ax = Math.abs(dx), ay = Math.abs(dy);
        boolean horizontal = dir == Atv.LEFT || dir == Atv.RIGHT;
        boolean h = dir == 0 ? ax > ay : horizontal ? ax * 1.3f > ay : ax > ay * 1.3f;
        int d = h ? (dx > 0 ? Atv.RIGHT : Atv.LEFT) : (dy > 0 ? Atv.DOWN : Atv.UP);
        if (d == dir) return;
        dir = d;
        removeCallbacks(repeat);
        fire(d);
        postDelayed(repeat, Math.max(interval(), 260));
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, out = outer(), rim = rim(), in = inner();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(rim);
        p.setColor(mode == RING ? ui.primC : ui.tonal);
        c.drawCircle(cx, cy, out - rim / 2f, p);

        int mark = mode == RING ? ui.onPrimC : ui.onTonal;
        p.setColor(mark);
        p.setStrokeWidth(ui.dp(2));
        float rr = out - rim / 2f, s = rim * 0.2f;
        float lx = cx - rr * 0.707f, ly = cy + rr * 0.707f, rx = cx + rr * 0.707f;
        c.drawLine(lx - s, ly, lx + s, ly, p);
        c.drawLine(rx - s, ly, rx + s, ly, p);
        c.drawLine(rx, ly - s, rx, ly + s, p);
        p.setColor(Ui.alpha(mark, 0.45f));
        arc.set(cx - rr, cy - rr, cx + rr, cy + rr);
        c.drawArc(arc, 60, 60, false, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(ui.surfVar);
        c.drawCircle(cx, cy, in, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(ui.dp(2.4f));
        float ar = in * 0.78f, w = in * 0.09f;
        chevron(c, cx, cy - ar, 0, w, dir == Atv.UP);
        chevron(c, cx + ar, cy, 90, w, dir == Atv.RIGHT);
        chevron(c, cx, cy + ar, 180, w, dir == Atv.DOWN);
        chevron(c, cx - ar, cy, 270, w, dir == Atv.LEFT);

        float bx = mode == STICK ? ox + kx : cx, by = mode == STICK ? oy + ky : cy, kr = in * 0.34f;
        double off = Math.hypot(bx - cx, by - cy), lim = in - kr;
        if (off > lim) { bx = cx + (float) ((bx - cx) * lim / off); by = cy + (float) ((by - cy) * lim / off); }
        p.setStyle(Paint.Style.FILL);
        p.setColor(ui.primC);
        c.drawCircle(bx, by, kr, p);
        p.setColor(ui.onPrimC);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
        p.setTextSize(kr * 0.62f);
        c.drawText("OK", bx, by - (p.descent() + p.ascent()) / 2f, p);
        p.setFakeBoldText(false);
    }

    private void chevron(Canvas c, float x, float y, float deg, float w, boolean on) {
        p.setColor(on ? ui.accent : Ui.alpha(ui.onSurfVar, 0.55f));
        c.save();
        c.rotate(deg, x, y);
        path.rewind();
        path.moveTo(x - w, y + w * 0.5f);
        path.lineTo(x, y - w * 0.5f);
        path.lineTo(x + w, y + w * 0.5f);
        c.drawPath(path, p);
        c.restore();
    }
}
