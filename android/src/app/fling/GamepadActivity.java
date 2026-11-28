// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The phone as a gamepad for games on the TV. Over ADB, scrcpy-server runs on the TV with
 *  control only (no video, no audio: the TV captures and encodes nothing) and plugs in a wired
 *  gamepad through /dev/uhid; GamepadView's reports go to it. Leaving the screen unplugs it. */
public class GamepadActivity extends Activity {
    private static final int PAD_ID = 1;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gamepad");
        t.setDaemon(true);
        return t;
    });
    private volatile Scrcpy.Session session;
    private String host;
    private int port;
    private int gen;
    private TextView status;
    private GamepadView pad;

    @Override protected void onCreate(Bundle b) {
        L.init(this);
        super.onCreate(b);
        host = getIntent().getStringExtra("host");
        port = getIntent().getIntExtra("port", 5555);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        Ui ui = new Ui(this);
        root.setBackgroundColor(ui.page);
        pad = new GamepadView(this, ui, new GamepadView.Listener() {
            @Override public void report(byte[] r) { send(ScrcpyProto.uhidInput(PAD_ID, r)); }
            @Override public void close() { finish(); }
            @Override public void haptic(boolean hold) { buzz(hold ? 45 : 18, hold ? 255 : 150); }
        });
        root.addView(pad, new FrameLayout.LayoutParams(-1, -1));
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        status.setPadding(48, 24, 48, 24);
        status.setBackgroundColor(0xCC000000);
        status.setOnClickListener(v -> connect());
        root.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        immersive();
    }

    @Override protected void onResume() { super.onResume(); immersive(); connect(); }

    @Override protected void onPause() { disconnect(); super.onPause(); }

    @Override protected void onDestroy() { disconnect(); io.shutdown(); super.onDestroy(); }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    /** Starts the control-only server and plugs the gamepad into the TV. */
    private void connect() {
        if (session != null || host == null) return;
        final int g = ++gen;
        status.setText(L.t("Подключаю геймпад…"));
        status.setVisibility(View.VISIBLE);
        io.execute(() -> {
            Scrcpy.Session s = null;
            String err = null;
            try {
                Scrcpy.Options o = new Scrcpy.Options();
                o.video = false;
                s = Scrcpy.open(this, host, port, o);
                s.control(ScrcpyProto.uhidCreate(PAD_ID, 0x045E, 0x028E, "Fling Gamepad", ScrcpyProto.HID_GAMEPAD));
                s.control(ScrcpyProto.uhidInput(PAD_ID, GamepadView.neutral()));
            } catch (Exception e) {
                err = Scrcpy.message(e);
                if (s != null) s.close();
                s = null;
            }
            final Scrcpy.Session ok = s;
            final String why = err;
            h.post(() -> {
                if (g != gen || isFinishing()) { if (ok != null) closeQuietly(ok); return; }
                if (ok == null) {
                    status.setText(why + "\n\n" + L.t("Ещё раз"));
                    return;
                }
                session = ok;
                status.setVisibility(View.GONE);
            });
        });
    }

    private void disconnect() {
        gen++;
        Scrcpy.Session s = session;
        session = null;
        if (s == null) return;
        io.execute(() -> {
            try {
                s.control(ScrcpyProto.uhidInput(PAD_ID, GamepadView.neutral()));   // nothing stays held
                s.control(ScrcpyProto.uhidDestroy(PAD_ID));
            } catch (Exception ignored) {}
            s.close();                                              // the server exits; the pad is gone
        });
    }

    private android.os.Vibrator vibrator;

    /** A short buzz (Settings → "Vibration" turns it off). */
    private void buzz(long ms, int amplitude) {
        if (!getSharedPreferences("fling", MODE_PRIVATE).getBoolean("haptics", true)) return;
        if (vibrator == null) {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                android.os.VibratorManager vm = getSystemService(android.os.VibratorManager.class);
                vibrator = vm == null ? null : vm.getDefaultVibrator();
            } else vibrator = getSystemService(android.os.Vibrator.class);
        }
        if (vibrator == null || !vibrator.hasVibrator()) return;
        vibrator.vibrate(android.os.VibrationEffect.createOneShot(ms,
                vibrator.hasAmplitudeControl() ? amplitude : android.os.VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private void send(byte[] msg) {
        Scrcpy.Session s = session;
        if (s == null) return;
        io.execute(() -> {
            try { s.control(msg); }
            catch (Exception e) { h.post(() -> { if (session == s) { session = null; closeQuietly(s); connect(); } }); }
        });
    }

    private static void closeQuietly(Scrcpy.Session s) {
        Thread t = new Thread(() -> { try { s.close(); } catch (Exception ignored) {} }, "gamepad-close");
        t.setDaemon(true);
        t.start();
    }
}
