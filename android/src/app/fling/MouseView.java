// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.annotation.SuppressLint;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The remote's "Мышь" mode: a touchpad for a real mouse on the TV (MouseGestures) and the
 *  left / right buttons. The mouse is plugged into the TV over a control-only scrcpy session
 *  while the mode is shown, and unplugged when it is left or the app pauses. */
final class MouseView extends LinearLayout {
    interface Listener { void error(String msg); }

    private final Ui ui;
    private final Listener listener;
    private final Pad pad;
    private final MouseGestures g;
    private final ControlSession cs;
    private String status;           // null: ready
    private boolean adb, failed, holding;
    private final ControlSession.Listener csl = (ready, err) -> { if (holding) state(ready, err); };

    MouseView(Ui ui, float scale, Listener listener) {
        super(ui.ctx);
        this.ui = ui;
        this.listener = listener;
        setOrientation(VERTICAL);
        pad = new Pad();
        g = new MouseGestures(pad, r -> send(ScrcpyProto.uhidInput(MouseGestures.UHID_ID, r)));
        cs = ControlSession.shared(ui.ctx);                    // the remote's own channel: no second server
        cs.listen(csl);
        showStatus();
        addView(pad, ui.margins(Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(210 * scale)), 12, 4, 12, 4));
        LinearLayout row = ui.row();
        row.addView(key(L.t("ЛКМ"), MouseGestures.LEFT), ui.margins(Ui.lpW(1), 0, 0, 5, 0));
        row.addView(key(L.t("ПКМ"), MouseGestures.RIGHT), ui.margins(Ui.lpW(1), 5, 0, 0, 0));
        addView(row, ui.margins(Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT), 12, 6, 12, 4));
    }

    /** on: the mode is on screen and the app in front; host: the TV; adbOk: ADB is up. */
    void show(boolean on, String host, boolean adbOk) {
        adb = adbOk;
        if (!on || host == null || !adbOk) {
            if (holding) { g.reset(); holding = false; cs.release(this); }
            status = on && !adbOk ? L.t("Нужна отладка по Wi‑Fi") : null;
            showStatus();
            return;
        }
        if (holding && host.equals(cs.host())) return;
        holding = true;
        cs.hold(this, host, 5555);
        cs.plug(this, new byte[][]{ScrcpyProto.uhidCreate(MouseGestures.UHID_ID, 0, 0, "Fling Mouse", ScrcpyProto.HID_MOUSE),
                        ScrcpyProto.uhidInput(MouseGestures.UHID_ID, MouseGestures.released())},
                new byte[][]{ScrcpyProto.uhidInput(MouseGestures.UHID_ID, MouseGestures.released()),
                        ScrcpyProto.uhidDestroy(MouseGestures.UHID_ID)});
        state(cs.ready(), cs.error());
    }

    /** The screen is gone: no more state from the shared channel. */
    void destroy() { show(false, null, false); cs.unlisten(csl); }

    private void state(boolean ready, String err) {
        failed = err != null;
        status = ready ? null : err != null ? err + "\n" + L.t("Ещё раз") : L.t("Подключаю мышь…");
        showStatus();
    }

    private void send(byte[] msg) { cs.send(msg); }

    /** A tap on the pad while it can't work: say why, or try again. */
    private boolean notReady() {
        if (!adb) { listener.error(L.t("Мышь работает через отладку по Wi‑Fi — Настройки → «Первые шаги».")); return true; }
        if (failed) { cs.retry(); return true; }
        return !cs.ready();
    }

    @SuppressLint("ClickableViewAccessibility")
    private TextView key(String label, int mask) {
        TextView t = ui.text(label, 15, ui.fg, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(ui.dp(48));
        StateListDrawable bg = new StateListDrawable();       // lit while held
        bg.addState(new int[]{android.R.attr.state_pressed}, ui.round(ui.accA(0.35f), 14));
        bg.addState(new int[]{}, ui.round(ui.surfVar, 14));
        t.setBackground(bg);
        t.setContentDescription(label);
        t.setOnClickListener(v -> {                           // accessibility (TalkBack double tap)
            g.button(mask, true);
            g.button(mask, false);
        });
        t.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    if (notReady()) return true;
                    g.button(mask, true);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    g.button(mask, false);
                    return true;
            }
            return true;
        });
        return t;
    }

    private void showStatus() {
        pad.label.setText(status != null ? status
                : L.t("Ведите пальцем — курсор, касание — клик") + "\n" + L.t("Два пальца — прокрутка и «Назад»"));
    }

    /** The touch surface: a short hint, or the connection state; lit while touched. */
    private final class Pad extends FrameLayout {
        final TextView label;
        private boolean ignore;

        Pad() {
            super(ui.ctx);
            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_pressed}, ui.round(ui.accA(0.14f), 18));
            bg.addState(new int[]{}, ui.round(ui.fgA(ui.dark ? 0.08f : 0.045f), 18));
            setBackground(bg);
            setContentDescription(L.t("Мышь"));
            label = ui.text("", 13, ui.fgA(0.4f), false);
            label.setGravity(Gravity.CENTER);
            label.setLineSpacing(ui.dp(4), 1f);
            int m = ui.dp(16);
            label.setPadding(m, m, m, m);
            addView(label, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            getParent().requestDisallowInterceptTouchEvent(a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL);
            if (a == MotionEvent.ACTION_DOWN) {
                ignore = notReady();
                setPressed(!ignore);
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) setPressed(false);
            if (ignore) return true;
            return g.onTouch(e);
        }
    }
}
