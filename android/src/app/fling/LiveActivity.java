// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** LIVE: the TV screen on the phone (scrcpy over Fling's ADB, see Scrcpy) and a remote on top.
 *
 *  Touch rule on the video — one gesture, one TV key, always the same, overlay shown or not:
 *    tap = OK, swipe = arrow in that direction (held after the swipe = auto-repeat),
 *    press and hold = Back.
 *  The mini remote (Back, Home, arrows, volume, play/pause, keyboard, close) opens with the
 *  remote handle in the bottom corner and hides itself 3 s after the last touch. A one-line hint
 *  with this rule shows on the first LIVE start. The phone's volume keys change the TV volume.
 *
 *  Extras: "host" (String), "port" (int, ADB port of the TV). */
public final class LiveActivity extends Activity implements SurfaceHolder.Callback {
    static final String EXTRA_HOST = "host", EXTRA_PORT = "port";

    private static final int HIDE_MS = 3000;
    private static final int REPEAT_FIRST_MS = 400, REPEAT_EVERY_MS = 110;
    private static final int MAX_RETRIES = 6;
    private static final int MAX_LOWER = 2;                     // adaptive quality: at most two steps down
    private static final int STALL_WINDOW_MS = 20_000, STALLS_TO_LOWER = 3, SETTLE_MS = 5000;
    // the dark-theme colours of Ui: LIVE is always on black, whatever the app theme
    private static final int GREEN = 0xFF30D158, ORANGE = 0xFFFF9F0A, RED = 0xFFFF453A;
    private static final int WHITE = 0xFFFFFFFF;
    /** Panels over the video: the theme's own (Monet) surface, see-through. */
    private int PANEL = 0xB3101012;

    private final Handler h = new Handler(Looper.getMainLooper());
    /** Control messages go out in order on one thread (socket writes never run on the main thread). */
    private final ExecutorService ctl = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "live-ctl");
        t.setDaemon(true);
        return t;
    });

    private Ui ui;
    private String host;
    private int port;

    // views
    private FrameLayout root, overlay;
    /** The three groups of keys: moved under the video when upright, to its sides when sideways. */
    private LinearLayout leftKeys, bottomKeys, below;
    private View dpadView;
    private boolean portrait;
    private AspectFrame frame;
    private SurfaceView video;
    private LinearLayout status, chipRow;
    private ProgressBar spinner;
    private TextView statusText, retry, chip, badge, hint;
    private ImageView handle, mouseKey;
    private EditText kb;
    /** Mouse mode: the video is a touchpad for a HID mouse plugged into the TV (MouseGestures). */
    private boolean mouseOn;
    private MouseGestures mouse;

    // connection state (main thread only)
    private boolean resumed, surfaceReady;
    private int gen;                         // bumps on every connect/disconnect; stale results are dropped
    private volatile Scrcpy.Session session;
    private VideoDecoder dec;
    private boolean tailscale;
    private int lower;                       // adaptive quality steps taken (0..MAX_LOWER)
    private int retries;
    private String lastError;
    private long connectedAt, lastReset;
    private int lastStalls, slowSeconds;
    private final ArrayDeque<Long> stallTimes = new ArrayDeque<>();

    // network changes
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback netCb;
    private Network currentNet;
    private boolean netKnown;

    // ------------------------------------------------------------ lifecycle

    @Override protected void onCreate(Bundle b) {
        L.init(this);
        super.onCreate(b);
        host = getIntent().getStringExtra(EXTRA_HOST);
        port = getIntent().getIntExtra(EXTRA_PORT, 5555);
        if (host == null || host.isEmpty()) { finish(); return; }
        ui = new Ui(this);
        PANEL = Ui.alpha(Ui.blend(ui.card, ui.tonal, 0.35f), 0.82f);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        w.setStatusBarColor(Color.BLACK);
        w.setNavigationBarColor(Color.BLACK);
        setContentView(build());
        arrange();
        cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        immersive();
        registerNetwork();
        retries = 0;
        if (surfaceReady && session == null) connect(false);
    }

    @Override protected void onPause() {
        resumed = false;
        unregisterNetwork();
        hideKeyboard();
        disconnect();
        super.onPause();
    }

    @Override protected void onDestroy() {
        disconnect();
        if (atv != null) atv.disconnect();
        h.removeCallbacksAndMessages(null);
        ctl.shutdown();
        super.onDestroy();
    }

    /** Rotation without a restart (configChanges): the stream keeps going, the keys move. */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        arrange();
    }

    /** Upright: video on top, the remote under it — always there, under the thumb.
     *  Sideways: the video fills the screen, the keys on its sides, shown / hidden by the remote button. */
    private void arrange() {
        portrait = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        for (View v : new View[]{leftKeys, dpadView, bottomKeys}) {
            if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        }
        FrameLayout.LayoutParams fl = (FrameLayout.LayoutParams) frame.getLayoutParams();
        if (portrait) {
            fl.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            fl.topMargin = ui.dp(36);
            leftKeys.setOrientation(LinearLayout.HORIZONTAL);
            below.addView(leftKeys, new LinearLayout.LayoutParams(-2, -2));
            int d = ui.dp(232);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(d, d);
            dp.topMargin = ui.dp(22);
            dp.bottomMargin = ui.dp(22);
            below.addView(dpadView, dp);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.bottomMargin = ui.dp(28);
            below.addView(bottomKeys, bp);
            below.setVisibility(View.VISIBLE);
            overlay.setVisibility(View.GONE);
            if (handle != null) handle.setVisibility(View.GONE);
        } else {
            fl.gravity = Gravity.CENTER;
            fl.topMargin = 0;
            leftKeys.setOrientation(LinearLayout.VERTICAL);
            FrameLayout.LayoutParams lpL = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL);
            lpL.leftMargin = ui.dp(16);
            overlay.addView(leftKeys, lpL);
            overlay.addView(dpadView, dpadLp());
            FrameLayout.LayoutParams lpB = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lpB.bottomMargin = ui.dp(14);
            overlay.addView(bottomKeys, lpB);
            below.setVisibility(View.GONE);
            if (handle != null && (session != null || (BuildConfig.DEBUG && getIntent().getBooleanExtra("demo", false)))) handle.setVisibility(View.VISIBLE);
        }
        frame.setLayoutParams(fl);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) immersive();
    }

    @Override public void surfaceCreated(SurfaceHolder sh) {
        surfaceReady = true;
        if (resumed && session == null) connect(false);
    }

    @Override public void surfaceChanged(SurfaceHolder sh, int format, int width, int height) {}

    /** The codec renders into this Surface: it must be released before this returns. */
    @Override public void surfaceDestroyed(SurfaceHolder sh) {
        surfaceReady = false;
        disconnect();
    }

    private void immersive() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            w.getDecorView();                            // creates the decor: no controller before it
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(legacyImmersiveFlags());
        }
    }

    @SuppressWarnings("deprecation")
    private static int legacyImmersiveFlags() {
        return View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
    }

    // ------------------------------------------------------------ connection

    private void connect(boolean again) {
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("demo", false)) {   // debug builds: the keys only, no TV
            status.setVisibility(View.GONE);
            return;
        }
        if (!resumed || !surfaceReady) return;
        disconnect();
        final int g = gen;
        showProgress(again ? L.t("Переподключение…") : L.t("Подключение…"));
        final int steps = lower;
        Thread t = new Thread(() -> {
            try {
                boolean ts = Tailnet.isTailnetHost(host) || Tailnet.routedViaTailnet(host);
                Scrcpy.Options o = Scrcpy.Options.forNetwork(ts);
                // Many boxes encode H.264 in software only (8-19 frames/s, all cores busy) but H.265
                // in hardware (40-57 frames/s, half the delay): use the TV's hardware codec
                String codec = hwCodec(host);
                if (codec != null) o.codec = codec;
                pointerW = pointerWidth(host);                          // the mouse: counts per picture dp
                h.post(this::rescaleMouse);
                boolean soft = codec == null;                          // unknown or software: keep it small
                if (soft && !getSharedPreferences("fling", MODE_PRIVATE).getBoolean("live_sharp", false))
                    o.maxSize = Math.min(o.maxSize == 0 ? 800 : o.maxSize, 800);
                for (int i = 0; i < steps; i++) {
                    Scrcpy.Options l = o.lower();
                    if (l != null) o = l;
                }
                Scrcpy.Session s = Scrcpy.open(this, host, port, o);
                h.post(() -> {
                    if (g != gen || !resumed || !surfaceReady) { closeQuietly(s); return; }
                    started(s, ts);
                });
            } catch (Exception e) {
                h.post(() -> { if (g == gen) failed(e, again); });
            }
        }, "live-connect");
        t.setDaemon(true);
        t.start();
    }

    /** "h264" or "h265": the codec this TV encodes in hardware (H.264 first: any phone decodes it),
     *  or null (only software ones, or unknown). Asked once per TV, then remembered; a failed
     *  H.265 start keeps that TV on small H.264 from then on (see failed()). */
    private String hwCodec(String tv) {
        android.content.SharedPreferences p = getSharedPreferences("fling", MODE_PRIVATE);
        String key = "live_hw:" + tv;
        if (p.contains(key)) { String v = p.getString(key, ""); return v.isEmpty() ? null : v; }
        String found = "";
        try {
            String out = new Adb(this).shell(tv, "dumpsys media.player");
            int i = out.indexOf("Encoder infos");
            boolean avcHw = false, hevcHw = false;
            if (i >= 0) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("Encoder \"([^\"]+)\"").matcher(out.substring(i));
                while (m.find()) {
                    String n = m.group(1).toLowerCase(java.util.Locale.ROOT);
                    boolean soft = n.startsWith("c2.android.") || n.startsWith("omx.google.");
                    if (soft) continue;
                    if (n.contains("avc") || n.contains("h264")) avcHw = true;
                    if (n.contains("hevc") || n.contains("h265")) hevcHw = true;
                }
            }
            found = avcHw ? "h264" : hevcHw && phoneDecodes("video/hevc") ? "h265" : "";
            Diag.log("live", "TV encoders: h264 hw " + avcHw + ", h265 hw " + hevcHw + " -> " + (found.isEmpty() ? "h264 small" : found));
        } catch (Exception e) { return null; }                       // ask again next time
        p.edit().putString(key, found).apply();
        return found.isEmpty() ? null : found;
    }

    /** The width the TV's mouse pointer moves in: its display's physical pixels (`wm size`), not
     *  the UI's 1920 — on a 4K box one HID count is half a UI pixel. Asked once per TV. */
    private int pointerWidth(String tv) {
        android.content.SharedPreferences p = getSharedPreferences("fling", MODE_PRIVATE);
        String key = "live_pw:" + tv;
        int known = p.getInt(key, 0);
        if (known > 0) return known;
        try {
            String out = new Adb(this).shell(tv, "wm size");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Physical size: (\\d+)x(\\d+)").matcher(out);
            if (m.find()) {
                int w = Math.max(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));   // a TV is landscape
                if (w >= 640 && w <= 8192) {
                    p.edit().putInt(key, w).apply();
                    Diag.log("live", "TV pointer moves in " + w + " px across");
                    return w;
                }
            }
        } catch (Exception ignored) {}
        return 1920;
    }

    private volatile int pointerW = 1920;

    private void rescaleMouse() {
        if (frame == null || mouse == null) return;
        float wDp = frame.getWidth() / getResources().getDisplayMetrics().density;
        if (wDp > 50) mouse.scale = pointerW / wDp;
    }

    private static boolean phoneDecodes(String mime) {
        try {
            for (android.media.MediaCodecInfo ci : new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).getCodecInfos())
                if (!ci.isEncoder()) for (String t : ci.getSupportedTypes()) if (t.equalsIgnoreCase(mime)) return true;
        } catch (Exception ignored) {}
        return false;
    }

    private void started(Scrcpy.Session s, boolean ts) {
        session = s;
        tvKb = new TvKeyboard(this, s, host, port);                            // Fling's keyboard on the TV, once the phone types
        tvKb.fallback = t -> h.post(() -> { sent = ""; fieldChangedDirect(t); });
        tailscale = ts;
        retries = 0;
        lastError = null;
        connectedAt = System.currentTimeMillis();
        lastStalls = 0;
        slowSeconds = 0;
        stallTimes.clear();
        if (mouseOn) plugMouse(s);                                 // a new server: plug the mouse in again
        Scrcpy.Header hd = s.header();
        frame.setAspect(hd.width, hd.height);
        dec = new VideoDecoder(s.video(), s.mime(), hd.width, hd.height,
                video.getHolder().getSurface(), new Events(gen, s));
        dec.start();
        status.setVisibility(View.GONE);
        handle.setVisibility(portrait ? View.GONE : View.VISIBLE);   // upright the keys are always under the video
        if (!portrait) showOverlay();                              // sideways: the keys shown from the start
        chipRow.setVisibility(View.VISIBLE);
        badge.setVisibility(ts ? View.VISIBLE : View.GONE);
        updateChip(null);
        h.removeCallbacks(tick);
        h.postDelayed(tick, 1000);
        firstHint();
    }

    private void failed(Exception e, boolean auto) {
        disconnect();
        {   // a TV whose H.265 encoder refused: small H.264 for it from now on
            android.content.SharedPreferences p = getSharedPreferences("fling", MODE_PRIVATE);
            if ("h265".equals(p.getString("live_hw:" + host, null))) {
                p.edit().putString("live_hw:" + host, "").apply();
                Diag.log("live", "h265 failed: " + e.getMessage());
            }
        }
        lastError = e instanceof VideoDecoder.CodecError
                ? L.t("Телефон не может показать видео с этого ТВ.") : Scrcpy.message(e);
        if (auto && !(e instanceof VideoDecoder.CodecError)) scheduleReconnect(false);
        else showError(lastError);
    }

    /** Closes the session and stops the decoder; the Surface is free when this returns. */
    private void disconnect() {
        gen++;
        h.removeCallbacks(reconnect);
        h.removeCallbacks(tick);
        VideoDecoder d = dec;
        Scrcpy.Session s = session;
        dec = null;
        session = null;
        TvKeyboard k = tvKb;
        tvKb = null;
        if (k != null) k.close();                                  // the TV's own keyboard again
        if (mouse != null) mouse.reset();                          // the mouse goes with the server
        if (s != null) closeQuietly(s);   // unblocks the decoder's read
        if (d != null) d.stop();
        releaseKey();
    }

    private static void closeQuietly(Scrcpy.Session s) {
        Thread t = new Thread(() -> { try { s.close(); } catch (Exception ignored) {} }, "live-close");
        t.setDaemon(true);
        t.start();
    }

    private final Runnable reconnect = () -> connect(true);

    /** Lost the stream: try again with backoff (1, 2, 4, 8 s …), then show the error. */
    private void scheduleReconnect(boolean soon) {
        disconnect();
        if (!resumed) return;
        if (retries >= MAX_RETRIES) {
            showError(lastError != null ? lastError : L.t("Видео с ТВ прервалось."));
            return;
        }
        long delay = soon ? 500 : Math.min(8000, 1000L << retries);
        retries++;
        showProgress(L.t("Переподключение…"));
        h.postDelayed(reconnect, delay);
    }

    /** Decoder events, bound to one connection: events of an older one are ignored. */
    private final class Events implements VideoDecoder.Listener {
        private final int g;
        private final Scrcpy.Session s;

        Events(int g, Scrcpy.Session s) { this.g = g; this.s = s; }

        @Override public void onSize(int w, int hh) { h.post(() -> { if (g == gen) frame.setAspect(w, hh); }); }

        @Override public void onEnded(Exception cause) {
            h.post(() -> {
                if (g != gen) return;
                if (cause instanceof VideoDecoder.CodecError) failed(cause, false);
                else { lastError = L.t("Видео с ТВ прервалось."); scheduleReconnect(false); }
            });
        }

        @Override public void onKeyFrameNeeded() {
            long now = System.currentTimeMillis();
            if (now - lastReset < 1000) return;
            lastReset = now;
            ctl.execute(() -> { try { s.resetVideo(); } catch (Exception ignored) {} });
        }
    }

    // ------------------------------------------------------------ network changes

    private void registerNetwork() {
        if (cm == null || netCb != null) return;
        netKnown = false;
        currentNet = null;
        netCb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { h.post(() -> netAvailable(n)); }
            @Override public void onLost(Network n) { h.post(() -> { if (n.equals(currentNet)) currentNet = null; }); }
        };
        try { cm.registerDefaultNetworkCallback(netCb); } catch (Exception e) { netCb = null; }
    }

    private void unregisterNetwork() {
        if (cm != null && netCb != null) try { cm.unregisterNetworkCallback(netCb); } catch (Exception ignored) {}
        netCb = null;
    }

    /** The first callback only reports the network we started on; a different one later
     *  (Wi‑Fi ↔ mobile, Tailscale up) means the old sockets are dead or on the wrong path. */
    private void netAvailable(Network n) {
        Network prev = currentNet;
        currentNet = n;
        if (!netKnown) { netKnown = true; return; }
        if (!resumed || n.equals(prev)) return;
        retries = 0;
        scheduleReconnect(true);
    }

    // ------------------------------------------------------------ statistics, adaptive quality

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            VideoDecoder d = dec;
            if (d == null) return;
            VideoDecoder.Stats st = d.sample();
            updateChip(st);
            if (adapt(st)) return;
            h.postDelayed(this, 1000);
        }
    };

    /** Repeated stalls, or a decoder that can't keep up with what arrives: one step lower
     *  (Scrcpy.Options.lower: bitrate first, then size), at most MAX_LOWER times. */
    private boolean adapt(VideoDecoder.Stats st) {
        long now = System.currentTimeMillis();
        int fresh = st.stalls - lastStalls;
        lastStalls = st.stalls;
        if (now - connectedAt < SETTLE_MS) return false;   // the first key frame and warm-up lag
        for (int i = 0; i < fresh; i++) stallTimes.addLast(now);
        if (st.inFps >= 20 && st.fps < st.inFps * 0.6f) {
            if (++slowSeconds >= 4) { stallTimes.addLast(now); slowSeconds = 0; }
        } else slowSeconds = 0;
        while (!stallTimes.isEmpty() && now - stallTimes.peekFirst() > STALL_WINDOW_MS) stallTimes.removeFirst();
        if (stallTimes.size() < STALLS_TO_LOWER || lower >= MAX_LOWER) return false;
        lower++;
        retries = 0;
        disconnect();
        showProgress(L.t("Снижаю качество…"));
        h.postDelayed(reconnect, 300);
        return true;
    }

    private void updateChip(VideoDecoder.Stats st) {
        Scrcpy.Session s = session;
        int rtt = s != null ? s.rttMillis() : -1;
        StringBuilder b = new StringBuilder("●  ");
        b.append(rtt >= 0 ? L.f("пинг %d мс", rtt) : L.t("пинг —"));          // the network round trip, not the video's latency
        if (st != null && st.width > 0) b.append(" · ").append(Math.min(st.width, st.height)).append('p');
        if (st != null) b.append(" · ").append(Math.round(st.fps)).append(" fps");
        for (int i = 0; i < lower; i++) b.append(i == 0 ? " · ↓" : "↓");
        int c = rtt < 0 ? 0x99FFFFFF : rtt < 60 ? GREEN : rtt < 150 ? ORANGE : RED;
        SpannableString sp = new SpannableString(b);
        sp.setSpan(new ForegroundColorSpan(c), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        chip.setText(sp);
    }

    // ------------------------------------------------------------ status line

    private void showProgress(String text) {
        status.setVisibility(View.VISIBLE);
        spinner.setVisibility(View.VISIBLE);
        retry.setVisibility(View.GONE);
        statusText.setText(text);
        chipRow.setVisibility(View.GONE);
    }

    private void showError(String text) {
        Diag.log("live", "error: " + text);
        status.setVisibility(View.VISIBLE);
        spinner.setVisibility(View.GONE);
        retry.setVisibility(View.VISIBLE);
        statusText.setText(text);
        chipRow.setVisibility(View.GONE);
        hideOverlay.run();
    }

    private void firstHint() {
        SharedPreferences p = getSharedPreferences("fling", Context.MODE_PRIVATE);
        if (p.getBoolean("live_hint", false)) return;
        p.edit().putBoolean("live_hint", true).apply();
        hint.setVisibility(View.VISIBLE);
        hint.setAlpha(1f);
        showOverlay();
        h.postDelayed(() -> hint.animate().alpha(0f).setDuration(400)
                .withEndAction(() -> hint.setVisibility(View.GONE)).start(), 5000);
    }

    /** The first time the mouse goes on: how it works and where its settings are. */
    private void mouseHint() {
        SharedPreferences p = getSharedPreferences("fling", Context.MODE_PRIVATE);
        if (p.getBoolean("live_mouse_hint", false)) return;
        p.edit().putBoolean("live_mouse_hint", true).apply();
        hint.setText(L.t("Мышь: касание — щелчок, два пальца — прокрутка. Удерживайте значок мыши — скорость."));
        hint.setVisibility(View.VISIBLE);
        hint.setAlpha(1f);
        h.postDelayed(() -> hint.animate().alpha(0f).setDuration(400)
                .withEndAction(() -> hint.setVisibility(View.GONE)).start(), 6000);
    }

    // ------------------------------------------------------------ keys

    private void sendKey(int action, int code, int repeat) {
        Scrcpy.Session s = session;
        if (s == null) return;
        ctl.execute(() -> { try { s.key(action, code, repeat, 0); } catch (Exception ignored) {} });
    }

    private void press(int code) {
        sendKey(ScrcpyProto.KEY_DOWN, code, 0);
        sendKey(ScrcpyProto.KEY_UP, code, 0);
    }

    private void sendText(String t) {
        Scrcpy.Session s = session;
        if (s == null || t.isEmpty()) return;
        ctl.execute(() -> {
            try {   // in pieces: one message carries at most ScrcpyProto.TEXT_MAX bytes
                for (int i = 0; i < t.length(); ) {
                    int end = Math.min(t.length(), i + 90);
                    if (end < t.length() && Character.isHighSurrogate(t.charAt(end - 1))) end--;
                    s.text(t.substring(i, end));
                    i = end;
                }
            } catch (Exception ignored) {}
        });
    }

    /** One key held down with auto-repeat (a swipe that stays on the glass, a held arrow button). */
    private int heldKey = -1, heldRepeat;
    private final Runnable repeatKey = new Runnable() {
        @Override public void run() {
            if (heldKey < 0) return;
            sendKey(ScrcpyProto.KEY_DOWN, heldKey, ++heldRepeat);
            h.postDelayed(this, REPEAT_EVERY_MS);
        }
    };

    private void holdKey(int code) {
        releaseKey();
        heldKey = code;
        heldRepeat = 0;
        sendKey(ScrcpyProto.KEY_DOWN, code, 0);
        h.postDelayed(repeatKey, REPEAT_FIRST_MS);
    }

    private void releaseKey() {
        h.removeCallbacks(repeatKey);
        if (heldKey >= 0) sendKey(ScrcpyProto.KEY_UP, heldKey, 0);
        heldKey = -1;
    }

    /** The phone's volume keys change the TV volume while LIVE is open. */
    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            sendKey(ScrcpyProto.KEY_DOWN, code, e.getRepeatCount());
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            sendKey(ScrcpyProto.KEY_UP, code, 0);
            return true;
        }
        return super.onKeyUp(code, e);
    }

    // ------------------------------------------------------------ gestures on the video

    private float downX, downY;
    private long downAt;
    private boolean longDone, multi;
    private int swipeKey = -1;

    private final Runnable longPress = () -> {
        longDone = true;
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        press(KeyEvent.KEYCODE_BACK);
    };

    private boolean onVideoTouch(MotionEvent e) {
        if (session == null) return true;
        if (portrait && e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getY() > frame.getBottom()) return false;
        if (mouseOn) return mouse.onTouch(e);                      // a touchpad, not the TV keys
        int slop = ui.dp(28);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); downAt = e.getEventTime();
                longDone = false; multi = false; swipeKey = -1;
                h.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                bumpOverlay();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:   // two fingers: not a gesture of ours
                multi = true;
                h.removeCallbacks(longPress);
                if (swipeKey >= 0) { releaseKey(); swipeKey = -1; }
                break;
            case MotionEvent.ACTION_MOVE: {
                if (multi || longDone || swipeKey >= 0) break;
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (Math.hypot(dx, dy) < slop) break;
                h.removeCallbacks(longPress);
                swipeKey = Math.abs(dx) > Math.abs(dy)
                        ? (dx > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT)
                        : (dy > 0 ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP);
                root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                holdKey(swipeKey);
                break;
            }
            case MotionEvent.ACTION_UP:
                h.removeCallbacks(longPress);
                if (swipeKey >= 0) { releaseKey(); swipeKey = -1; }
                else if (!longDone && !multi && e.getEventTime() - downAt < ViewConfiguration.getLongPressTimeout()) {
                    root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    press(KeyEvent.KEYCODE_DPAD_CENTER);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                h.removeCallbacks(longPress);
                if (swipeKey >= 0) { releaseKey(); swipeKey = -1; }
                break;
        }
        return true;
    }

    // ------------------------------------------------------------ mouse

    /** Long press on the mouse key: speed (0.5–2.5×) and Fling's own acceleration, saved. */
    private void mouseSettings() {
        final android.content.SharedPreferences p = getSharedPreferences("fling", MODE_PRIVATE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        final TextView speedName = ui.text("", 14, ui.fg, false);
        col.addView(speedName);
        final Ui.Slider sp = ui.new Slider();
        sp.set(Math.round((mouse.speed - 0.5f) / 2f * 100));
        Runnable say = () -> speedName.setText(L.f("Скорость курсора: %s×", String.format(java.util.Locale.ROOT, "%.1f", 0.5f + sp.value * 2f / 100)));
        say.run();
        sp.listener = (v, user) -> {
            mouse.speed = 0.5f + v * 2f / 100;
            p.edit().putFloat("live_mouse_speed", mouse.speed).apply();
            say.run();
        };
        col.addView(sp, new LinearLayout.LayoutParams(-1, ui.dp(40)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(ui.text(L.t("Ускорение"), 14, ui.fg, false));
        names.addView(ui.text(L.t("Быстрый жест уводит курсор дальше, медленный — точно."), 12, ui.fgA(0.55f), false));
        row.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
        final Ui.M3Switch acc = ui.new M3Switch(mouse.accel);
        acc.onChange = () -> { mouse.accel = acc.on; p.edit().putBoolean("live_mouse_accel", acc.on).apply(); };
        row.addView(acc, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = ui.dp(14);
        col.addView(row, rl);
        ui.ask(this, L.t("Мышь"), L.t("Медленное движение пальца ведёт курсор вслед за ним по картинке."), col,
                new String[]{L.t("Сбросить"), L.t("Готово")}, new Runnable[]{() -> {
                    mouse.speed = 1.3f; mouse.accel = true;
                    p.edit().remove("live_mouse_speed").remove("live_mouse_accel").apply();
                }, null});
    }

    private void toggleMouse() {
        mouseOn = !mouseOn;
        styleMouseKey();
        if (mouseOn) mouseHint();
        Scrcpy.Session s = session;
        if (s == null) return;
        if (mouseOn) plugMouse(s);
        else {
            mouse.reset();
            control(s, ScrcpyProto.uhidInput(MouseGestures.UHID_ID, MouseGestures.released()));   // nothing stays held
            control(s, ScrcpyProto.uhidDestroy(MouseGestures.UHID_ID));
        }
    }

    private void plugMouse(Scrcpy.Session s) {
        control(s, ScrcpyProto.uhidCreate(MouseGestures.UHID_ID, 0, 0, "Fling Mouse", ScrcpyProto.HID_MOUSE));
        control(s, ScrcpyProto.uhidInput(MouseGestures.UHID_ID, MouseGestures.released()));
    }

    private void sendMouse(byte[] report) {
        Scrcpy.Session s = session;
        if (s != null) control(s, ScrcpyProto.uhidInput(MouseGestures.UHID_ID, report));
    }

    private void control(Scrcpy.Session s, byte[] msg) {
        ctl.execute(() -> { try { s.control(msg); } catch (Exception ignored) {} });
    }

    /** The mouse key stays lit while mouse mode is on. */
    private void styleMouseKey() {
        mouseKey.setBackground(mouseOn ? new RippleDrawable(ColorStateList.valueOf(ui.accA(0.55f)), circle(ui.accent), circle(WHITE))
                : keyBg(false));
        mouseKey.setImageTintList(ColorStateList.valueOf(mouseOn ? ui.onAccent : ui.onTonal));
        mouseKey.setSelected(mouseOn);
        root.setContentDescription(mouseOn ? L.t("Мышь")
                : L.t("Касание — OK, свайп — стрелки, удержание — «Назад»"));
    }

    // ------------------------------------------------------------ overlay

    private final Runnable hideOverlay = () -> {
        if (overlay.getVisibility() != View.VISIBLE) return;
        overlay.animate().alpha(0f).setDuration(200).withEndAction(() -> overlay.setVisibility(View.GONE)).start();
        chipRow.animate().alpha(0.55f).setDuration(200).start();
    };

    private void showOverlay() {
        overlay.animate().cancel();
        if (overlay.getVisibility() != View.VISIBLE) { overlay.setAlpha(0f); overlay.setVisibility(View.VISIBLE); }
        overlay.animate().alpha(1f).setDuration(150).start();
        chipRow.animate().alpha(1f).setDuration(150).start();
        bumpOverlay();
    }

    /** Restarts the 3 s auto-hide while the overlay is up. */
    private void bumpOverlay() {
        h.removeCallbacks(hideOverlay);                       // it stays until the remote button hides it
    }

    private void toggleOverlay() {
        if (overlay.getVisibility() == View.VISIBLE && overlay.getAlpha() > 0.5f) {
            h.removeCallbacks(hideOverlay);
            hideOverlay.run();
        } else showOverlay();
    }

    // ------------------------------------------------------------ keyboard (phone IME → TV text)

    private String sent = "";
    private boolean muteWatcher;

    private volatile TvKeyboard tvKb;

    /** Enter: the field's own action through Fling's keyboard, else the Enter key. */
    private void enterKey() {
        TvKeyboard k = tvKb;
        if (k != null && k.ready()) k.enter(); else press(KeyEvent.KEYCODE_ENTER);
    }
    /** Text goes through the Android TV Remote protocol when the phone is paired with this TV:
     *  scrcpy's text injection maps characters to key events and drops what the TV's key map
     *  lacks (Cyrillic, emoji). Created on first use, closed in onDestroy. */
    private Atv atv;

    private Atv pairedRemote() {
        if (atv == null) atv = new Atv(this, new Atv.Listener() {   // events of the remote are not shown here
            @Override public void onPower(Boolean on) {}
            @Override public void onApp(String pkg) {}
            @Override public void onPairing(String state, String message) {}
            @Override public void onError(String message) {}
            @Override public void onVoice(boolean on) {}
        });
        return atv.paired(host) ? atv : null;
    }

    private void showKeyboard() {
        clearField();
        if (tvKb != null) tvKb.activate();
        kb.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(kb, 0);
        h.removeCallbacks(hideOverlay);
        hideOverlay.run();
    }

    private void hideKeyboard() {
        if (kb == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(kb.getWindowToken(), 0);
        kb.clearFocus();
    }

    private void clearField() {
        muteWatcher = true;
        kb.setText("");
        muteWatcher = false;
        sent = "";
    }

    /** Paired remote: the whole field as typed. Otherwise (scrcpy fallback, ASCII only in practice)
     *  what the IME changed since last time, as TV keys: Del for each removed character, then the
     *  new text. Works with composing keyboards (Gboard rewrites the word as you type). */
    private void fieldChanged(String now) {
        TvKeyboard k = tvKb;
        if (k != null && k.usable()) {
            k.set(now);                                            // Fling's keyboard: the whole field, any language
            sent = now;
            return;
        }
        fieldChangedDirect(now);
    }

    /** Without Fling's keyboard on the TV: the paired remote, else scrcpy's keys. */
    private void fieldChangedDirect(String now) {
        Atv remote = pairedRemote();
        // Latin, digits, signs: as keys over LIVE's own channel (the remote's "set the field" ends up
        // appending on some TVs: "abc" became "aababc"); other alphabets need the remote
        boolean plain = now.matches("[ -~]*") && sent.matches("[ -~]*");
        if (remote != null && !plain) {   // sets the TV's focused field to exactly this text
            remote.textLive(host, now);
            sent = now;
            return;
        }
        int p = 0, max = Math.min(now.length(), sent.length());
        while (p < max && now.charAt(p) == sent.charAt(p)) p++;
        if (p > 0 && Character.isHighSurrogate(now.charAt(p - 1))) p--;
        int del = sent.codePointCount(p, sent.length());
        for (int i = 0; i < del; i++) press(KeyEvent.KEYCODE_DEL);
        sendText(now.substring(p));
        sent = now;
    }

    // ------------------------------------------------------------ views

    private View build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnTouchListener((v, e) -> onVideoTouch(e));
        root.setContentDescription(L.t("Касание — OK, свайп — стрелки, удержание — «Назад»"));

        frame = new AspectFrame(this);
        video = new SurfaceView(this);
        video.getHolder().addCallback(this);
        frame.addView(video, new FrameLayout.LayoutParams(-1, -1));
        root.addView(frame, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // hidden field that receives the phone keyboard
        kb = new EditText(this);
        kb.setAlpha(0f);
        kb.setBackground(null);
        kb.setCursorVisible(false);
        kb.setSingleLine(true);
        kb.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        kb.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        kb.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { if (!muteWatcher) fieldChanged(s.toString()); }
        });
        kb.setOnEditorActionListener((v, id, ev) -> {
            enterKey();
            clearField();
            hideKeyboard();
            return true;
        });
        kb.setOnKeyListener((v, code, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DEL && kb.length() == 0) { press(KeyEvent.KEYCODE_DEL); return true; }
            if (code == KeyEvent.KEYCODE_ENTER) { enterKey(); clearField(); return true; }
            return false;
        });
        root.addView(kb, new FrameLayout.LayoutParams(1, 1, Gravity.TOP | Gravity.START));

        // mini remote (non-clickable containers: touches between buttons reach the video)
        overlay = new FrameLayout(this);
        overlay.setVisibility(View.GONE);
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout left = leftKeys = panel(true);
        left.addView(button("back", 0, L.t("Назад"), v -> press(KeyEvent.KEYCODE_BACK)));
        left.addView(button("home", 0, L.t("Домой"), v -> press(KeyEvent.KEYCODE_HOME)));
        dpadView = dpad();

        LinearLayout bottom = bottomKeys = panel(false);
        bottom.addView(holdButton("spk_minus", 0, L.t("Тише"), KeyEvent.KEYCODE_VOLUME_DOWN));
        bottom.addView(button(null, R.drawable.ic_live_playpause, L.t("Пауза / воспроизведение"),
                v -> press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)));
        bottom.addView(holdButton("spk_plus", 0, L.t("Громче"), KeyEvent.KEYCODE_VOLUME_UP));
        bottom.addView(button(null, R.drawable.ic_live_keyboard, L.t("Клавиатура"), v -> showKeyboard()));
        mouseKey = button(null, R.drawable.ic_live_mouse, L.t("Мышь"), v -> toggleMouse());
        mouseKey.setOnLongClickListener(v -> { mouseSettings(); return true; });   // speed, acceleration
        bottom.addView(mouseKey);
        mouse = new MouseGestures(root, this::sendMouse);
        android.content.SharedPreferences mp = getSharedPreferences("fling", MODE_PRIVATE);
        mouse.speed = mp.getFloat("live_mouse_speed", 1.3f);
        mouse.accel = mp.getBoolean("live_mouse_accel", true);
        // a slow finger moves the pointer as far as it moves over the picture (the TV: 1920 logical px)
        frame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float wDp = (r - l) / getResources().getDisplayMetrics().density;
            if (wDp > 50 && Math.abs(mouse.scale - pointerW / wDp) > 0.01f) {
                mouse.scale = pointerW / wDp;
                Diag.log("live", "mouse: picture " + Math.round(wDp) + " dp wide, " + mouse.scale + " counts per dp");
            }
        });
        // upright: the keys live in a column under the video (filled by arrange())
        below = new LinearLayout(this);
        below.setOrientation(LinearLayout.VERTICAL);
        below.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(below, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // chip: latency · size · fps, and the Tailscale badge
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setVisibility(View.GONE);
        badge = pill("Tailscale");
        badge.setVisibility(View.GONE);
        chipRow.addView(badge);
        chip = pill("");
        LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(-2, -2);
        lpc.leftMargin = ui.dp(6);
        chipRow.addView(chip, lpc);
        FrameLayout.LayoutParams lpChip = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        lpChip.topMargin = ui.dp(12);
        lpChip.rightMargin = ui.dp(12);
        root.addView(chipRow, lpChip);

        // close: always in the top corner, away from the other keys
        View close = button(null, R.drawable.ic_n_close, L.t("Закрыть"), v -> finish());
        close.setBackground(circle(ui.tonal));
        FrameLayout.LayoutParams lpX = new FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.TOP | Gravity.START);
        lpX.leftMargin = ui.dp(14);
        lpX.topMargin = ui.dp(12);
        root.addView(close, lpX);

        // the handle that opens the mini remote
        handle = button(null, R.drawable.ic_live_remote, L.t("Пульт"), v -> toggleOverlay());
        handle.setBackground(circle(ui.tonal));
        handle.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpH = new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.BOTTOM | Gravity.END);
        lpH.rightMargin = ui.dp(14);
        lpH.bottomMargin = ui.dp(14);
        root.addView(handle, lpH);

        // first-start hint
        hint = pill(L.t("Касание — OK, свайп — стрелки, удержание — «Назад»"));
        hint.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpHint = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lpHint.topMargin = ui.dp(52);
        root.addView(hint, lpHint);

        // progress / error: icon + one short line (+ Retry)
        status = new LinearLayout(this);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setGravity(Gravity.CENTER_HORIZONTAL);
        status.setBackground(rounded(PANEL, 18));
        status.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14));
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        spinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(WHITE));
        line.addView(spinner, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        statusText = ui.text("", 14, WHITE, false);
        statusText.setMaxWidth(ui.dp(420));
        statusText.setMaxLines(3);
        LinearLayout.LayoutParams lpt = new LinearLayout.LayoutParams(-2, -2);
        lpt.leftMargin = ui.dp(10);
        line.addView(statusText, lpt);
        status.addView(line);
        retry = ui.text(L.t("Повторить"), 15, WHITE, true);
        retry.setGravity(Gravity.CENTER);
        retry.setMinHeight(ui.dp(44));
        retry.setPadding(ui.dp(22), 0, ui.dp(22), 0);
        retry.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), rounded(ui.accent, 22), rounded(WHITE, 22)));
        retry.setVisibility(View.GONE);
        retry.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            retries = 0;
            connect(false);
        });
        LinearLayout.LayoutParams lpr = new LinearLayout.LayoutParams(-2, -2);
        lpr.topMargin = ui.dp(12);
        status.addView(retry, lpr);
        status.setClickable(true);   // touches on the card are not video gestures
        root.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        return root;
    }

    private FrameLayout.LayoutParams dpadLp() {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ui.dp(168), ui.dp(168), Gravity.END | Gravity.CENTER_VERTICAL);
        p.rightMargin = ui.dp(40);                                   // clear of the rounded corner / gesture edge
        return p;
    }

    /** Arrows around OK on a dark disc; the arrows repeat while held. */
    private View dpad() {
        FrameLayout d = new FrameLayout(this);
        d.setBackground(circle(PANEL));
        int s = ui.dp(52);
        d.addView(holdButton("up", 0, L.t("Вверх"), KeyEvent.KEYCODE_DPAD_UP), new FrameLayout.LayoutParams(s, s, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        d.addView(holdButton("down", 0, L.t("Вниз"), KeyEvent.KEYCODE_DPAD_DOWN), new FrameLayout.LayoutParams(s, s, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        d.addView(holdButton("left", 0, L.t("Влево"), KeyEvent.KEYCODE_DPAD_LEFT), new FrameLayout.LayoutParams(s, s, Gravity.START | Gravity.CENTER_VERTICAL));
        d.addView(holdButton("right", 0, L.t("Вправо"), KeyEvent.KEYCODE_DPAD_RIGHT), new FrameLayout.LayoutParams(s, s, Gravity.END | Gravity.CENTER_VERTICAL));
        ImageView ok = button(null, 0, "OK", v -> press(KeyEvent.KEYCODE_DPAD_CENTER));
        ok.setImageDrawable(new android.graphics.drawable.BitmapDrawable(getResources(), okLabel()));
        ok.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        ok.setBackground(keyBg(true));
        d.addView(ok, new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
        return d;
    }

    private LinearLayout panel(boolean vertical) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        p.setGravity(Gravity.CENTER);
        p.setBackground(rounded(PANEL, 26));
        p.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6));
        return p;
    }

    /** A 48 dp icon button: a Ui glyph by name, or a drawable resource. */
    private ImageView button(String glyph, int res, String desc, View.OnClickListener on) {
        ImageView b = new ImageView(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        blp.setMargins(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));        // discs apart: they ran into one strip
        b.setLayoutParams(blp);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = ui.dp(12);
        b.setPadding(pad, pad, pad, pad);
        if (glyph != null) {                                        // the remote's own glyphs and weights
            boolean bold = glyph.equals("up") || glyph.equals("down") || glyph.equals("left") || glyph.equals("right") || glyph.equals("back");
            b.setImageDrawable(new Ui.Glyph(glyph, ui.onTonal, bold ? 2.0f : 1.3f));
        } else if (res != 0) {
            b.setImageResource(res);
            b.setImageTintList(ColorStateList.valueOf(ui.onTonal));
        }
        b.setContentDescription(desc);
        b.setBackground(keyBg(false));
        b.setClickable(true);
        b.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            bumpOverlay();
            on.onClick(v);
        });
        return b;
    }

    /** A button that holds its TV key while pressed (auto-repeat), like a real remote. */
    private ImageView holdButton(String glyph, int res, String desc, int code) {
        ImageView b = button(glyph, res, desc, v -> {});
        b.setOnClickListener(v -> press(code));   // accessibility (TalkBack double tap) and keyboards
        b.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    h.removeCallbacks(hideOverlay);
                    holdKey(code);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    releaseKey();
                    bumpOverlay();
                    return true;
            }
            return true;
        });
        return b;
    }

    /** A key's disc in the remote's colours; the accent shows while it is held. */
    private Drawable keyBg(boolean accented) {
        return new RippleDrawable(ColorStateList.valueOf(ui.accA(0.55f)), circle(accented ? ui.primC : ui.tonal), circle(WHITE));
    }

    /** "OK" drawn in the accent's text colour (as on the remote). */
    private android.graphics.Bitmap okLabel() {
        int s = ui.dp(32);
        android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(bm);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(ui.onPrimC);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        p.setTextSize(s * 0.5f);
        android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText("OK", s / 2f, s / 2f - (fm.ascent + fm.descent) / 2, p);
        return bm;
    }

    /** One tap: sideways if upright, upright if sideways (then it stays so). */
    private void rotate() {
        setRequestedOrientation(portrait ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    private TextView pill(String s) {
        TextView t = ui.text(s, 12, WHITE, true);
        t.setBackground(rounded(PANEL, 14));
        t.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    private GradientDrawable rounded(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(ui.dp(r));
        return g;
    }

    private static Drawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** Keeps the TV's aspect ratio inside whatever space it gets; black bars around it. */
    static final class AspectFrame extends FrameLayout {
        private int vw = 16, vh = 9;

        AspectFrame(Context c) { super(c); }

        void setAspect(int w, int h) {
            if (w <= 0 || h <= 0 || (w == vw && h == vh)) return;
            vw = w;
            vh = h;
            requestLayout();
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int W = MeasureSpec.getSize(wSpec), H = MeasureSpec.getSize(hSpec);
            int w = W, hh = (int) ((long) W * vh / vw);
            if (hh > H) { hh = H; w = (int) ((long) H * vw / vh); }
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY));
        }
    }
}
