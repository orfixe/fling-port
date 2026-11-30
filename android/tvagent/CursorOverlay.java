// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Flingport's cursor on the TV, exactly where the computer's mouse points in LIVE.
 *
 *  The TV's own mouse cursor (a relative HID mouse) drifts from the picture: Android accelerates
 *  fast moves up to 3x and the LIVE window is smaller than the TV. Here Flingport sends absolute
 *  positions instead and the clicks go to the same spot (scrcpy's absolute mouse), so the cursor
 *  never drifts.
 *
 *  Protocol on the abstract socket "fling-cursor" (Flingport: adb forward tcp:N localabstract:fling-cursor),
 *  one line each:  M <x> <y>   x, y in 0..65535 of the screen   ·   H  hide   ·   P  ping → "ok"
 *  Needs "draw over other apps" (appops SYSTEM_ALERT_WINDOW, set by Flingport over ADB). */
final class CursorOverlay {
    private static final String SOCKET = "fling-cursor";
    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View view;
    private WindowManager.LayoutParams lp;
    private volatile boolean running;

    CursorOverlay(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    void start() {
        if (running) return;
        running = true;
        Thread t = new Thread(this::serve, "fling-cursor");
        t.setDaemon(true);
        t.start();
    }

    private void serve() {
        LocalServerSocket server;
        try {
            server = new LocalServerSocket(SOCKET);
        } catch (Throwable e) {
            running = false;
            return;
        }
        while (running) {
            final LocalSocket s;
            try {
                s = server.accept();
            } catch (Throwable e) {
                continue;
            }
            Thread t = new Thread(() -> client(s), "fling-cursor-client");   // the computer and the phone at once
            t.setDaemon(true);
            t.start();
        }
    }

    private void client(LocalSocket s) {
        try (LocalSocket sock = s;
             BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"))) {
            int uid = sock.getPeerCredentials().getUid();
            if (uid != 2000 && uid != 0) return;                       // adb only
            String line;
            while ((line = in.readLine()) != null) {
                if (line.startsWith("M ")) {
                    String[] f = line.split(" ");
                    if (f.length == 3) move(Integer.parseInt(f[1]), Integer.parseInt(f[2]));
                } else if (line.equals("H")) {
                    hide();
                } else if (line.equals("P")) {
                    sock.getOutputStream().write("ok\n".getBytes("UTF-8"));
                }
            }
        } catch (Throwable ignored) {}
        hide();                                                       // this one went away: no cursor left behind
    }

    private void move(final int nx, final int ny) {
        ui.post(() -> {
            if (!ensure()) return;
            DisplayMetrics m = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(m);
            lp.x = Math.max(0, Math.min(m.widthPixels - 1, (int) ((long) nx * m.widthPixels / 65536)));
            lp.y = Math.max(0, Math.min(m.heightPixels - 1, (int) ((long) ny * m.heightPixels / 65536)));
            if (view.getVisibility() != View.VISIBLE) view.setVisibility(View.VISIBLE);
            try { wm.updateViewLayout(view, lp); } catch (Throwable ignored) {}
        });
    }

    private void hide() {
        ui.post(() -> { if (view != null) view.setVisibility(View.GONE); });
    }

    @SuppressWarnings("deprecation")
    private boolean ensure() {
        if (view != null) return true;
        try {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics m = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(m);
            int size = Math.max(24, m.heightPixels / 36);          // ~30 px on 1080p
            view = new Arrow(ctx, size);
            lp = new WindowManager.LayoutParams(size, size,
                    Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            view.setVisibility(View.GONE);
            wm.addView(view, lp);
            return true;
        } catch (Throwable e) {                                  // overlays not allowed on this TV
            view = null;
            return false;
        }
    }

    void stop() {
        running = false;
        ui.post(() -> {
            if (view != null) try { wm.removeView(view); } catch (Throwable ignored) {}
            view = null;
        });
    }

    /** A plain arrow pointer: white with a dark outline, the tip at the view's top-left. */
    private static final class Arrow extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Arrow(Context c, int size) {
            super(c);
            float s = size / 24f;
            path.moveTo(1 * s, 1 * s);
            path.lineTo(1 * s, 19 * s);
            path.lineTo(6 * s, 14.5f * s);
            path.lineTo(9.5f * s, 22 * s);
            path.lineTo(12.5f * s, 20.6f * s);
            path.lineTo(9.2f * s, 13.4f * s);
            path.lineTo(15.5f * s, 13.4f * s);
            path.close();
            fill.setColor(0xFFFFFFFF);
            fill.setStyle(Paint.Style.FILL);
            edge.setColor(0xE6000000);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(1.6f * s);
            edge.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onDraw(Canvas c) {
            c.drawPath(path, fill);
            c.drawPath(path, edge);
        }
    }
}
