// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.ConsumerIrManager;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** The phone's infrared emitter as a TV remote (IrProto has the codes). A TV added here is a
 *  pseudo-host "ir:<id>" in the TV list: nothing on the network ever goes to it, the remote's
 *  keys come here instead (MainActivity.tvKey). Phones without an emitter get no IR TVs at all.
 *  TVs are kept in prefs "ir_tvs": [{id, name, brand, variant}]. */
final class IrRemote {
    static final String PREFIX = "ir:", MODEL = "ir";
    private static final long HOLD_MAX_MS = 20000;               // a key stuck "held" stops by itself

    private final ConsumerIrManager irm;
    private final SharedPreferences prefs;
    private final boolean emitter;
    private static final ExecutorService tx = Executors.newSingleThreadExecutor();   // one sender for the app: frames never overlap

    // the key being pressed: a new press flips the RC5 / RC6 toggle, a held one keeps it
    private volatile int pressId;
    private volatile boolean holding;
    private volatile int downCode = -1;
    private volatile long upAt;
    private boolean toggle;

    IrRemote(Context c) {
        prefs = c.getSharedPreferences("fling", Context.MODE_PRIVATE);
        ConsumerIrManager m = null;
        boolean has = false;
        try {
            if (c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CONSUMER_IR)) {
                m = (ConsumerIrManager) c.getSystemService(Context.CONSUMER_IR_SERVICE);
                has = m != null && m.hasIrEmitter();
            }
        } catch (Exception ignored) {}
        irm = m;
        emitter = has;
    }

    /** The phone can send infrared. */
    boolean available() { return emitter; }

    /** An IR TV's pseudo-host: no network path may touch it. */
    boolean handles(String host) { return host != null && host.startsWith(PREFIX); }

    // ------------------------------------------------------------ the saved TVs

    private JSONArray saved() {
        try { return new JSONArray(prefs.getString("ir_tvs", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    private JSONObject entry(String host) {
        JSONArray a = saved();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && host.equals(PREFIX + o.optInt("id"))) return o;
        }
        return null;
    }

    /** The TV list's entries (none without an emitter). */
    List<Discovery.Device> devices() {
        List<Discovery.Device> out = new ArrayList<>();
        if (!emitter) return out;
        JSONArray a = saved();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(new Discovery.Device(o.optString("name"), PREFIX + o.optInt("id"), MODEL));
        }
        return out;
    }

    /** Saves a TV; returns its entry. */
    Discovery.Device add(String brand, int variant, String name) {
        JSONArray a = saved();
        int id = 1;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) id = Math.max(id, o.optInt("id") + 1);
        }
        try { a.put(new JSONObject().put("id", id).put("name", name).put("brand", brand).put("variant", variant)); }
        catch (Exception ignored) {}
        prefs.edit().putString("ir_tvs", a.toString()).apply();
        return new Discovery.Device(name, PREFIX + id, MODEL);
    }

    void rename(String host, String name) {
        JSONArray a = saved();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && host.equals(PREFIX + o.optInt("id"))) try { o.put("name", name); } catch (Exception ignored) {}
        }
        prefs.edit().putString("ir_tvs", a.toString()).apply();
    }

    void forget(String host) {
        JSONArray a = saved(), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !host.equals(PREFIX + o.optInt("id"))) out.put(o);
        }
        prefs.edit().putString("ir_tvs", out.toString()).apply();
    }

    /** The TV's code set, or null. */
    IrProto.Set set(String host) {
        JSONObject o = host == null ? null : entry(host);
        return o == null ? null : IrProto.set(o.optString("brand"), o.optInt("variant", 1));
    }

    /** "Samsung", "Sharp 2": the code set, for the TV's card. */
    String label(String host) {
        IrProto.Set s = set(host);
        return s == null ? "" : s.label();
    }

    // ------------------------------------------------------------ keys

    /** The remote's key (Atv's Android key codes) as an IrProto key, or -1. */
    static int irKey(int code) {
        switch (code) {
            case Atv.POWER: return IrProto.POWER;
            case Atv.VOL_UP: return IrProto.VOL_UP;
            case Atv.VOL_DOWN: return IrProto.VOL_DOWN;
            case Atv.MUTE: return IrProto.MUTE;
            case Atv.CH_UP: return IrProto.CH_UP;
            case Atv.CH_DOWN: return IrProto.CH_DOWN;
            case Atv.UP: return IrProto.UP;
            case Atv.DOWN: return IrProto.DOWN;
            case Atv.LEFT: return IrProto.LEFT;
            case Atv.RIGHT: return IrProto.RIGHT;
            case Atv.OK: case Atv.ENTER: return IrProto.OK;
            case Atv.BACK: return IrProto.BACK;
            case Atv.HOME: return IrProto.HOME;
            case KeyEvent.KEYCODE_MENU: return IrProto.MENU;
            case Atv.INPUT: return IrProto.SOURCE;
            case KeyEvent.KEYCODE_MEDIA_PLAY: return IrProto.PLAY;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: return IrProto.PAUSE;
            default:
                if (code >= Atv.digit(0) && code <= Atv.digit(9)) return IrProto.DIGIT_0 + code - Atv.digit(0);
                return -1;
        }
    }

    /** The TV's code set has this key. */
    boolean has(String host, int code) {
        IrProto.Set s = set(host);
        int k = irKey(code);
        return s != null && k >= 0 && s.has(k);
    }

    /** One press (a click, TalkBack). Skipped when the same key was just sent by down(). */
    void key(String host, int code) {
        if (code == downCode && (holding || SystemClock.elapsedRealtime() - upAt < 700)) { if (!holding) downCode = -1; return; }
        IrProto.Set s = set(host);
        int k = irKey(code);
        if (s == null || k < 0) return;
        final int id = ++pressId;
        holding = false;
        tx.execute(() -> run(id, s, k, false));
    }

    /** The key goes down: sent at once, repeated while it stays down. */
    void down(String host, int code) {
        IrProto.Set s = set(host);
        int k = irKey(code);
        if (s == null || k < 0) return;
        final int id = ++pressId;
        downCode = code;
        holding = true;
        tx.execute(() -> run(id, s, k, true));
    }

    void up() {
        if (!holding) return;
        holding = false;
        upAt = SystemClock.elapsedRealtime();
    }

    /** "Power" of a code set, for the test while a TV is added. */
    void test(IrProto.Set s, int irKey) {
        final int id = ++pressId;
        holding = false;
        tx.execute(() -> run(id, s, irKey, false));
    }

    /** On the sender thread: the first frame(s), then the "held" frame while the key is down. */
    private void run(int id, IrProto.Set s, int key, boolean hold) {
        toggle = !toggle;
        IrProto.Signal g = IrProto.signal(s, key, toggle);
        if (g == null) return;
        for (int i = 0; i < g.sends; i++) send(g.hz, g.first);
        long until = SystemClock.elapsedRealtime() + HOLD_MAX_MS;
        while (hold && holding && pressId == id && SystemClock.elapsedRealtime() < until) send(g.hz, g.again);
    }

    /** Transmits and keeps the protocol's frame rate: the pause at the end counts too. */
    private void send(int hz, int[] pattern) {
        long t0 = SystemClock.elapsedRealtime();
        long us = 0;
        for (int p : pattern) us += p;
        try { irm.transmit(hz, pattern); }
        catch (Exception e) { Diag.log("ir", "transmit: " + e); }
        long rest = us / 1000 - (SystemClock.elapsedRealtime() - t0);
        if (rest > 0) try { Thread.sleep(rest); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
    }

    /** A remote key that repeats while held when the current TV is an IR one; a network TV
     *  keeps the plain click. Touching the key also keeps the page from scrolling under it. */
    View hold(View key, int code, Supplier<String> host) {
        key.setOnTouchListener((v, e) -> {
            String h = host.get();
            if (!handles(h)) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    ViewParent p = v.getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(true);
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    down(h, code);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    up();
                    break;
            }
            return false;                                          // the ripple and the click go on
        });
        return key;
    }
}
