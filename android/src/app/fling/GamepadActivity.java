// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/** The phone as a gamepad for games on the TV. Over ADB, scrcpy-server runs on the TV with
 *  control only (no video, no audio: the TV captures and encodes nothing) and plugs in a wired
 *  gamepad through /dev/uhid; GamepadView's reports go to it. Leaving the screen unplugs it. */
public class GamepadActivity extends Activity {
    private static final int PAD_ID = 1;

    private ControlSession cs;
    private boolean held;
    private String host;
    private int port;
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
            @Override public void settings() { startActivity(new android.content.Intent(GamepadActivity.this, SettingsActivity.class)); }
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

    @Override protected void onDestroy() { disconnect(); if (cs != null) cs.unlisten(csl); super.onDestroy(); }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    /** Plugs the gamepad into the TV over the app's one control channel (already up when the
     *  remote had it: no new server, the pad is there at once). */
    private void connect() {
        if (host == null) return;
        if (cs == null) { cs = ControlSession.shared(this); cs.listen(csl); }
        held = true;
        cs.hold(this, host, port);
        cs.plug(this, new byte[][]{ScrcpyProto.uhidCreate(PAD_ID, 0x045E, 0x028E, "Flingport Gamepad", ScrcpyProto.HID_GAMEPAD),
                        ScrcpyProto.uhidInput(PAD_ID, GamepadView.neutral())},
                new byte[][]{ScrcpyProto.uhidInput(PAD_ID, GamepadView.neutral()),   // nothing stays held
                        ScrcpyProto.uhidDestroy(PAD_ID)});
        if (!cs.ready(host) && cs.error() != null) cs.retry();
        state(cs.ready(host), cs.error());
    }

    private void state(boolean ready, String err) {
        if (ready) { status.setVisibility(View.GONE); return; }
        status.setText(err != null ? err + "\n\n" + L.t("Ещё раз") : L.t("Подключаю геймпад…"));
        status.setVisibility(View.VISIBLE);
    }

    private final ControlSession.Listener csl = (ready, err) -> { if (held) state(ready, err); };

    private void disconnect() {
        held = false;
        if (cs != null) cs.release(this);                      // the pad is unplugged; the channel stays a moment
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

    private void send(byte[] msg) { if (cs != null && held) cs.send(msg); }
}
