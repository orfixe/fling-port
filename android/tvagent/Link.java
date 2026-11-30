// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling.tv;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/** Flingport's control link to the agent: abstract socket "fling-agent" (adb forward tcp:N localabstract:fling-agent),
 *  shell / root only. One JSON object per line. On connect the agent sends
 *    {"ev":"hello","proto":1,"code":6,"version":"…","features":[…],"perm":{…}}
 *  Requests {"id":n,"op":…} get {"id":n,"ok":true,…} or {"id":n,"ok":false,"err":"…"}:
 *    ping · now · launch {pkg | uri [pkg]} · volume [set | delta | mute] · health · sub {events:[…]}
 *    dim [level 0–80] → {dim: the level now} (dims the picture; err "overlay" without the permission)
 *  Events after sub: fg {pkg} · media {sessions} · volume {level,max,muted} · screen {on} · apps {pkg,what}. */
final class Link {
    static final int PROTO = 1;
    private static final String SOCKET = "fling-agent";
    private static final String[] FEATURES = {"ping", "now", "launch", "volume", "health", "sub", "dim",
            "ev.fg", "ev.media", "ev.volume", "ev.screen", "ev.apps"};
    private static final Pattern PKG = Pattern.compile("[A-Za-z][\\w]*(\\.[A-Za-z_][\\w]*)+");

    private final Context ctx;
    private final List<Client> clients = new CopyOnWriteArrayList<>();
    private Handler bg;
    private volatile boolean running;
    private String fg = "";
    private long fgAt;
    private String sentFg = "", sentMedia = "";
    private int sentVol = -1;
    private MediaSessionManager.OnActiveSessionsChangedListener sessionsListener;
    private final List<MediaController> watched = new ArrayList<>();
    private final MediaController.Callback mediaCb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { mediaChanged(); }
        @Override public void onMetadataChanged(MediaMetadata m) { mediaChanged(); }
        @Override public void onSessionDestroyed() { mediaChanged(); }
    };
    private final Runnable fgPoll = new Runnable() {
        @Override public void run() {
            if (!wants("fg")) return;
            String p = foreground();
            if (p != null && !p.equals(sentFg)) {
                sentFg = p;
                send("fg", obj("pkg", p));
            }
            bg.postDelayed(this, 1000);
        }
    };
    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(a) || Intent.ACTION_SCREEN_OFF.equals(a)) {
                send("screen", obj("on", Intent.ACTION_SCREEN_ON.equals(a)));
            } else if (a != null && a.startsWith("android.media.")) {
                if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != AudioManager.STREAM_MUSIC) return;
                JSONObject v = volume();
                int level = v.optInt("level", -1) * 2 + (v.optBoolean("muted") ? 1 : 0);
                if (level != sentVol) {
                    sentVol = level;
                    send("volume", v);
                }
            } else if (i.getData() != null) {
                boolean replacing = i.getBooleanExtra(Intent.EXTRA_REPLACING, false);
                String what = Intent.ACTION_PACKAGE_REPLACED.equals(a) ? "replaced"
                        : Intent.ACTION_PACKAGE_ADDED.equals(a) && !replacing ? "added"
                        : Intent.ACTION_PACKAGE_REMOVED.equals(a) && !replacing ? "removed" : null;
                if (what == null) return;
                JSONObject o = obj("pkg", i.getData().getSchemeSpecificPart());
                put(o, "what", what);
                send("apps", o);
            }
        }
    };

    Link(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    /** System broadcasts only: not exported (Android 13+ wants it said). */
    private void register(IntentFilter f) {
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(events, f, null, bg, Context.RECEIVER_NOT_EXPORTED);
        else ctx.registerReceiver(events, f, null, bg);
    }

    void start() {
        if (running) return;
        running = true;
        HandlerThread ht = new HandlerThread("fling-agent-bg");
        ht.start();
        bg = new Handler(ht.getLooper());
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction("android.media.VOLUME_CHANGED_ACTION");
        f.addAction("android.media.STREAM_MUTE_CHANGED_ACTION");
        register(f);
        IntentFilter p = new IntentFilter();
        p.addAction(Intent.ACTION_PACKAGE_ADDED);
        p.addAction(Intent.ACTION_PACKAGE_REMOVED);
        p.addAction(Intent.ACTION_PACKAGE_REPLACED);
        p.addDataScheme("package");
        register(p);
        bg.post(this::watchSessions);
        Thread t = new Thread(this::serve, "fling-agent");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        running = false;
        try { ctx.unregisterReceiver(events); } catch (Throwable ignored) {}
        for (Client c : clients) c.close();
        if (bg != null) bg.getLooper().quitSafely();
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
            Thread t = new Thread(() -> client(s), "fling-agent-client");
            t.setDaemon(true);
            t.start();
        }
    }

    private void client(LocalSocket s) {
        Client c = new Client(s);
        try (LocalSocket sock = s;
             BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"))) {
            int uid = sock.getPeerCredentials().getUid();
            if (uid != 2000 && uid != 0 && uid != Process.SYSTEM_UID && uid != Process.myUid()) return;
            clients.add(c);
            c.write(hello());
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                JSONObject req, res;
                try {
                    req = new JSONObject(line);
                } catch (Throwable e) {
                    c.write(err(null, "bad_json"));
                    continue;
                }
                try {
                    res = handle(c, req);
                } catch (Throwable e) {
                    res = err(req.opt("id"), "failed: " + e.getClass().getSimpleName());
                }
                c.write(res);
            }
        } catch (Throwable ignored) {
        } finally {
            clients.remove(c);
        }
    }

    private JSONObject hello() {
        JSONObject o = obj("ev", "hello");
        put(o, "proto", PROTO);
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            put(o, "code", pi.versionCode);
            put(o, "version", pi.versionName);
        } catch (Throwable ignored) {}
        put(o, "sdk", Build.VERSION.SDK_INT);
        JSONArray f = new JSONArray();
        for (String s : FEATURES) f.put(s);
        put(o, "features", f);
        put(o, "perm", perms());
        return o;
    }

    private JSONObject perms() {
        JSONObject p = new JSONObject();
        put(p, "usage", usageAllowed());
        put(p, "media", sessions() != null);
        put(p, "overlay", Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(ctx));
        return p;
    }

    private JSONObject handle(Client c, JSONObject req) {
        Object id = req.opt("id");
        String op = req.optString("op");
        JSONObject r = obj("id", id);
        put(r, "ok", true);
        switch (op) {
            case "ping":
                put(r, "t", System.currentTimeMillis());
                return r;
            case "now":
                String p = foreground();
                put(r, "fg", p == null ? JSONObject.NULL : p);
                put(r, "screen", screenOn());
                put(r, "volume", volume());
                List<MediaController> ss = sessions();
                put(r, "sessions", ss == null ? JSONObject.NULL : sessionsJson(ss));
                put(r, "uptime", SystemClock.elapsedRealtime());
                put(r, "perm", perms());
                return r;
            case "launch":
                String e = launch(req.optString("pkg", ""), req.optString("uri", ""));
                return e == null ? r : err(id, e);
            case "volume":
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                int flags = req.optBoolean("ui") ? AudioManager.FLAG_SHOW_UI : 0;
                if (req.has("mute") && Build.VERSION.SDK_INT >= 23) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            req.optBoolean("mute") ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, flags);
                }
                if (req.has("set")) {
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(max, req.optInt("set"))), flags);
                } else if (req.has("delta")) {
                    int d = req.optInt("delta");
                    for (int i = 0; i < Math.min(30, Math.abs(d)); i++) {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                                d > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, flags);
                    }
                }
                put(r, "volume", volume());
                return r;
            case "health":
                List<String[]> rows = AgentService.last;
                if (rows.isEmpty()) rows = Health.collect(ctx);
                JSONArray a = new JSONArray();
                for (String[] row : rows) a.put(new JSONArray().put(row[0]).put(row[1]));
                for (String fx : AgentService.fixedLast) a.put(new JSONArray().put("fixed").put(fx));
                put(r, "rows", a);
                put(r, "checked_at", AgentService.checkedAt);
                return r;
            case "dim":
                if (req.has("level")) {
                    int now = Dim.set(ctx, req.optInt("level"));
                    if (now < 0) return err(id, "overlay");
                }
                put(r, "dim", Dim.level());
                put(r, "max", Dim.MAX);
                return r;
            case "sub":
                Set<String> want = new HashSet<>();
                JSONArray ev = req.optJSONArray("events");
                for (int i = 0; ev != null && i < ev.length(); i++) want.add(ev.optString(i));
                c.subs = want;
                if (want.contains("fg")) {
                    sentFg = "";
                    bg.removeCallbacks(fgPoll);
                    bg.post(fgPoll);
                }
                if (want.contains("media")) {
                    sentMedia = "";
                    bg.post(this::watchSessions);
                }
                return r;
            default:
                return err(id, "unknown_op");
        }
    }

    private String launch(String pkg, String uri) {
        Intent i = null;
        PackageManager pm = ctx.getPackageManager();
        if (!pkg.isEmpty() && !PKG.matcher(pkg).matches()) return "bad_pkg";
        if (!uri.isEmpty()) {
            i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            if (!pkg.isEmpty()) i.setPackage(pkg);
        } else if (!pkg.isEmpty()) {
            i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) {
                try {
                    pm.getPackageInfo(pkg, 0);
                    return "no_activity";
                } catch (PackageManager.NameNotFoundException e) {
                    return "missing";
                }
            }
        }
        if (i == null) return "bad_args";
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
            return null;
        } catch (android.content.ActivityNotFoundException e) {
            return "no_activity";
        } catch (SecurityException e) {
            return "denied";
        }
    }

    private boolean screenOn() {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        return pm.isInteractive();
    }

    private JSONObject volume() {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        JSONObject v = new JSONObject();
        put(v, "level", am.getStreamVolume(AudioManager.STREAM_MUSIC));
        put(v, "max", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        put(v, "muted", Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC));
        put(v, "fixed", am.isVolumeFixed());
        return v;
    }

    @SuppressWarnings("deprecation")
    private boolean usageAllowed() {
        try {
            AppOpsManager ao = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            return ao.checkOpNoThrow("android:get_usage_stats", Process.myUid(), ctx.getPackageName())
                    == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable e) {
            return false;
        }
    }

    /** The app in front: the last "moved to foreground" in the usage events. null without usage access. */
    private synchronized String foreground() {
        if (!usageAllowed()) return null;
        UsageStatsManager um = (UsageStatsManager) ctx.getSystemService("usagestats");
        long now = System.currentTimeMillis();
        UsageEvents ev = um.queryEvents(fgAt > 0 ? fgAt : now - 6 * 3600 * 1000L, now + 1000);
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev != null && ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND && e.getTimeStamp() >= fgAt) {
                fg = e.getPackageName();
                fgAt = e.getTimeStamp();
            }
        }
        return fg;
    }

    private List<MediaController> sessions() {
        try {
            MediaSessionManager m = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            return m.getActiveSessions(new ComponentName(ctx, MediaListener.class));
        } catch (Throwable e) {                       // no notification access
            return null;
        }
    }

    private static JSONArray sessionsJson(List<MediaController> ss) {
        JSONArray a = new JSONArray();
        for (MediaController c : ss) {
            JSONObject o = obj("pkg", c.getPackageName());
            PlaybackState ps = c.getPlaybackState();
            if (ps != null) {
                put(o, "state", ps.getState());
                put(o, "pos", ps.getPosition());
                put(o, "speed", (double) ps.getPlaybackSpeed());
                put(o, "upd", ps.getLastPositionUpdateTime());
            }
            MediaMetadata md = c.getMetadata();
            if (md != null) {
                String t = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                if (t == null) t = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                put(o, "title", t == null ? JSONObject.NULL : t);
                String ar = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (ar == null) ar = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                put(o, "artist", ar == null ? JSONObject.NULL : ar);
                long d = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (d > 0) put(o, "dur", d);
            }
            a.put(o);
        }
        return a;
    }

    private void watchSessions() {
        if (sessionsListener == null) {
            try {
                MediaSessionManager m = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
                MediaSessionManager.OnActiveSessionsChangedListener l = list -> rewatch(list);
                m.addOnActiveSessionsChangedListener(l, new ComponentName(ctx, MediaListener.class), bg);
                sessionsListener = l;
            } catch (Throwable e) {
                return;                               // no notification access yet: tried again on sub
            }
        }
        rewatch(sessions());
    }

    private void rewatch(List<MediaController> list) {
        for (MediaController c : watched) c.unregisterCallback(mediaCb);
        watched.clear();
        if (list != null) {
            for (MediaController c : list) {
                c.registerCallback(mediaCb, bg);
                watched.add(c);
            }
        }
        mediaChanged();
    }

    private void mediaChanged() {
        if (!wants("media")) return;
        List<MediaController> ss = sessions();
        if (ss == null) return;
        JSONArray a = sessionsJson(ss);
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            key.append(o.optString("pkg")).append('|').append(o.optInt("state")).append('|')
                    .append(o.optString("title")).append('|').append(o.optLong("pos") / 5000).append(';');
        }
        if (key.toString().equals(sentMedia)) return;
        sentMedia = key.toString();
        JSONObject o = obj("sessions", a);
        put(o, "uptime", SystemClock.elapsedRealtime());
        send("media", o);
    }

    private boolean wants(String ev) {
        for (Client c : clients) if (c.subs.contains(ev)) return true;
        return false;
    }

    private void send(String ev, JSONObject body) {
        put(body, "ev", ev);
        for (Client c : clients) if (c.subs.contains(ev)) c.write(body);
    }

    private static JSONObject err(Object id, String e) {
        JSONObject o = obj("id", id == null ? JSONObject.NULL : id);
        put(o, "ok", false);
        put(o, "err", e);
        return o;
    }

    private static JSONObject obj(String k, Object v) {
        JSONObject o = new JSONObject();
        put(o, k, v);
        return o;
    }

    private static void put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (Throwable ignored) {}
    }

    private static final class Client {
        private final LocalSocket sock;
        volatile Set<String> subs = new HashSet<>();

        Client(LocalSocket s) { sock = s; }

        synchronized void write(JSONObject o) {
            try {
                OutputStream out = sock.getOutputStream();
                out.write((o.toString() + "\n").getBytes("UTF-8"));
                out.flush();
            } catch (Throwable e) {
                close();
            }
        }

        void close() {
            try { sock.shutdownInput(); } catch (Throwable ignored) {}
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }
}
