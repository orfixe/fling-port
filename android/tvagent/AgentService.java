// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Fling Agent's watch on the TV. Checks when the screen goes off or on, when the network
 *  changes and every 10 minutes: puts back the standby settings that keep the network on (if
 *  Flingport granted WRITE_SECURE_SETTINGS), keeps the latest state for Flingport (StateProvider) and
 *  posts a notification on the TV for what a person has to fix (storage, heat, Wi-Fi, ADB) —
 *  each at most once in 12 hours. A foreground service with a silent notification, so the TV
 *  doesn't stop it. */
public final class AgentService extends Service {
    static final String CH_STATUS = "status", CH_PROBLEMS = "problems";
    private static final long EVERY = 10 * 60 * 1000L, AGAIN = 12 * 60 * 60 * 1000L;
    private static final String[] TELL = {"disk_low", "ram_low", "hot", "wifi_weak", "adb_off"};

    static volatile List<String[]> last = Collections.emptyList();
    static volatile List<String> fixedLast = Collections.emptyList();
    static volatile long checkedAt;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private CursorOverlay cursor;                  // Flingport's exact cursor for LIVE (socket fling-cursor)
    private Link link;                             // Flingport's control link (socket fling-agent)
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            check();
            handler.postDelayed(this, EVERY);
        }
    };
    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            handler.removeCallbacks(delayed);
            handler.postDelayed(delayed, 3000);     // let the TV settle (Wi-Fi reconnects, standby starts)
        }
    };
    private final Runnable delayed = this::check;

    static void start(Context c) {
        Intent i = new Intent(c, AgentService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH_STATUS, getString(R.string.ch_status),
                    NotificationManager.IMPORTANCE_MIN));
            nm.createNotificationChannel(new NotificationChannel(CH_PROBLEMS, getString(R.string.ch_problems),
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        if (Build.VERSION.SDK_INT >= 34) {               // the type the manifest declares (special use)
            startForeground(1, build(CH_STATUS, getString(R.string.running), true),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, build(CH_STATUS, getString(R.string.running), true));
        }
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction("android.net.conn.CONNECTIVITY_CHANGE");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(events, f, Context.RECEIVER_NOT_EXPORTED);   // system broadcasts only
        else registerReceiver(events, f);
        handler.post(tick);
        cursor = new CursorOverlay(this);
        cursor.start();
        link = new Link(this);
        link.start();
        Dim.restore(this);                          // the picture stays as dim as it was before the reboot
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        handler.removeCallbacks(delayed);
        handler.post(delayed);                       // Flingport asked: check now
        if (Dim.level() == 0) Dim.restore(this);     // the overlay permission may have come back only now
        return START_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (cursor != null) cursor.stop();
        if (link != null) link.stop();
        try { unregisterReceiver(events); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private void check() {
        List<String[]> rows = Health.collect(this);
        List<String> fixed = new ArrayList<>();
        for (String[] r : rows) {
            if (!"problem".equals(r[0])) continue;
            String code = r[1].split("\t", 2)[0];
            for (String f : Health.FIXABLE) {
                if (f.equals(code)) {
                    fixed = Health.fix(this);
                    break;
                }
            }
            if (!fixed.isEmpty()) break;
        }
        if (!fixed.isEmpty()) {
            // Android applies some of these a moment later: report the fixed problems as gone now
            List<String[]> kept = new ArrayList<>();
            for (String[] r : Health.collect(this)) {
                boolean gone = false;
                if ("problem".equals(r[0])) {
                    for (String f : Health.FIXABLE) if (r[1].startsWith(f + "\t")) gone = true;
                }
                if (!gone) kept.add(r);
            }
            rows = kept;
            fixedLast = fixed;
        }
        last = rows;
        checkedAt = System.currentTimeMillis();
        tell(rows);
    }

    /** A notification on the TV for each problem a person has to fix; at most once in 12 h. */
    private void tell(List<String[]> rows) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        SharedPreferences told = getSharedPreferences("told", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        for (String[] r : rows) {
            if (!"problem".equals(r[0])) continue;
            String[] p = r[1].split("\t", 2);
            int id = -1;
            for (int i = 0; i < TELL.length; i++) if (TELL[i].equals(p[0])) id = i;
            if (id < 0 || now - told.getLong(p[0], 0) < AGAIN) continue;
            int res = getResources().getIdentifier(p[0], "string", getPackageName());
            if (res == 0) continue;
            String text = getString(res, p.length > 1 ? p[1] : "");
            try {
                nm.notify(100 + id, build(CH_PROBLEMS, text, false));
                told.edit().putLong(p[0], now).apply();
            } catch (Throwable ignored) {}          // notifications not allowed: Flingport still shows it
        }
    }

    @SuppressWarnings("deprecation")
    private Notification build(String channel, String text, boolean ongoing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, channel)
                : new Notification.Builder(this).setPriority(ongoing ? Notification.PRIORITY_MIN : Notification.PRIORITY_DEFAULT);
        b.setSmallIcon(R.drawable.ic_agent_small)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(ongoing)
                .setShowWhen(!ongoing);
        return b.build();
    }
}
