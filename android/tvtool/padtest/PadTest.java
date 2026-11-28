// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.padtest;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.LinkedHashMap;
import java.util.Map;

/** A test screen for the TV: every gamepad button lights while held and stays marked once it
 *  has worked; both sticks, the triggers and the hat are drawn live. The same state is in the
 *  view's content description ("seen: … | held: … | L x,y R x,y LT RT hat"), readable over ADB. */
public class PadTest extends Activity {
    private Pad v;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        v = new Pad(this);
        v.setFocusable(true);
        setContentView(v);
        v.requestFocus();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        String n = v.name(e.getKeyCode());
        if (n == null || !fromPad(e.getSource())) return super.dispatchKeyEvent(e);
        v.key(n, e.getAction() == KeyEvent.ACTION_DOWN, e.getDevice());
        return true;                             // Back / Home of the pad stay here while testing
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (!fromPad(e.getSource())) return super.dispatchGenericMotionEvent(e);
        v.motion(e);
        return true;
    }

    private static boolean fromPad(int src) {
        return (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (src & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD;
    }

    static final class Pad extends View {
        private final Map<String, Integer> keys = new LinkedHashMap<>();
        private final Map<String, Boolean> held = new LinkedHashMap<>(), seen = new LinkedHashMap<>();
        private float lx, ly, rx, ry, lt, rt, hx, hy;
        private String device = "—";
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Pad(Context c) {
            super(c);
            String[][] k = {{"A", "" + KeyEvent.KEYCODE_BUTTON_A}, {"B", "" + KeyEvent.KEYCODE_BUTTON_B},
                    {"X", "" + KeyEvent.KEYCODE_BUTTON_X}, {"Y", "" + KeyEvent.KEYCODE_BUTTON_Y},
                    {"LB", "" + KeyEvent.KEYCODE_BUTTON_L1}, {"RB", "" + KeyEvent.KEYCODE_BUTTON_R1},
                    {"LT", "" + KeyEvent.KEYCODE_BUTTON_L2}, {"RT", "" + KeyEvent.KEYCODE_BUTTON_R2},
                    {"BACK", "" + KeyEvent.KEYCODE_BUTTON_SELECT}, {"START", "" + KeyEvent.KEYCODE_BUTTON_START},
                    {"HOME", "" + KeyEvent.KEYCODE_BUTTON_MODE}, {"LS", "" + KeyEvent.KEYCODE_BUTTON_THUMBL},
                    {"RS", "" + KeyEvent.KEYCODE_BUTTON_THUMBR}, {"UP", "" + KeyEvent.KEYCODE_DPAD_UP},
                    {"DOWN", "" + KeyEvent.KEYCODE_DPAD_DOWN}, {"LEFT", "" + KeyEvent.KEYCODE_DPAD_LEFT},
                    {"RIGHT", "" + KeyEvent.KEYCODE_DPAD_RIGHT}};
            for (String[] x : k) { keys.put(x[0], Integer.parseInt(x[1])); held.put(x[0], false); seen.put(x[0], false); }
            keys.put("BACK", KeyEvent.KEYCODE_BUTTON_SELECT);
            describe();
        }

        String name(int code) {
            if (code == KeyEvent.KEYCODE_BACK) return "BACK";
            if (code == KeyEvent.KEYCODE_HOME) return "HOME";
            for (Map.Entry<String, Integer> e : keys.entrySet()) if (e.getValue() == code) return e.getKey();
            return null;
        }

        void key(String n, boolean down, InputDevice d) {
            held.put(n, down);
            if (down) seen.put(n, true);
            if (d != null) device = d.getName();
            describe();
            invalidate();
        }

        void motion(MotionEvent e) {
            lx = e.getAxisValue(MotionEvent.AXIS_X); ly = e.getAxisValue(MotionEvent.AXIS_Y);
            rx = e.getAxisValue(MotionEvent.AXIS_Z); ry = e.getAxisValue(MotionEvent.AXIS_RZ);
            lt = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
            rt = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
            hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            mark("LT", lt > 0.5f); mark("RT", rt > 0.5f);
            mark("UP", hy < -0.5f); mark("DOWN", hy > 0.5f); mark("LEFT", hx < -0.5f); mark("RIGHT", hx > 0.5f);
            if (Math.abs(lx) > 0.5f || Math.abs(ly) > 0.5f) seen.put("LSTICK", true);
            if (Math.abs(rx) > 0.5f || Math.abs(ry) > 0.5f) seen.put("RSTICK", true);
            if (e.getDevice() != null) device = e.getDevice().getName();
            describe();
            invalidate();
        }

        private void mark(String n, boolean on) { held.put(n, on); if (on) seen.put(n, true); }

        private void describe() {
            StringBuilder s = new StringBuilder("seen:");
            for (Map.Entry<String, Boolean> e : seen.entrySet()) if (e.getValue()) s.append(' ').append(e.getKey());
            s.append(" | held:");
            for (Map.Entry<String, Boolean> e : held.entrySet()) if (e.getValue()) s.append(' ').append(e.getKey());
            s.append(String.format(java.util.Locale.ROOT, " | L %.2f,%.2f R %.2f,%.2f LT %.2f RT %.2f hat %.0f,%.0f | %s",
                    lx, ly, rx, ry, lt, rt, hx, hy, device));
            setContentDescription(s.toString());
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(0xFF101216);
            float w = getWidth(), h = getHeight(), u = Math.min(w, h) / 12f;
            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(0xFFFFFFFF);
            p.setTextSize(u * 0.5f);
            c.drawText("Gamepad test · " + device, w / 2, u, p);
            stick(c, w * 0.22f, h * 0.55f, u * 2f, lx, ly, "LS");
            stick(c, w * 0.62f, h * 0.72f, u * 1.5f, rx, ry, "RS");
            String[][] grid = {{"LB", "0.10", "0.18"}, {"LT", "0.22", "0.18"}, {"RT", "0.78", "0.18"}, {"RB", "0.90", "0.18"},
                    {"BACK", "0.40", "0.30"}, {"HOME", "0.50", "0.30"}, {"START", "0.60", "0.30"},
                    {"Y", "0.85", "0.42"}, {"X", "0.78", "0.55"}, {"B", "0.92", "0.55"}, {"A", "0.85", "0.68"},
                    {"UP", "0.40", "0.62"}, {"LEFT", "0.34", "0.72"}, {"RIGHT", "0.46", "0.72"}, {"DOWN", "0.40", "0.82"}};
            for (String[] g : grid) button(c, g[0], w * Float.parseFloat(g[1]), h * Float.parseFloat(g[2]), u * 0.75f);
            bar(c, w * 0.22f - u * 1.2f, h * 0.24f, lt, "LT");
            bar(c, w * 0.78f - u * 1.2f, h * 0.24f, rt, "RT");
        }

        private void button(Canvas c, String n, float x, float y, float r) {
            boolean on = Boolean.TRUE.equals(held.get(n)), ever = Boolean.TRUE.equals(seen.get(n));
            p.setStyle(Paint.Style.FILL);
            p.setColor(on ? 0xFF5BC236 : ever ? 0xFF2E5A22 : 0xFF2A2E36);
            c.drawRoundRect(new RectF(x - r, y - r * 0.6f, x + r, y + r * 0.6f), r * 0.3f, r * 0.3f, p);
            p.setColor(0xFFFFFFFF);
            p.setTextSize(r * 0.5f);
            Paint.FontMetrics fm = p.getFontMetrics();
            c.drawText(n, x, y - (fm.ascent + fm.descent) / 2, p);
        }

        private void stick(Canvas c, float x, float y, float r, float sx, float sy, String n) {
            boolean ever = Boolean.TRUE.equals(seen.get(n.equals("LS") ? "LSTICK" : "RSTICK"));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setColor(ever ? 0xFF5BC236 : 0xFF555B66);
            c.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Boolean.TRUE.equals(held.get(n)) ? 0xFF5BC236 : 0xFFDDDDDD);
            c.drawCircle(x + sx * r, y + sy * r, r * 0.25f, p);
        }

        private void bar(Canvas c, float x, float y, float v, String n) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF2A2E36);
            c.drawRect(x, y, x + 240, y + 16, p);
            p.setColor(0xFF5BC236);
            c.drawRect(x, y, x + 240 * Math.max(0, Math.min(1, v)), y + 16, p);
        }
    }
}
