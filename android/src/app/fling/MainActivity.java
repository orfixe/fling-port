// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The Flingport panel, as a phone app: casting, link sharing and the TV remote. */
public class MainActivity extends Activity implements Atv.Listener, Cast.Listener, Discovery.Listener, TvLink.Listener {

    static final String[][] TV_APPS = {
            {"YouTube", "vnd.youtube.launch://", "com.google.android.youtube.tv"},
            {"Netflix", "netflix://", "com.netflix.ninja"},
            {"Prime Video", "https://app.primevideo.com", "com.amazon.amazonvideo.livingroom"},
            {"Disney+", "https://www.disneyplus.com", "com.disney.disneyplus"},
            {"Spotify", "spotify://", "com.spotify.tv.android"},
            {"Plex", "plex://", "com.plexapp.android"},
            {"Tubi", "https://tubitv.com/", "com.tubitv"},
            {"Kinopoisk", "https://hd.kinopoisk.ru", "ru.kinopoisk"},
    };
    /** Names of TV apps a package name doesn't spell well (shared with Flingport for PC). */
    static final String[][] KNOWN_APPS = {
            {"com.google.android.youtube.tvmusic", "YouTube Music"},
            {"com.google.android.youtube.tvkids", "YouTube Kids"},
            {"org.xbmc.kodi", "Kodi"},
            {"org.videolan.vlc", "VLC"},
            {"tv.twitch.android.app", "Twitch"},
            {"org.jellyfin.androidtv", "Jellyfin"},
            {"tv.pluto.android", "Pluto TV"},
            {"com.apple.atve.androidtv.appletv", "Apple TV"},
            {"com.wbd.stream", "Max"},
            {"com.hulu.livingroomplus", "Hulu"},
            {"com.cbs.ott", "Paramount+"},
            {"com.teamsmart.videomanager.tv", "SmartTube"},
            {"com.liskovsoft.smarttubetv.beta", "SmartTube"},
            {"ru.ivi.client", "ivi"},
            {"ru.more.play", "Okko"},
            {"com.android.tv.settings", "Настройки"},
            {"com.google.android.videos", "Google TV"},
            {"com.google.android.play.games", "Play Игры"},
            {"com.android.vending", "Google Play"},
            {"gpm.tnt_premier", "Premier"},
            {"ru.rt.video.app.tv", "Wink"},
            {"com.zaneschepke.wireguardautotunnel", "WG Tunnel"},
    };
    /** Package-name words that say nothing about the app ("com.foo.tv.android" → "Foo"). */
    private static final java.util.Set<String> GENERIC = new java.util.HashSet<>(java.util.Arrays.asList(
            "android", "androidtv", "app", "apps", "atv", "beta", "client", "com", "free", "launcher", "leanback",
            "livingroom", "mobile", "net", "ninja", "org", "ott", "player", "ru", "stream", "tv"));
    /** The TV's own home screens: not apps to pin. */
    private static final java.util.Set<String> HIDDEN = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.google.android.apps.tv.launcher", "com.google.android.apps.tv.launcherx",
            "com.google.android.leanbacklauncher", "com.google.android.tvlauncher",
            "com.android.tv.settings", "com.mitv.tvhome.atv",
            "app.fling.keyboard", "app.fling.padtest"));
    /** Tiles made by Flingport from what the TV has (not chosen by hand): at most this many. */
    private static final int AUTO_APPS = 8;
    private static final int MAX_APPS = 12;
    /** Names of the tiles on screen (renamed ones too), for "Now: …". */
    private static final Map<String, String> tileNames = new java.util.concurrent.ConcurrentHashMap<>();
    static final int SEEK = 30;
    private static final int REQ_MIC = 7, REQ_FILES = 8, REQ_NOTIFY = 9;

    private Ui ui;
    /** Set in onDestroy. Cast/Atv/Discovery callbacks keep arriving after that; without
     *  this they reached sync() → net.execute() on a shut-down pool and crashed the app. */
    private volatile boolean destroyed;
    /** Main-thread handler that drops every post once the activity is destroyed. */
    private final Handler main = new Handler(Looper.getMainLooper()) {
        @Override public boolean sendMessageAtTime(android.os.Message msg, long uptimeMillis) {
            return !destroyed && super.sendMessageAtTime(msg, uptimeMillis);
        }
    };
    private final ExecutorService net = Executors.newFixedThreadPool(3);

    /** Run on the network pool; a no-op after onDestroy. */
    private void bg(Runnable r) {
        if (destroyed) return;
        try { net.execute(r); } catch (java.util.concurrent.RejectedExecutionException ignored) {}
    }
    private SharedPreferences prefs;
    private Updater updater;
    private Cast cast;
    private Atv atv;
    private Discovery discovery;

    // state
    private String host, devName;
    private List<Discovery.Device> devices = new ArrayList<>();
    private List<Discovery.Device> lastFound = new ArrayList<>();   // the latest mDNS list (Samsung TVs are merged in)
    private Samsung sam;                                          // Samsung only: mirroring, DLNA keys, the TV behind a box
    private TvLinks links;                                        // TVs with a remote of their own (Samsung, LG webOS)
    private Ui.Slider tvVolSlider;                                // the main volume (AudioChain): the device that sets the loudness
    private TextView tvVolLabel, tvVolNum;
    private View tvVolRow;
    private AudioChain.Hop mainHop;                               // what tvVolRow shows
    // the others (the box, the TV under a receiver), under the main one
    private final View[] volRows = new View[2];
    private final Ui.Slider[] volSliders = new Ui.Slider[2];
    private final TextView[] volLabels = new TextView[2], volNums = new TextView[2];
    private final AudioChain.Hop[] volHops = new AudioChain.Hop[2];
    private AudioChain.Facts chainFacts;                          // what the last chain() was made of
    private TextView boxVolLink;                                       // "Box volume: 15 of 15 ▾" under the main slider: opens the others
    private Boolean boxVolOpen;                                       // the person opened/closed it; null: by AudioChain.autoOpen()
    private int behindWant = -1, behindSteps;                       // walking the TV behind the box to a level
    private TvAudio tva;                                           // the TV behind a box (HDMI-CEC): its own volume
    private FastKeys fast;                                         // keys over one open debugging channel
    private IrRemote ir;                                           // the phone's IR emitter: TVs "ir:<id>", no network
    private IrUi.Pad irPad;                                        // digits, channels, source: IR TVs only
    private final List<View> irHide = new ArrayList<>();          // what an IR TV can't do (tiles, text, LIVE …)
    private String samState = "";                                  // waiting | ready | denied | error
    private LinearLayout samBox;
    private final List<View> samOnly = new ArrayList<>();          // in samBox: what only a Samsung has
    private final List<View> adbOnly = new ArrayList<>();          // what needs ADB: not on a Samsung, an LG or an IR TV
    private Cast.Status st;
    private Cast.Status adbSt;          // real now-playing read from the TV over ADB
    private Adb adb;
    private volatile boolean adbBusy;

    /** What the screen shows: the TV's real media session when ADB has one, else Cast's. */
    private Cast.Status view() {
        return adbSt != null && adbSt.hasMedia() ? adbSt : st;
    }
    private String pairState = "idle", pairMsg = "";
    private Boolean tvOn;
    private String tvApp;
    private boolean voice;
    private String link, linkTitle;
    private boolean pendingAutoCast;
    private boolean resumed;
    private int padMode;   // 0 buttons, 1 touchpad, 2 mouse
    private String look;   // theme + accent + language this screen was built with (Settings may change them)
    private ArrayList<Uri> pendingLocal;   // phone files waiting for a TV to be found
    private String pendingLocalType;

    // views
    private LinearLayout root;
    private ScrollView scroll;
    /** The page doesn't scroll: the remote stays where it is (the pin by the remote's header). */
    private boolean pinned, pinApplying, pinTouching;
    private final Runnable pinHold = () -> holdPin(false);
    private final Runnable pinSnap = () -> holdPin(true);
    private android.animation.ValueAnimator pinAnim;

    /** The page eases to `want` (Material standard curve; the system's animation scale applies). */
    private void pinScrollTo(int want) {
        if (pinAnim != null) pinAnim.cancel();
        int from = scroll.getScrollY();
        pinAnim = android.animation.ValueAnimator.ofInt(from, want);
        pinAnim.setDuration(Math.max(200, Math.min(380, 180 + Math.abs(want - from) / 3)));
        pinAnim.setInterpolator(android.view.animation.AnimationUtils.loadInterpolator(this, android.R.interpolator.fast_out_slow_in));
        pinAnim.addUpdateListener(a -> {
            pinApplying = true;
            scroll.scrollTo(0, (int) a.getAnimatedValue());
            pinApplying = false;
        });
        pinAnim.start();
    }

    private int remoteTop() {
        android.graphics.Rect r = new android.graphics.Rect(0, 0, tvCard.getWidth(), tvCard.getHeight());
        scroll.offsetDescendantRectToMyCoords(tvCard, r);
        return r.top;
    }

    private boolean keyboardUp() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsets wi = scroll.getRootWindowInsets();
            return wi != null && wi.isVisible(WindowInsets.Type.ime());
        }
        return typeEdit != null && typeEdit.hasFocus();
    }

    /** Pinned: the remote's top is at the top of the screen. A remote taller than the screen
     *  scrolls inside itself; anything further springs back. */
    private boolean pinActive() {
        return pinned && !editLayout && tvCard != null && tvCard.getHeight() > 0 && tvCard.isShown() && !keyboardUp();
    }

    /** The scroll positions a pinned remote allows: {its top at the top of the screen, its bottom at the bottom}. */
    private int[] pinRange() {
        int max = Math.max(0, scroll.getChildAt(0).getHeight() - scroll.getHeight() + scroll.getPaddingTop() + scroll.getPaddingBottom());
        int top = remoteTop();
        int lo = Math.max(0, Math.min(max, top - scroll.getPaddingTop() - ui.dp(6)));
        int hi = Math.max(lo, Math.min(max, top + tvCard.getHeight() - scroll.getHeight() + scroll.getPaddingBottom() + ui.dp(8)));
        return new int[]{lo, hi};
    }

    private void holdPin(boolean smooth) {
        if (!pinActive()) return;
        if (!smooth && (pinTouching || (pinAnim != null && pinAnim.isRunning()))) return;
        int[] r = pinRange();
        int at = scroll.getScrollY(), want = Math.max(r[0], Math.min(r[1], at));
        if (want == at) return;
        if (smooth) { pinScrollTo(want); return; }
        pinApplying = true;
        scroll.scrollTo(0, want);
        pinApplying = false;
    }

    private void setPinned(boolean on) {
        pinned = on;
        prefs.edit().putBoolean("pin_remote", on).remove("pin_offset").apply();
        if (on) { pinTouching = false; holdPin(true); }
    }
    private View helpView, gearView;
    private View prevKey, nextKey, seekBack, seekFwd, gap1, gap2, hwHint;
    private Ui.Row sleepRow;
    private TextView notice, subtitleHeader;            // notice: the message line at the bottom
    private LinearLayout noticeBar, noticeActs;         // the line and its repair buttons on the right
    private LinearLayout nowCard, linkCard, tvCard;
    private Ui.Artwork nowArt, linkArt;
    private Ui.RefreshButton nowRefresh, linkRefresh;
    private View linkArtFrame;
    private TextView nowTitle, nowSub, nowEl, nowRem, nowHint;
    private Ui.Slider nowProg;                    // the progress bar: drag it to seek
    private TextView xLink, xSpeed, xRestart;     // the extra row under the keys
    /** The TV's own volume over ADB ("volume is 8 in range [0..15]"), -1 while unknown. */
    private volatile int tvVol = -1, tvVolMax = -1;
    /** A narrow screen in dp: a small phone or a big display size in the system settings. */
    private boolean narrow() { return getResources().getConfiguration().screenWidthDp < 360; }

    /** The remote's keys: full size when the d-pad row (about 314 dp) fits, smaller when not. */
    private float padScale() {
        int w = getResources().getConfiguration().screenWidthDp;
        return w <= 0 ? 1f : Math.max(0.7f, Math.min(1f, (w - 76) / 314f));
    }

    private boolean adbOk() { return demo || "ok".equals(Adb.lastState); }
    /** Debug builds only: a demo TV for screenshots and layout work, no network
     *  (`adb shell am start -n app.fling/.MainActivity --ez demo true`). Keys do nothing. */
    private boolean demo;
    /** ADB works, or nothing is known yet in this run and it worked on this TV last time: the
     *  fast channel starts at once instead of after the first poll. */
    private boolean adbLikely() {
        return adbOk() || "?".equals(Adb.lastState) && host != null && host.equals(prefs.getString("adb_ok", null));
    }
    private YtLounge yt;
    /** YouTube on the TV is what plays (not Flingport's own cast of something else). */
    private boolean ytOnTv(Cast.Status v) {
        if (v == null) return false;
        // Cast names YouTube by its receiver id (233637DE) and "YouTube"; ADB by the package
        if (v.appId != null && (v.appId.toLowerCase(java.util.Locale.ROOT).contains("youtube") || v.appId.equals("233637DE"))) return true;
        if (v.appName != null && v.appName.toLowerCase(java.util.Locale.ROOT).contains("youtube")) return true;
        return tvApp != null && tvApp.contains("youtube");
    }
    /** Settings → YouTube on the TV: "exact" (Lounge, linked with the TV's code) or keys. */
    private boolean ytExact() { return "lounge".equals(prefs.getString("yt_seek", "keys")) && yt.paired(); }
    private void ytDo(YtCmd c) {
        bg(() -> {
            try { c.run(); } catch (Exception e) { main.post(() -> showError(L.t("YouTube на ТВ не ответил: ") + e.getMessage())); }
        });
        adbNext = 0; main.postDelayed(this::pollAdb, 1500);
    }
    private interface YtCmd { void run() throws Exception; }
    /** Media on the TV that Flingport controls with keys (an app started on the TV, not Flingport's cast). */
    private boolean tvMedia() { return adbSt != null && adbSt.hasMedia() && (paired() || adbOk()); }
    private FrameLayout playKey;
    private ImageView playIcon;
    private Ui.Slider castVol;
    private TextView castVolNum;
    private View volRow, volSpk;                 // the now-playing card's slider row; gone while the remote's − / + show
    private TextView linkTitleView, linkHost, linkKind, linkEmpty;
    private Ui.Row linkCastRow;
    private LinearLayout recentBox;
    private LinearLayout setupBox, pinBox, ctlBox, startingBox;
    private EditText pinEdit, typeEdit;
    private TextView pinOk, pinFail, tvNow, reconnKey;
    /** Since when the link has been "connecting" (elapsedRealtime), 0: it isn't. */
    private long connectingSince;
    private final List<TextView> chips = new ArrayList<>();
    private View dpadBox, padBox;
    private MouseView mouseBox;
    private FrameLayout micKey;
    private ImageView micIcon;
    private TextView listening;
    private LinearLayout tvRow;
    private TextView liveKey, pathChip;

    // path to the TV (header chip): measured with a TCP connect to the remote port
    private volatile Boolean reachable;     // null until the first probe
    private volatile boolean viaTailnet;
    private volatile long pathMs = -1;
    private long probeDelay = PROBE_OK;
    private static final long PROBE_OK = 10000, PROBE_MIN = 2000, PROBE_MAX = 30000;
    private android.net.ConnectivityManager.NetworkCallback netCb;

    private Dictation dictation;
    private long micDown;
    private boolean micWasOn;
    /** Artwork cache bounded by bytes (1/8 of the heap): a plain map grew with every cover ever shown. */
    private final android.util.LruCache<String, Bitmap> images =
            new android.util.LruCache<String, Bitmap>((int) Math.min(Integer.MAX_VALUE, Runtime.getRuntime().maxMemory() / 8)) {
                @Override protected int sizeOf(String k, Bitmap b) { return b.getAllocationByteCount(); }
            };
    private final Map<String, String> ytTitles = new HashMap<>();
    private int volPending = -1;

    // ================================================================ lifecycle

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(base); Ui.applyNight(this, base); }

    private String lookNow() {   // + Settings → Keys: a reset key rebuilds the screen, its sessions reconnect
        return Ui.theme(this) + "|" + Ui.amoled(this) + "|" + Ui.accentId(this) + "|" + L.lang(this)
                + "|" + getSharedPreferences("fling", MODE_PRIVATE).getInt("keys_epoch", 0);
    }

    @Override protected void onCreate(Bundle b) {
        L.init(this);
        Ui.applyAccent(this);
        super.onCreate(b);
        // a phone held sideways only gets a narrow column: the remote stays upright (tablets turn)
        if (getResources().getConfiguration().smallestScreenWidthDp < 600)
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        ui = new Ui(this);
        prefs = getSharedPreferences("fling", MODE_PRIVATE);
        look = lookNow();
        if (!Guard.genuine(this)) { blocked = true; Guard.showBlocked(this, ui); return; }   // a repacked APK: no TV
        host = prefs.getString("host", null);
        devName = prefs.getString("name", null);
        demo = BuildConfig.DEBUG && getIntent() != null && getIntent().getBooleanExtra("demo", false);
        if (demo) { host = "192.0.2.20"; devName = L.t("Гостиная"); reachable = true; tvOn = true; tvApp = "com.google.android.youtube.tv"; }
        tilesId = devName;
        padMode = prefs.getInt("padMode", 0);
        lay = RemoteLayout.parse(prefs.getString("remote_layout", null));
        custom = CustomKeys.parse(prefs.getString("custom_keys", null));
        cast = new Cast(this, this);
        adb = new Adb(this);
        yt = new YtLounge(this);
        atv = new Atv(this, this);
        links = new TvLinks(this, this);
        sam = links.samsung.sam;
        tva = new TvAudio(this, links);
        ir = new IrRemote(this);
        fast = new FastKeys(this, ir);
        fast.held = new FastKeys.Held() {
            @Override public void down(int code) { holdDown(code); }
            @Override public void up(int code) { holdUp(code); }
        };
        Ui.haptics = prefs.getBoolean("haptics", true);
        if (ir.handles(host) && (!ir.available() || ir.set(host) == null)) { host = null; devName = null; }   // gone: pick again
        atv.links = links;                               // their addresses: the remote goes over the TV's own
        discovery = new Discovery(this, this);
        updater = new Updater(this, ui, prefs);
        buildUi();
        handleIntent(getIntent());
        sync();
    }

    /** A repacked APK (Guard): only the message is on screen, nothing talks to a TV. */
    private boolean blocked;

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (blocked) return;
        setIntent(i);
        handleIntent(i);
        sync();
    }

    @Override protected void onResume() {
        super.onResume();
        if (blocked) return;
        if (!look.equals(lookNow())) { recreate(); return; }   // back from Settings with a new theme or language
        resumed = true;
        boolean hap = prefs.getBoolean("haptics", true);
        if (dpadBox != null && (analogBuilt != prefs.getBoolean("analog_pad", false) || hap != Ui.haptics)) {
            Ui.haptics = hap;
            rebuildKeys();
            sync();
        }
        { float sv = sensOf(prefs.getInt("pointer_sens", SENS_DEFAULT)); Ui.padSens = sv; MouseGestures.sens = sv; }   // Settings: touchpad and mouse speed
        TvRemoteService.foregroundAtv = atv;                          // the notification's keys go through this session
        atv.foreground(true);                                         // a dropped remote comes back by itself
        adbAutoAsked = false;                                         // back on screen: a lost debugging permission is asked for once
        maybeSetup();
        TvRemoteService.hide(this);                                   // no remote in the shade any more: only the app
        if (prefs.getBoolean("keepOn", false)) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!welcomeShowing && !prefs.getBoolean("welcome_done", false) && !prefs.contains("host")) {   // first launch: the language first
            welcomeShowing = true;
            Welcome.show(this, ui, () -> {
                welcomeShowing = false;
                prefs.edit().putBoolean("welcome_done", true).putBoolean("help_seen", true).apply();
                if (!look.equals(lookNow())) {                            // another language: rebuild, then the tips
                    prefs.edit().putBoolean("tour_after_lang", true).apply();
                    recreate(); return;
                }
                maybeSetup();                                             // first steps (the tour stays on "?")
            });
        } else if (!prefs.getBoolean("help_seen", false)) {           // first launch: first steps, not the tour too
            prefs.edit().putBoolean("help_seen", true).apply();
        }
        if (prefs.getBoolean("welcome_done", false) && prefs.getBoolean("tour_after_lang", false)) {
            prefs.edit().remove("tour_after_lang").apply();
            maybeSetup();
        }
        discovery.start();
        AdbPair.start(this);                                          // Wireless debugging ports (mDNS)
        links.discover(() -> main.post(() -> onDevices(lastFound)));   // Samsung / LG TVs (SSDP) join the same list
        connectDevice();
        updater.resumed();                                           // back from "Install unknown apps": offer the update again
        if (BuildConfig.SELF_UPDATE) updater.checkDaily();             // quiet; speaks only if newer (GitHub build)
        main.post(poll);
        main.post(tick);
        probeDelay = PROBE_MIN;
        main.post(probe);
        watchNetwork(true);
    }

    @Override protected void onPause() {
        super.onPause();
        if (blocked) return;
        resumed = false;
        if (TvRemoteService.foregroundAtv == atv) TvRemoteService.foregroundAtv = null;
        atv.foreground(false);
        main.removeCallbacks(poll);
        main.removeCallbacks(tick);
        main.removeCallbacks(probe);
        watchNetwork(false);
        discovery.stop();
        if (dictation != null) dictation.cancel();
        holdUp(heldKey);
        if (mouseBox != null) mouseBox.show(false, null, adbOk());   // unplug the mouse from the TV
        if (fast != null) fast.show(false, null);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (blocked) { super.onDestroy(); return; }
        if (setupDlg != null) setupDlg.dismiss();  // comes back after the restart
        main.removeCallbacksAndMessages(null);    // pending polls, ticks and result posts
        super.onDestroy();
        cast.disconnect();
        atv.disconnect();
        fast.destroy();
        if (mouseBox != null) mouseBox.destroy();
        net.shutdownNow();
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            if (host != null && links.of(host) == null && !ir.handles(host)) cast.refresh();
            pollAdb();
            pollBehind();
            main.postDelayed(this, 1500);
        }
    };

    private int linkVolSeen = -1;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            Cast.Status v = view();
            if (v != null && v.hasMedia()) updateTimes();
            TvLink k = own();
            int lv = k == null ? -1 : k.volume(host);
            if (lv != linkVolSeen) { linkVolSeen = lv; sync(); }
            main.postDelayed(this, 500);
        }
    };

    // ================================================================ path to the TV (home Wi‑Fi or Tailscale)

    /** TCP connect to the remote's port (6466; 8009 for a Cast-only device): reachable or not,
     *  through the tailnet or not, and how long it took. On failure it retries with backoff
     *  (2 → 4 → … → 30 s); when the TV comes back, the remote and Cast reconnect. */
    private final Runnable probe = new Runnable() {
        @Override public void run() {
            main.removeCallbacks(this);
            if (!resumed) return;
            final String h = host;
            if (h == null || ir.handles(h)) { reachable = null; main.postDelayed(this, PROBE_OK); return; }   // IR: no path to measure
            bg(() -> {
                boolean tn = Tailnet.routedViaTailnet(h);
                TvLink k = links.of(h);
                long ms = k == null ? -1 : k.pingMs(h, 3000);        // the TV's own remote (LG)
                if (ms < 0 && (k == null || k == links.samsung)) {   // an LG has none of these ports: no 9 s more when it is off
                    ms = Tailnet.connectMs(h, 6466, 3000);
                    if (ms < 0) ms = Tailnet.connectMs(h, 8009, 3000);
                    if (ms < 0) ms = Tailnet.connectMs(h, 8001, 3000);   // a Samsung (Smart View)
                    if (ms < 0) ms = Tailnet.connectMs(h, 5555, 3000);   // only ADB (the remote service is off or down)
                }
                final long m = ms;
                main.post(() -> {
                    if (!h.equals(host)) { main.post(probe); return; }
                    boolean was = Boolean.TRUE.equals(reachable);
                    if (reachable == null || reachable != (m >= 0))
                        Diag.log("tv", (m >= 0 ? "answers in " + m + " ms" : "doesn't answer") + (tn ? " (tailnet)" : ""));
                    reachable = m >= 0;
                    viaTailnet = tn;
                    pathMs = m;
                    if (m >= 0) {
                        probeDelay = PROBE_OK;
                        if (!was) { connectDevice(); adbNext = 0; adbAutoAsked = false; atv.adopt(h); }   // back: reconnect now
                    } else probeDelay = Math.min(PROBE_MAX, Math.max(PROBE_MIN, probeDelay == PROBE_OK ? PROBE_MIN : probeDelay * 2));
                    sync();
                    main.postDelayed(probe, probeDelay);
                });
            });
        }
    };

    /** Wi‑Fi ↔ mobile data, Tailscale on or off: probe again at once instead of waiting. */
    private void watchNetwork(boolean on) {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return;
        try {
            if (on && netCb == null) {
                netCb = new android.net.ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(android.net.Network n) { kick(); }
                    @Override public void onLost(android.net.Network n) { kick(); }
                    @Override public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities c) { kick(); }
                    private void kick() { main.post(() -> { probeDelay = PROBE_MIN; main.removeCallbacks(probe); main.postDelayed(probe, 600); }); }
                };
                cm.registerDefaultNetworkCallback(netCb);
            } else if (!on && netCb != null) {
                cm.unregisterNetworkCallback(netCb);
                netCb = null;
            }
        } catch (Exception ignored) { netCb = null; }
    }

    private static final int LINK_UP = 0, LINK_CONNECTING = 1, LINK_OFFLINE = 2;

    /** One state for the dot, the title and the bar: up (a paired Android TV: its remote session
     *  on 6466, not just ADB on 5555), connecting, or offline. */
    private int linkState() {
        if (host == null) return LINK_CONNECTING;
        if (demo || ir.handles(host)) return LINK_UP;
        if (Boolean.FALSE.equals(reachable)) return LINK_OFFLINE;
        TvLink k = own();
        if (k != null) return samState.equals("ready") ? LINK_UP
                : samState.equals("error") || samState.equals("offline") || samState.equals("denied") ? LINK_OFFLINE : LINK_CONNECTING;
        if (atv.paired(host)) return atv.up(host) ? LINK_UP : LINK_CONNECTING;
        return reachable == null ? LINK_CONNECTING : LINK_UP;
    }

    /** The connection in words, for a tap on the TV's name and for screen readers; on screen it
     *  is only the dot: green — connected, red — the TV doesn't answer, grey — connecting. */
    private String pathLabel() {
        if (ir.handles(host)) return L.t("ИК");
        if (reachable == null) return L.t("Проверяю связь с ТВ…");
        if (!reachable) return offlineCause();
        if (linkState() == LINK_CONNECTING) return L.t("Подключаюсь…");
        if (linkState() == LINK_OFFLINE) return L.t("ТВ не отвечает");
        if (viaTailnet) return pathMs > 0 ? L.f("Связь с ТВ через Tailscale · %d мс", pathMs) : L.t("Связь с ТВ через Tailscale");
        return L.t("Связь с ТВ есть");
    }

    // ================================================================ LIVE

    /** The TV screen on the phone (LiveActivity, scrcpy over ADB). Needs ADB on the TV. */
    private void openLive() {
        if (host == null) { showError(L.t("Устройство не выбрано")); return; }
        if (noAdbHere()) return;
        if (!demo && !"ok".equals(Adb.lastState)) {
            needAdb(L.t("Для LIVE нужна отладка на ТВ."));                // the person is looking: ask the TV now
            return;
        }
        try {
            startActivity(new Intent().setClassName(this, "app.fling.LiveActivity")
                    .putExtra("host", host).putExtra("port", 5555).putExtra("demo", demo));
        } catch (Exception e) { showError(e.getMessage()); }
    }

    /** The gamepad screen: it needs ADB, like LIVE (the pad is plugged into the TV over it). */
    private void openGamepad() {
        if (host == null) { showError(L.t("Устройство не выбрано")); return; }
        if (noAdbHere()) return;
        if (!demo && !"ok".equals(Adb.lastState)) {
            needAdb(L.t("Геймпад работает через отладку по Wi‑Fi."));
            return;
        }
        try {
            startActivity(new Intent().setClassName(this, "app.fling.GamepadActivity")
                    .putExtra("host", host).putExtra("port", 5555).putExtra("demo", demo));
        } catch (Exception e) { showError(e.getMessage()); }
    }

    private final Map<String, String> arts = new HashMap<>();

    /** Cast sessions from the YouTube app carry a title but no artwork: find it by title. */
    private String artFor(String title, String artist) {
        if (title == null) return null;
        final String key = title + "|" + artist;
        if (arts.containsKey(key)) return arts.get(key);
        arts.put(key, null);
        bg(() -> {
            String[] r = adb.lookup(title, artist);
            if (r != null) main.post(() -> { arts.put(key, "https://img.youtube.com/vi/" + r[0] + "/hqdefault.jpg"); sync(); });
        });
        return null;
    }

    private long adbNext;

    /** "topResumedActivity=ActivityRecord{… u0 com.netflix.ninja/.MainActivity …}" → the package. */
    private static final Pattern TOP_APP = Pattern.compile("u0 ([A-Za-z][\\w.]*)/");

    /** TVs whose Wireless debugging was looked at in this run (turned on once if it was off). */
    private final java.util.Set<String> wifiDebugChecked = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A shell command on the TV: over the open fast channel's link when it is up (no new
     *  connection, no new handshake for the TV's weak CPU), else over a new ADB connection. */
    private String sh(String h, String cmd) throws Exception {
        String r = fast.run(h, cmd, 60000);
        return r != null ? r : adb.shell(h, cmd);
    }

    /** Polls in a row that changed nothing: the next one comes later (3 → 6 → 10 s). */
    private int adbSame;
    private String adbLast;
    private static final Pattern VOL = Pattern.compile("volume is (\\d+) in range \\[0\\.\\.(\\d+)\\]");

    /** What the TV plays, the app in front and its volume: one shell command, every 3 s while
     *  something changes, up to every 10 s while nothing does; only while the app is on screen. */
    private void pollAdb() {
        final String h = host;
        long now = SystemClock.elapsedRealtime();
        if (h == null || ir.handles(h) || links.of(h) != null || adbBusy || now < adbNext) return;   // Samsung, LG, IR: no ADB there
        // Skip IPv6 hosts — ADB/Cast on the TV are used over IPv4 here
        if (h.indexOf(':') >= 0) return;
        if (adbNext == 0) adbSame = 0;                                // asked for now: something happened
        adbBusy = true;
        // a long quiet period after a refused / closed link (below)
        adbNext = now + (adbSame < 3 ? 3000 : adbSame < 8 ? 6000 : 10000);
        final boolean wifiCheck = !wifiDebugChecked.contains(h);
        bg(() -> {
            Cast.Status r = null;
            String top = null, sig = null;
            try {
                StringBuilder cmd = new StringBuilder();
                if (wifiCheck)            // a second way in: Wireless debugging takes this key without a code, and survives a closed 5555 after a reboot
                    cmd.append("[ \"$(settings get global adb_wifi_enabled)\" = 0 ] && settings put global adb_wifi_enabled 1; ");
                cmd.append(Adb.NOW_PLAYING)
                        // the app in front, as the TV's activity manager says: the remote's IME report can be stale
                        .append("; echo __TOP__; dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'")
                        .append("; echo __VOL__; cmd media_session volume --stream 3 --get");
                String out = sh(h, cmd.toString());
                int ti = out.indexOf("__TOP__"), vi = out.indexOf("__VOL__");
                if (ti < 0 || vi < ti) throw new java.io.IOException("no output");
                if (wifiCheck) wifiDebugChecked.add(h);
                r = adb.nowPlayingFrom(out.substring(0, ti));
                java.util.regex.Matcher tm = TOP_APP.matcher(out.substring(ti, vi));
                if (tm.find()) top = tm.group(1);
                java.util.regex.Matcher vm = VOL.matcher(out.substring(vi));
                if (vm.find()) {
                    tvVol = Integer.parseInt(vm.group(1)); tvVolMax = Integer.parseInt(vm.group(2));
                    if (tvVol < tvVolMax && volFixed(h)) {           // the level moves after all: a slider again
                        prefs.edit().remove("vol_fixed_" + h).apply();
                        Diag.log("vol", h + ": level moves (" + tvVol + " of " + tvVolMax + "), slider back");
                    }
                }
                sig = r.state + "|" + r.title + "|" + r.appId + "|" + top + "|" + tvVol;
                TvKeyboard.restoreIfLeft(this, adb, h, 5555);   // Flingport's TV keyboard left on the TV: undo (rarely anything to do)
            } catch (Exception e) {
                // ADB off, or waiting for "Allow debugging": do NOT keep re-prompting the TV
                if ("unauthorized".equals(Adb.lastState))
                    adbNext = SystemClock.elapsedRealtime() + 300000;   // 5 min
                else if ("closed".equals(Adb.lastState))
                    adbNext = SystemClock.elapsedRealtime() + 120000;   // 2 min
            }
            if (r != null && r.hasMedia()) {
                String app = appName(r.appId);
                r.appName = app;
                r.subtitle = r.subtitle != null ? (app != null ? r.subtitle + " · " + app : r.subtitle) : app;
            }
            final Cast.Status res = r;
            final String front = top, seen = sig;
            main.post(() -> {
                adbBusy = false;
                if (!h.equals(host)) return;
                if (seen != null && seen.equals(adbLast)) adbSame++;
                else { adbSame = 0; adbLast = seen; }
                if ("ok".equals(Adb.lastState) && !h.equals(prefs.getString("adb_ok", null)))
                    prefs.edit().putString("adb_ok", h).apply();          // the next start opens the fast channel at once
                // debugging worked on this TV before and now it is refused: ask once by itself
                if ("unauthorized".equals(Adb.lastState) && h.equals(prefs.getString("adb_ok", null))
                        && !adbAutoAsked && resumed && askUntil == 0 && setupDlg == null && !demo) {
                    adbAutoAsked = true;
                    Diag.log("adb", "worked before, refused now: asking the TV again");
                    askTvAccess(L.t("ТВ снова спрашивает разрешение на отладку."));
                }
                if (res != null || !"ok".equals(Adb.lastState)) adbSt = res;
                if (front != null && !front.equals(tvApp)) {
                    tvApp = front;
                    TvRemoteService.now(this, tvApp, tvOn);
                }
                if ("ok".equals(Adb.lastState)) {
                    fetchTileIcons(apps());                               // ADB is up: the tiles' icons, once
                    if (!tilesChecked.contains(h)) bg(() -> checkTiles(h));   // and only apps the TV has
                }
                sync();
            });
        });
    }

    private boolean inQueue() {
        Cast.Status v = view();
        return v != null && CastService.queue.size() > 1 && CastService.queueIndex(v.contentId) >= 0;
    }

    private void connectDevice() {
        if (host == null || ir.handles(host)) return;                 // IR: nothing to connect to
        if (links.of(host) == null) cast.connect(host);   // a TV with its own remote has no Cast receiver
        atv.connect(host);
    }

    private boolean isSamsung() { return sam.handles(host); }

    /** The TV's own remote (Samsung, LG webOS) for the chosen TV, or null (Android TV, Cast). */
    private TvLink own() { return host == null ? null : links.of(host); }

    /** A feature that needs ADB on a TV that has none (Samsung, LG): say so, and nothing goes
     *  to its address. */
    private boolean noAdbHere() {
        if (own() == null) return false;
        showError(L.t("Только для Android TV"));
        return true;
    }

    @Override public void onLink(TvLink link, String state, String message) {
        Diag.log(link.id(), state + (message == null || message.isEmpty() ? "" : ": " + message));
        main.post(() -> {
            if (link != own() && tva.drives(link)) {                  // the TV behind the box: only its volume matters here
                if ("volume".equals(state)) sync();
                else if ("waiting".equals(state) && message != null && !message.isEmpty()) say(message);
                return;
            }
            if ("apps".equals(state)) { if (link == own()) buildApps(); return; }
            if ("volume".equals(state)) { if (link == own()) sync(); return; }
            if (!"info".equals(state)) samState = state;
            if (message != null && !message.isEmpty()) {
                final String h = host;
                Object[] again = fix(L.t("Спросить ещё раз"), () -> { if (h == null) return; samState = ""; link.ask(h); sync(); });
                if (state.equals("waiting") || state.equals("info")) say(message);
                else if (state.equals("denied")) showError(message, again);
                else if (state.equals("error"))                          // the TV asked nothing or dropped the link
                    showBgError(message, message.equals(L.t("ТВ не ответил на запрос разрешения.")) ? again
                            : fix(L.t("Переподключить"), () -> { if (h != null) link.connect(h); }));
                // offline: the status line says it
            }
            if (state.equals("ready") && (linkError(lastNotice) || !noticeUser)) hideNotice.run();
            sync();
        });
    }

    private boolean paired() { return demo || atv.paired(host); }

    /** The TV the chosen box is plugged into (its CEC says so), or null. */
    private String behind() { return ir.handles(host) ? null : tva.tv(host, prefs.getBoolean("tv_behind", true)); }

    private long behindNext;

    /** The devices the sound goes through and the one that sets its loudness (AudioChain), from
     *  what is known now: the device's own level, the box's HDMI-CEC (TvAudio), the TV and the
     *  receiver found on the network. Quick: nothing is asked here. */
    private AudioChain chain() {
        final String h = host;
        AudioChain.Facts f = new AudioChain.Facts();
        f.selfName = deviceName(h);
        TvLink k = own();
        if (k != null) {                                             // a network TV itself (LG, Samsung, …)
            f.direct = true;
            f.selfLevel = k.volume(h);
            f.selfMax = 100;
            chainFacts = f;
            return AudioChain.decide(f);
        }
        int[] av = atv.volume(h);                                    // the remote session's, when there's no ADB
        if (tvVolMax > 0 && tvVol >= 0) { f.selfLevel = tvVol; f.selfMax = tvVolMax; }
        else if (av != null) { f.selfLevel = av[0]; f.selfMax = av[1]; }
        TvAudioProto.Cec c = tva.cec(h);
        boolean on = prefs.getBoolean("tv_behind", true);
        f.selfIsTv = c.type == 0;
        // a box that passes its volume keys on over HDMI-CEC keeps its own level at the top; the
        // box says so (desktop's cec_forwarding), else the old sign: keys went out, the level stayed
        f.selfFixed = !f.selfIsTv && (c.forwards != null ? c.forwards : volFixed(h));
        String tv = on ? behind() : null;
        f.tv = tv != null || c.tv;
        f.tvHost = tv;
        f.tvLevel = tv != null && tva.known(tv) ? tva.level(tv) : -1;
        f.tvName = tvName(tv, c);
        f.avr = c.avr;
        f.avrActive = c.avrActive;
        f.avrName = avrName(c);
        String ar = on ? tva.avr(h) : null;
        f.avrHost = ar;
        f.avrLevel = ar != null && tva.known(ar) ? tva.level(ar) : -1;
        chainFacts = f;
        return AudioChain.decide(f);
    }

    /** The TV's name: its network name, else what it calls itself over HDMI-CEC, else its maker. */
    private String tvName(String tv, TvAudioProto.Cec c) {
        if (tv != null) {
            String n = deviceName(tv);
            if (!n.equals(tv)) return n;
            if (tva.name(tv) != null) return plainName(tva.name(tv));
        }
        if (!TvAudioProto.plainName(c.tvName)) return c.tvName;
        String b = brand(c.tvVendor == null ? null : TvAudioProto.kind(c.tvVendor));
        return b == null ? L.t("Телевизор") : L.f("Телевизор %s", b);
    }

    /** The receiver's / soundbar's name over HDMI-CEC, else its maker. */
    private String avrName(TvAudioProto.Cec c) {
        if (!TvAudioProto.plainName(c.avrName)) return c.avrName;
        String b = brand(TvAudioProto.avrBrand(c.avrVendor));
        return b == null ? L.t("Звуковая система") : L.f("Звуковая система %s", b);
    }

    private static String brand(String w) {
        if (w == null || w.isEmpty()) return null;
        return w.equals("lg") ? "LG" : w.equals("harman") ? "Harman Kardon" : Character.toUpperCase(w.charAt(0)) + w.substring(1);
    }

    /** The main volume's own network remote (the TV, the receiver behind a box), or null: the
     *  keys go to the device on screen (it may pass them on over HDMI-CEC). */
    private String volNet() {
        if (host == null || own() != null || ir.handles(host)) return null;
        AudioChain.Hop m = chain().main;
        return m != null && m.via == AudioChain.VIA_NET ? m.host : null;
    }

    /** `h` is a device of the chain reached over the network: its level may be walked. */
    private boolean netHop(String h) {
        if (h == null || own() != null) return false;
        for (AudioChain.Hop o : chain().hops) if (o.via == AudioChain.VIA_NET && h.equals(o.host)) return true;
        return false;
    }

    /** A slider (0–100) of the chain moved: to that device. */
    private void setLevel(AudioChain.Hop hop, int pct) {
        if (hop.via == AudioChain.VIA_NET) { walkBehind(hop.host, pct); return; }   // at once, else key by key
        volPending = pct;
        main.removeCallbacks(sendVolume);
        main.postDelayed(sendVolume, 180);
    }

    /** A slider of this hop is being moved or walked: not set from an older level. */
    private boolean moving(AudioChain.Hop hop) {
        return hop.via == AudioChain.VIA_NET ? behindSetting || behindWant >= 0 : volPending >= 0 || atvWalking;
    }

    /** Slider 0–100 → 0.5×…2× (50 = 1×). */
    static final int SENS_DEFAULT = 30;

    static float sensOf(int v) { return (float) (0.5 * Math.pow(4, v / 100.0)); }

    /** A device's name as it calls itself (the TV list, Samsung's list), else its address. */
    private String deviceName(String h) {
        if (h == null) return "";
        for (Discovery.Device d : devices) if (d.host.equals(h)) return plainName(d.name);
        for (Discovery.Device d : links.known()) if (d.host.equals(h)) return plainName(d.name);
        return h.equals(host) && devName != null ? plainName(devName) : h;
    }

    /** A Samsung calls itself "[TV] Samsung Q80 (55)": show "Samsung Q80 (55)". */
    static String plainName(String n) {
        return n == null ? "" : n.replaceFirst("^\\[TV\\]\\s*", "").trim();
    }

    /** Only a changed text: setting it again restarts a running (marquee) line. */
    private static void setIfNew(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }

    /** One volume block: the device's name over its slider, the number at the end. */
    private View volSliderRow(TextView label, Ui.Slider s, TextView num, boolean mute) {
        LinearLayout col = ui.col();
        col.setPadding(ui.dp(6), ui.dp(4), ui.dp(6), 0);
        label.setSingleLine(true);                                  // the device's own name, whole width; too long: "…"
        label.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(label, Ui.lp(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout r = ui.row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(r, Ui.lp(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (mute) {                                                 // the main line replaces the − 🔇 + keys: it keeps mute
            View m = ui.key("spk_slash", null, 44, false, v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); tvKey(Atv.MUTE); });
            m.setContentDescription(L.t("Без звука"));
            volHold(m, Atv.MUTE);
            r.addView(m, ui.margins(Ui.lp(ui.dp(44), ui.dp(44)), 0, 0, 10, 0));
        }
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, ui.dp(40), 1f);
        sp.setMargins(0, 0, ui.dp(8), 0);
        r.addView(s, sp);
        num.setFontFeatureSettings("tnum");
        num.setMinWidth(ui.dp(26));
        num.setGravity(Gravity.END);
        r.addView(num);
        return col;
    }

    /** The TV behind the box to `target` (0-100): a key at a time, reading the level back
     *  (the TV drops keys sent faster, and refuses a level set directly while HDMI plays). */
    /** The slider: the Samsung's level set at once over UPnP (the last value wins); only if the TV
     *  refuses that, key by key. A long walk of keys could stop halfway, and stray keys landed
     *  in the TV's menu and opened apps. */
    private volatile int behindSet = -1;
    private boolean behindSetting;

    private void walkBehind(String tv, int target) {
        behindSet = target;
        if (behindSetting) return;
        behindSetting = true;
        bg(() -> {
            boolean ok = true;
            int sent = -1;
            while (ok && behindSet != sent) {                        // the slider may have moved meanwhile
                sent = behindSet;
                ok = tva.set(tv, sent);
            }
            final boolean done = ok;
            final int last = sent;
            main.post(() -> {
                behindSetting = false;
                if (done) { sync(); return; }
                walkKeys(tv, last);
            });
        });
    }

    private void walkKeys(String tv, int target) {
        boolean idle = behindWant < 0;
        behindWant = target;
        behindSteps = 2 * Math.abs(target - Math.max(0, tva.level(tv))) + 6;
        if (idle) stepBehind(tv);
    }

    private void stepBehind(String tv) {
        if (behindWant < 0) return;
        bg(() -> {
            boolean ok = tva.read(tv);
            main.post(() -> {
                if (behindWant < 0) return;
                if (!ok || tva.level(tv) == behindWant || --behindSteps <= 0 || !netHop(tv)) {
                    behindWant = -1;
                    sync();
                    return;
                }
                // a key at a time, only on an open link: keys held while it reopens would all
                // land at once and overshoot
                if (tva.ready(tv)) tva.key(tv, behindWant > tva.level(tv) ? Atv.VOL_UP : Atv.VOL_DOWN);
                else tva.keep(tv);
                main.postDelayed(() -> stepBehind(tv), 300);
            });
        });
    }

    /** Every 3 s: the box's HDMI-CEC (read again every minute: a receiver switched on, the box's
     *  forwarding changed), the TV and the receiver found on the network for it and their levels;
     *  keeps the TV's remote open. */
    private void pollBehind() {
        final String box = host;
        long now = SystemClock.elapsedRealtime();
        if (box == null || now < behindNext || links.of(box) != null || ir.handles(box)) return;
        behindNext = now + 3000;
        final boolean probe = adbOk() && tva.wantsProbe(box);
        final boolean on = prefs.getBoolean("tv_behind", true);
        if (!probe && behind() == null && tva.avr(box) == null && !tva.needsFind(box, on) && !(on && tva.needsFindAvr(box))) return;
        bg(() -> {
            if (probe) tva.probe(adb, box);
            if (tva.needsFind(box, on)) tva.find(box);              // another maker's TV: which one, once
            if (on && tva.needsFindAvr(box)) tva.findAvr(box);      // the receiver, when it answers on the network
            String tv = behind(), ar = on ? tva.avr(box) : null;
            boolean up = tv != null && tva.read(tv);
            if (ar != null) tva.read(ar);
            main.post(() -> {
                // the TV's remote stays open while this screen shows: ready for the first key
                // (Samsung reopens it itself, and asks "Allow?" again only without a token)
                if (up && box.equals(host) && resumed) tva.keep(tv);
                sync();
            });
        });
    }

    /** A remote key: the paired remote (or Samsung's own), else `input keyevent` over ADB — so the
     *  buttons keep working while the phone isn't paired, as the notification's do. */
    private void tvKey(int code) {
        final String h = host;
        if (h == null) return;
        if (ir.handles(h)) { ir.key(h, code); return; }            // an IR TV: the phone's emitter
        if (code == Atv.VOL_UP || code == Atv.VOL_DOWN || code == Atv.MUTE) {
            String to = volNet();                                   // the TV / receiver behind a box: its own volume
            if (to != null) { tva.key(to, code); behindNext = 0; main.postDelayed(this::pollBehind, 450); return; }
        }
        if (adbSame > 0) { adbSame = 0; adbNext = Math.min(adbNext, SystemClock.elapsedRealtime() + 1500); }   // it may change what's on
        if (fast.tap(h, code)) return;                              // the open debugging channel: fastest
        if (atv.paired(h) || !"ok".equals(Adb.lastState)) { atv.key(h, code); return; }
        bg(() -> {
            try { adb.shell(h, "input keyevent " + code); }
            catch (Exception e) { main.post(() -> showError(L.t("Нет соединения с ТВ"))); }
        });
    }

    /** Text to the TV's focused field: the open channel (plain ASCII), else the paired remote
     *  (any text), else `input text` over ADB (plain ASCII). One way per text. */
    /** What the TV's field holds from the phone's type field, for letter-by-letter typing. */
    private String typedSent = "";
    private boolean typeClearing;
    private final Runnable typeFlush = () -> { if (typeEdit != null) liveType(typeEdit.getText().toString()); };

    /** The phone's field changed: the TV follows, letter by letter. */
    private void liveType(String now) {
        final String h = host;
        if (h == null || now.equals(typedSent)) return;
        // only the change goes: a TV adds what it is sent to its field (sending the whole field each
        // time made "c", "ca", "cat" into "ccacat"), so Del for each removed character, then the new ones
        int p = 0, max = Math.min(now.length(), typedSent.length());
        while (p < max && now.charAt(p) == typedSent.charAt(p)) p++;
        if (p > 0 && Character.isHighSurrogate(now.charAt(p - 1))) p--;
        int del = typedSent.codePointCount(p, typedSent.length());
        for (int i = 0; i < del; i++) tvKey(android.view.KeyEvent.KEYCODE_DEL);   // Atv codes are Android key codes
        String add = now.substring(p);
        if (!add.isEmpty()) typeOnTv(add);
        typedSent = now;
    }

    private void typeOnTv(String t) {
        final String h = host;
        if (h == null) return;
        if (fast.text(h, t)) return;
        if (atv.paired(h) || own() != null || !adbOk() || !t.matches("[\\x20-\\x7E]+")) { atv.text(h, t); return; }
        final String arg = "'" + t.replace(" ", "%s").replace("'", "'\\''") + "'";   // input text: %s is a space
        bg(() -> {
            try { sh(h, "input text " + arg); }
            catch (Exception e) { main.post(() -> showError(L.t("Нет соединения с ТВ"))); }
        });
    }

    // ================================================================ callbacks (background threads)

    @Override public void onStatus(Cast.Status s) {
        final Cast.Status c = s == null ? null : s.copy();
        main.post(() -> { st = c; sync(); });
    }

    @Override public void onError(String message) {
        if (demo) return;                                           // the demo TV has no network
        main.post(() -> {
            String m = human(message);
            if (adbOk() && Boolean.TRUE.equals(reachable) && linkDown(m)) {   // ADB still drives the TV
                Diag.log("tv", "remote link: " + m + " (ADB works)");
                return;
            }
            showError(precise(m));
        });
    }

    /** The remote's own reconnect was refused (no key pressed): shown, but not over a real error. */
    @Override public void onTrouble(String message) {
        if (demo) return;
        main.post(() -> showBgError(precise(human(message))));
    }

    private static boolean linkDown(String m) {
        return L.t("Не удалось связаться с ТВ. Он включён и в той же сети Wi‑Fi или Tailscale?").equals(m)
                || L.t("ТВ не отвечает.").equals(m);
    }

    /** A socket's own words ("connection closed", "Connection reset", "timeout") say nothing to a
     *  person: the TV dropped the link, and Flingport connects again by itself. */
    private static String human(String m) {
        if (m == null) return null;
        String l = m.toLowerCase(Locale.ROOT);
        if (l.equals("connection closed") || l.contains("connection reset") || l.contains("broken pipe")
                || l.contains("socket closed") || l.equals("eof")) return L.t("Связь с ТВ прервалась — подключаюсь снова.");
        if (l.contains("timed out") || l.contains("timeout")) return L.t("ТВ не ответил вовремя — подключаюсь снова.");
        if (l.contains("refused")) return L.t("ТВ не принял подключение. Он включён?");
        return m;
    }

    /** Why the TV can't be reached, as far as the phone can tell. */
    private String offlineCause() { return precise(L.t("ТВ не отвечает.")); }

    /** "Couldn't reach the TV" → the actual cause, when the phone can tell. */
    private String precise(String m) {
        if (m == null || host == null) return m;
        if (!m.equals(L.t("Не удалось связаться с ТВ. Он включён и в той же сети Wi‑Fi или Tailscale?"))
                && !m.equals(L.t("ТВ не отвечает."))) return m;
        if (Boolean.TRUE.equals(reachable)) return m;               // the TV answers: the network isn't the cause
        if (Tailnet.isTailnetHost(host)) return L.t("ТВ не отвечает через Tailscale.");
        try {
            byte[] tv = java.net.InetAddress.getByName(host).getAddress();   // a numeric address: no lookup
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            boolean wifi = false;
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || !(nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))) continue;
                wifi = true;
                android.net.LinkProperties lp = cm.getLinkProperties(n);
                if (lp == null) continue;
                for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                    byte[] me = la.getAddress().getAddress();
                    if (me.length != tv.length) continue;
                    int bits = la.getPrefixLength();
                    boolean same = true;
                    for (int i = 0; i < bits && same; i++)
                        same = ((me[i / 8] >> (7 - i % 8)) & 1) == ((tv[i / 8] >> (7 - i % 8)) & 1);
                    if (same) return L.t("ТВ не отвечает: выключен или спит.");   // same network: it's the TV
                }
            }
            return wifi ? L.t("Телефон и ТВ в разных сетях Wi‑Fi.") : L.t("Телефон не подключён к Wi‑Fi.");
        } catch (Exception e) { return m; }
    }

    /** The remote or Cast couldn't (re)connect on its own: check the TV at once, the status line shows it. */
    @Override public void onOffline(String message) { Diag.log("tv", "offline: " + message); main.post(() -> { if (resumed) { main.removeCallbacks(probe); main.post(probe); } }); }

    @Override public void onPower(Boolean on) { main.post(() -> { tvOn = on; sync(); TvRemoteService.now(this, tvApp, tvOn); }); }

    @Override public void onApp(String pkg) {
        main.post(() -> {
            tvApp = pkg;
            sawApp(pkg);
            sync();
            TvRemoteService.now(this, tvApp, tvOn);
            if ("ok".equals(Adb.lastState) && helperAllowed()) TvIcons.learn(this, adb, host, pkg, () -> main.post(this::sync));   // its real name
        });
    }

    @Override public void onPairing(String state, String message) {
        Diag.log("pair", state + (message == null || message.isEmpty() ? "" : ": " + message));
        main.post(() -> {
            pairState = state;
            pairMsg = message == null ? "" : message;
            if (state.equals("idle") && paired()) { pinEdit.setText(""); hideNotice.run(); }
            if (state.equals("pin") && !pairMsg.isEmpty() && pinEdit != null) { pinEdit.requestFocus(); pinEdit.selectAll(); }   // a wrong code: typed over at once
            sync();
        });
    }

    @Override public void onDevices(List<Discovery.Device> list) {
        main.post(() -> {
            lastFound = new ArrayList<>(list);
            devices = withManual(list);   // discovered TVs + the ones the user added by IP
            DevicePicker.changed();
            {
                for (Discovery.Device d : devices) if (d.host.equals(host)) devName = displayName(d);   // refresh shown name
                sync();
            }
        });
    }

    /** TV screenshot over ADB → Pictures/Fling, then shown full-screen. */
    private void tvScreenshot() {
        final String h = host;
        if (h == null) { showError(L.t("Устройство не выбрано")); return; }
        if (noAdbHere()) return;
        say(L.t("Делаю снимок экрана ТВ…"));
        bg(() -> {
            try {
                byte[] png = adb.shellBytes(h, "exec:screencap -p");
                if (png.length < 8 || (png[0] & 0xFF) != 0x89 || png[1] != 'P') throw new java.io.IOException("no image");
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
                android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(bmp, 48, 27, true);
                int max = 0;
                for (int x = 0; x < 48; x++) for (int y = 0; y < 27; y++) {
                    int c = small.getPixel(x, y);
                    max = Math.max(max, Math.max(android.graphics.Color.red(c), Math.max(android.graphics.Color.green(c), android.graphics.Color.blue(c))));
                }
                final boolean black = max < 8;
                // shown first; saved only on "Save" (back / a tap outside just closes it)
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;   // Back pressed during the capture
                    android.widget.ImageView iv = new android.widget.ImageView(this);
                    iv.setImageBitmap(bmp);
                    iv.setAdjustViewBounds(true);
                    iv.setClipToOutline(true);                     // the picture's corners follow the card's
                    iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                        @Override public void getOutline(View v, android.graphics.Outline o) {
                            o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), ui.dp(12));
                        }
                    });
                    ui.ask(this, L.t("Снимок экрана ТВ"),
                            black ? L.t("Снимок чёрный: видео защищено от снимков (DRM у YouTube/Netflix). Меню и главный экран ТВ снимаются нормально.") : null,
                            iv, new String[]{L.t("Сохранить")}, new Runnable[]{() -> saveScreenshot(png)});
                    hideNotice.run();
                });
            } catch (Exception e) {
                String st = Adb.lastState;
                main.post(() -> {
                    if ("unauthorized".equals(st) || "closed".equals(st)) needAdb(L.t("Для снимка нужна отладка на ТВ."));
                    else showError(L.t("Снимок экрана не получился: ") + e.getMessage(), fix(L.t("Повторить"), this::tvScreenshot));
                });
            }
        });
    }

    /** The TV screenshot into the phone's own screenshots folder — where its own screenshots
     *  go: DCIM/Screenshots on Samsung, Pictures/Screenshots elsewhere. */
    private void saveScreenshot(byte[] png) {
        bg(() -> {
            String dir = new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DCIM), "Screenshots").isDirectory()
                    ? "DCIM/Screenshots" : "Pictures/Screenshots";
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                    new java.text.SimpleDateFormat("'Screenshot_'yyyyMMdd-HHmmss'_TV.png'", java.util.Locale.US).format(new java.util.Date()));
            cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= 29) cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, dir);
            boolean ok = false;
            try {
                android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) try (java.io.OutputStream o = getContentResolver().openOutputStream(uri)) { o.write(png); ok = true; }
            } catch (Exception ignored) {}   // Android 8–9 without the storage permission
            final boolean saved = ok;
            main.post(() -> { if (saved) say(L.t("Снимок сохранён в «Скриншоты»")); else showError(L.t("Не удалось сохранить снимок")); });
        });
    }

    // ---------------------------------------------------------------- messages
    // One line at the bottom of the screen, over the content and above the navigation bar, so it
    // is seen wherever the page is scrolled: say() for progress and confirmations (neutral, short),
    // showError() for a failed action (red, stays longer). Tap to dismiss. The TV being off or away
    // is not a message: the status line under the title shows it (onOffline).

    private void say(String m) { notice(m, false, null, false); }

    private void showError(String m) { showError(m, fixFor(m)); }

    /** An error with its repair: the bar's buttons {label, action, label, action…}; null: none. */
    private void showError(String m, Object[] fix) {
        if (m == null || demo) { hideNotice.run(); return; }        // the demo TV: no network, no errors
        if (DevicePicker.error(m)) return;                // the chooser is open: say it there
        notice(m, true, fix, false);
    }

    /** Not from a tap (a link that dropped by itself): never over an error the person caused. */
    private void showBgError(String m) { showBgError(m, fixFor(m)); }

    private void showBgError(String m, Object[] fix) {
        if (m == null || demo) return;
        if (userErrorUp()) { Diag.log("ui", "background error kept quiet: " + m); return; }
        notice(m, true, fix, true);
    }

    private static Object[] fix(String label, Runnable r) { return new Object[]{label, r}; }
    private static Object[] fix(String l1, Runnable r1, String l2, Runnable r2) { return new Object[]{l1, r1, l2, r2}; }

    /** Errors about the link to the TV: "Переподключить" repairs them, and a link that is up again hides them. */
    private static final String[] LINK_ERRORS = {
            "Нет соединения с ТВ", "ТВ не отвечает.", "Не удалось связаться с ТВ. Он включён и в той же сети Wi‑Fi или Tailscale?",
            "Связь с ТВ прервалась — подключаюсь снова.", "ТВ не ответил вовремя — подключаюсь снова.",
            "ТВ не принял подключение. Он включён?", "Соединение с ТВ потеряно.", "ТВ не отвечает", "ТВ не отвечает: выключен или спит.",
            "ТВ не отвечает через Tailscale.", "ТВ не принимает пульт."};

    private static boolean linkError(String m) {
        if (m == null) return false;
        for (String x : LINK_ERRORS) if (L.t(x).equals(m)) return true;
        return false;
    }

    /** The repair for an error, by its words: the bar's button. null: there is nothing to press. */
    private Object[] fixFor(String m) {
        if (m == null) return null;
        if (m.equals(L.t("Устройство не выбрано")) || m.equals(L.t("Телевизор ещё не найден.")))
            return fix(L.t("Выбрать ТВ"), this::openPicker);
        if (host == null || demo) return null;
        if (m.equals(L.t("ТВ не принимает пульт.")))
            return fix(L.t("Повторить"), this::reconnect, L.t("Связать заново"), this::pairAgain);
        if (m.equals(L.t("Телевизор больше не доверяет этому телефону — свяжите его с ТВ заново.")))
            return fix(L.t("Связать заново"), this::pairAgain);
        if (m.equals(L.t("Телефон не подключён к Wi‑Fi.")) || m.equals(L.t("Телефон и ТВ в разных сетях Wi‑Fi.")))
            return fix("Wi‑Fi", this::openWifi);
        if (m.equals(L.t("ТВ не отвечает: выключен или спит.")) || m.equals(L.t("ТВ не отвечает через Tailscale.")))
            return fix(L.t("Повторить"), this::reconnect);
        if (linkError(m)) return fix(L.t("Переподключить"), this::reconnect);
        return null;
    }

    /** "Переподключить": the remote and Cast again from the start, the TV checked at once. */
    private void reconnect() {
        if (host == null) { openPicker(); return; }
        if (ir.handles(host)) return;
        atv.reconnect(host);
        if (links.of(host) == null) cast.connect(host);
        adbNext = 0; pollAdb();
        probeDelay = PROBE_MIN; main.removeCallbacks(probe); main.post(probe);
        connectingSince = SystemClock.elapsedRealtime();            // the button comes back only after 5 s more
        sync();
    }

    /** "Связать заново": a new code on the TV, typed here; the old pairing counts until it works. */
    private void pairAgain() {
        if (host == null) { openPicker(); return; }
        TvLink k = own();
        if (k != null) { samState = ""; k.ask(host); sync(); return; }
        atv.startPairing(host);
        if (scroll != null && tvCard != null) scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, tvCard.getTop() - ui.dp(12))));
    }

    /** The phone's Wi‑Fi: the quick panel (Android 10+), else the Wi‑Fi settings. */
    private void openWifi() {
        try {
            startActivity(new Intent(Build.VERSION.SDK_INT >= 29 ? android.provider.Settings.Panel.ACTION_WIFI : android.provider.Settings.ACTION_WIFI_SETTINGS));
        } catch (Exception e) {
            try { startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)); } catch (Exception ignored) {}
        }
    }

    /** The repair when debugging is missing: ask the TV again, right here. Only when debugging is
     *  off in the TV's own menus (nothing to ask) also the way there, First steps at that step. */
    private Object[] adbFix() {
        String st = Adb.lastState;
        Runnable ask = () -> askTvAccess(null);
        if ("closed".equals(st) || "unpaired".equals(st))
            return fix(L.t("Спросить на ТВ"), ask, L.t("Как включить"), () -> { if (setupDlg == null) showSetup(SETUP_ADB); });
        return fix(L.t("Спросить на ТВ"), ask);
    }

    /** A feature needs debugging: ask the TV for it at once (the bar counts down), unless it is
     *  off in the TV's menus — then the error with its buttons. */
    private void needAdb(String why) {
        String st = Adb.lastState;
        if (host == null) { showError(L.t("Устройство не выбрано")); return; }
        if ("closed".equals(st) || "unpaired".equals(st)) showError(why, adbFix());
        else askTvAccess(why);
    }

    private static final long ASK_MS = 90_000;                      // as long as Adb waits for the answer
    private long askUntil;
    private String askWhy;
    private boolean askSawPrompt, adbAutoAsked;

    /** "Allow debugging?" on the TV now; the bar says so with a countdown, and offers the same
     *  button again if nobody answered or it was refused. */
    private void askTvAccess(String why) {
        final String h = host;
        if (h == null || demo) return;
        askWhy = why;
        askUntil = SystemClock.elapsedRealtime() + ASK_MS;
        askSawPrompt = false;
        adb.promptNow(h);
        Adb.lastState = "?";
        adbNext = 0; pollAdb();
        main.removeCallbacks(askTick);
        notice(askLine(ASK_MS), false, fix(L.t("Спросить ещё раз"), () -> askTvAccess(why)), false);
        main.postDelayed(askTick, 1000);
    }

    private String askLine(long left) {
        long sec = Math.max(0, left / 1000);
        String l = L.t("На ТВ: «Разрешить отладку?» → «Всегда разрешать» → «Разрешить».")
                + String.format(Locale.ROOT, "  %d:%02d", sec / 60, sec % 60);
        return askWhy == null ? l : askWhy + "\n" + l;
    }

    private final Runnable askTick = new Runnable() {
        @Override public void run() {
            if (destroyed || askUntil == 0) return;
            long left = askUntil - SystemClock.elapsedRealtime();
            String st = Adb.lastState;
            if ("asking".equals(st)) askSawPrompt = true;
            if (adbOk()) {
                askUntil = 0;
                say(L.t("Отладка разрешена."));
                sync();
                return;
            }
            boolean refused = "unauthorized".equals(st) && !adbBusy           // answered "no", or the window closed
                    && (askSawPrompt || ASK_MS - left > 5000);
            if (left <= 0 || refused || "closed".equals(st) || "unpaired".equals(st)) {
                askUntil = 0;
                showError("closed".equals(st) || "unpaired".equals(st) ? L.t("Отладка на ТВ выключена.")
                        : L.t("ТВ не ответил на запрос отладки."), adbFix());
                return;
            }
            if (!adbBusy && !askSawPrompt) { adbNext = 0; pollAdb(); }   // until the TV shows it; then one poll waits for the answer
            if (noticeBar != null && noticeBar.getVisibility() == View.VISIBLE) {
                notice.setText(askLine(left));
                main.removeCallbacks(hideNotice);
                main.postDelayed(hideNotice, left + 1500);
            }
            main.postDelayed(this, 1000);
        }
    };

    /** The microphone: asked again, or (refused for good) the app's page in the phone's settings. */
    private Object[] micFix() {
        boolean again = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
        return fix(L.t("Разрешить"), () -> {
            if (again) { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC); return; }
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {}
        });
    }

    private String lastNotice;
    private long lastNoticeAt;
    /** The bar shows an error from the person's own action (until it hides). */
    private boolean noticeUser;

    private boolean userErrorUp() { return noticeUser && noticeBar != null && noticeBar.getVisibility() == View.VISIBLE; }

    private void notice(String m, boolean err, Object[] acts, boolean bg) {
        // the same words again and again (a TV that keeps dropping the link): once in 15 s
        long now = SystemClock.elapsedRealtime();
        if (err && m != null && m.equals(lastNotice) && now - lastNoticeAt < 15000
                && noticeBar != null && noticeBar.getVisibility() == View.VISIBLE) return;
        if (m != null && !m.isEmpty()) Diag.log("ui", (err ? "error: " : "say: ") + m);
        if (m != null) { lastNotice = m; lastNoticeAt = now; }
        if (notice == null || destroyed || m == null || m.isEmpty()) return;
        main.removeCallbacks(hideNotice);
        noticeUser = err && !bg;
        notice.setText(m);
        // a snackbar that stands out on any page: an error in the theme's error container with
        // "!", anything else the inverse of the theme (dark on a light page, light on a dark one)
        int bgc = err ? (ui.dark ? 0xFF8C1D18 : 0xFFF9DEDC) : (ui.dark ? 0xFFE6E1E5 : 0xFF2F3036);
        int fgc = err ? (ui.dark ? 0xFFF9DEDC : 0xFF410E0B) : (ui.dark ? 0xFF1C1B1F : 0xFFF4F3F8);
        noticeBar.setBackground(ui.round(bgc, 14));
        notice.setTextColor(fgc);
        notice.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, err ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
        notice.setCompoundDrawablesRelativeWithIntrinsicBounds(err ? alertBadge(fgc, bgc) : null, null, null, null);
        notice.setContentDescription((err ? L.t("Ошибка") + ": " : "") + m);
        // the repair, on the right: a tap hides the bar and does it
        noticeActs.removeAllViews();
        int n = acts == null ? 0 : acts.length / 2;
        for (int i = 0; i < n; i++) {
            final Runnable r = (Runnable) acts[2 * i + 1];
            TextView b = ui.text((String) acts[2 * i], 14, err ? fgc : (ui.dark ? 0xFF6750A4 : 0xFFD0BCFF), true);
            b.setAllCaps(false);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(ui.dp(40));
            b.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
            b.setBackground(ui.rippleRound(Ui.alpha(fgc, 0.14f), 10));
            b.setOnClickListener(v -> { main.removeCallbacks(hideNotice); hideNotice.run(); r.run(); });
            noticeActs.addView(b, ui.margins(Ui.lp(-2, -2), i == 0 ? 6 : 4, 0, 0, 0));
        }
        noticeActs.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        if (noticeBar.getVisibility() != View.VISIBLE) {
            noticeBar.setVisibility(View.VISIBLE);
            noticeBar.setAlpha(0f);
            noticeBar.setTranslationY(ui.dp(24));
        }
        noticeBar.animate().alpha(1f).translationY(0).setDuration(180).start();
        notice.announceForAccessibility(notice.getContentDescription());
        // long enough to read: errors longer than confirmations, longer still with a repair to press
        long ms = n > 0 ? 12000 : Math.min(12000, (err ? 5000 : 2500) + 45L * m.length());
        main.postDelayed(hideNotice, ms);
    }

    /** A progress line with a button ("Подключаюсь…" [Переподключить]). */
    private void say(String m, String label, Runnable r) { notice(m, false, fix(label, r), false); }

    /** A round "!" for an error snackbar: the snackbar's text colour, the mark cut in its colour. */
    private android.graphics.drawable.Drawable alertBadge(int ring, int mark) {
        int s = ui.dp(22);
        android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(bm);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(ring);
        c.drawCircle(s / 2f, s / 2f, s / 2f, p);
        p.setColor(mark);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTextSize(s * 0.72f);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        c.drawText("!", s / 2f, s / 2f - (p.descent() + p.ascent()) / 2, p);
        android.graphics.drawable.BitmapDrawable d = new android.graphics.drawable.BitmapDrawable(getResources(), bm);
        d.setBounds(0, 0, s, s);
        return d;
    }

    private final Runnable hideNotice = () -> {
        noticeUser = false;
        if (noticeBar == null || noticeBar.getVisibility() != View.VISIBLE) return;
        noticeBar.animate().alpha(0f).translationY(ui.dp(24)).setDuration(160)
                .withEndAction(() -> noticeBar.setVisibility(View.GONE)).start();
    };

    // ================================================================ intents / links

    private static final Pattern URL_RE = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);

    private void handleIntent(Intent i) {
        if (i == null) return;
        if (updater != null && updater.fromIntent(i)) return;        // the "new version" notification
        ArrayList<Uri> files = sharedFiles(i);
        if (files != null) {
            i.setAction(Intent.ACTION_MAIN);   // don't recast on rotation
            castLocal(files, i.getType());
            return;
        }
        String text = null, subject = null;
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            text = i.getStringExtra(Intent.EXTRA_TEXT);
            subject = i.getStringExtra(Intent.EXTRA_SUBJECT);
        } else if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) {
            text = i.getDataString();
        }
        if (text == null) return;
        String url = extractUrl(text);
        if (url == null) { showError(L.t("В отправленном нет ссылки.")); return; }
        setLink(url, subject);
        i.setAction(Intent.ACTION_MAIN);   // don't recast on rotation
        if (host != null) castLink(url, linkTitle); else pendingAutoCast = true;
    }

    /** Photos, videos or music handed to Flingport (Share, Share several, Open with); null for links and text. */
    @SuppressWarnings("deprecation")
    private static ArrayList<Uri> sharedFiles(Intent i) {
        String a = i.getAction(), type = i.getType();
        if (type != null && type.startsWith("text/")) return null;
        ArrayList<Uri> out = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(a)) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) out.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) for (Uri u : l) if (u != null) out.add(u);
        } else if (Intent.ACTION_VIEW.equals(a) && i.getData() != null && "content".equals(i.getData().getScheme())) {
            out.add(i.getData());
        }
        if (out.isEmpty() && i.getClipData() != null && (Intent.ACTION_SEND.equals(a) || Intent.ACTION_SEND_MULTIPLE.equals(a)))
            for (int k = 0; k < i.getClipData().getItemCount(); k++) {
                Uri u = i.getClipData().getItemAt(k).getUri();
                if (u != null) out.add(u);
            }
        // Another app's content only: a file:// URI or one of Flingport's own provider would be read
        // with Flingport's rights (its private files, the reports) and served to the network.
        out.removeIf(u -> !"content".equals(u.getScheme()) || u.getAuthority() == null
                || u.getAuthority().equals(BuildConfig.APPLICATION_ID + ".files"));
        return out.isEmpty() ? null : out;
    }

    /** Phone files to CastService, which serves them over Wi-Fi and plays them on the TV, in order. */
    private void castLocal(ArrayList<Uri> uris, String type) {
        if (host == null) { pendingLocal = uris; pendingLocalType = type; say(L.t("Ищу телевизор…")); return; }
        pendingLocal = null;
        if (ir.handles(host)) { say(L.t("По ИК трансляции нет")); return; }
        final TvLink own = own();
        if (own != null) {                                 // a Samsung (DLNA) or LG plays phone files itself (the first one)
            final String h = host;
            final Uri u = uris.get(0);
            toast(L.t("Отправляю на ТВ…"));
            bg(() -> {
                try {
                    MediaServer.Item it = MediaServer.publish(this, u, type, h);
                    own.play(h, it.url, it.title, it.mime);
                } catch (Exception e) {
                    main.post(() -> showError(L.f("ТВ не принял файл: %s", e.getMessage())));
                }
            });
            return;
        }
        askNotifications();
        Intent s = new Intent(this, CastService.class).setAction(CastService.ACTION_LOCAL)
                .putExtra(CastService.EXTRA_HOST, host)
                .putExtra(CastService.EXTRA_TYPE, type)
                .putParcelableArrayListExtra(CastService.EXTRA_URIS, uris);
        // pass on the read access the sharing app gave us, so the service can read the files after we close
        ClipData cd = ClipData.newRawUri("", uris.get(0));
        for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
        s.setClipData(cd);
        s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startForegroundService(s);
            CastService.dismissed = null;
            toast(uris.size() == 1 ? L.t("Отправляю на ТВ…") : L.f("Отправляю файлы на ТВ (%d)…", uris.size()));
        } catch (Exception e) { showError(L.t("Не удалось открыть файл.")); }
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*", "image/*"})
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_FILES); } catch (Exception e) { showError(L.t("На телефоне нет приложения для выбора файлов.")); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (blocked || req != REQ_FILES || res != RESULT_OK || data == null) return;
        ArrayList<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        for (Uri u : uris)   // keep access while the TV plays, even after Flingport is closed
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        if (!uris.isEmpty()) castLocal(uris, null);
    }

    /** Android 13+: ask once for notifications, so the playback controls can be shown. */
    private void askNotifications() {
        if (Build.VERSION.SDK_INT < 33 || prefs.getBoolean("askedNotify", false)) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        prefs.edit().putBoolean("askedNotify", true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
    }

    static String extractUrl(String text) {
        Matcher m = URL_RE.matcher(text);
        if (!m.find()) return null;
        String u = m.group();
        while (u.endsWith(".") || u.endsWith(",") || u.endsWith(")") || u.endsWith("»")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private void setLink(String url, String title) {
        link = url;
        linkTitle = title;
        String id = youtubeId(url);
        if (id != null) {
            loadImage("https://img.youtube.com/vi/" + id + "/hqdefault.jpg", linkArt);
            fetchYoutubeTitle(id, t -> { if (url.equals(link)) { linkTitle = t; sync(); } });
        } else {
            linkArt.url = null;
            linkArt.setBitmap(null);
        }
    }

    static String youtubeId(String raw) {
        if (raw == null) return null;
        Uri u = Uri.parse(raw);
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        if (!(h.equals("youtu.be") || h.equals("youtube.com") || h.endsWith(".youtube.com"))) return null;   // not "notyoutube.com"
        List<String> seg = u.getPathSegments();
        if (h.equals("youtu.be") && !seg.isEmpty()) return seg.get(0);
        if (seg.size() >= 2 && (seg.get(0).equals("shorts") || seg.get(0).equals("embed") || seg.get(0).equals("live"))) return seg.get(1);
        try { return u.getQueryParameter("v"); } catch (Exception e) { return null; }
    }

    static boolean isDirectMedia(String url) {
        String p = Uri.parse(url).getPath();
        if (p == null) return false;
        p = p.toLowerCase(Locale.ROOT);
        for (String ext : new String[]{".mp4", ".m4v", ".webm", ".mkv", ".mov", ".ts", ".m3u8", ".mpd", ".mp3", ".m4a", ".aac", ".ogg", ".oga", ".flac", ".wav"})
            if (p.endsWith(ext)) return true;
        return false;
    }

    static String hostOf(String url) {
        String h = Uri.parse(url).getHost();
        if (h == null) return "—";
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    /** Where a link goes: Cast for streams, the TV's own apps for everything else. */
    private void castLink(String url, String title) {
        if (host == null) { pendingAutoCast = true; say(L.t("Ищу телевизор…")); return; }
        if (ir.handles(host)) { say(L.t("По ИК трансляции нет")); return; }
        String id = youtubeId(url);
        final TvLink k = own();
        if (k != null) {
            final String h = host;
            if (isDirectMedia(url)) {
                bg(() -> {
                    try { k.play(h, url, title == null ? hostOf(url) : title, Samsung.mimeOfUrl(url)); }
                    catch (Exception e) { main.post(() -> showError(L.f("ТВ не принял ссылку: %s", e.getMessage()))); }
                });
            } else {
                atv.launch(host, url);                     // YouTube → its app; other pages → the TV's browser
            }
            addRecent(url, title);
            say(L.t("Отправляю на ТВ…"));
            sync();
            return;
        }
        if (isDirectMedia(url)) {
            cast.load(url, title);
        } else if (id != null) {
            if (!paired()) { showError(L.t("Чтобы открыть YouTube на ТВ, один раз нажмите «Связать с ТВ» ниже.")); return; }
            atv.launch(host, "https://www.youtube.com/watch?v=" + id);
        } else {
            if (!paired()) { showError(L.t("Эту страницу можно открыть на ТВ после того, как вы нажмёте «Связать с ТВ» ниже.")); return; }
            atv.launch(host, url);
        }
        addRecent(url, title);
        say(L.t("Отправляю на ТВ…"));
        sync();
    }

    private void toast(String s) { say(s); }          // one place for messages: the line at the bottom

    // recent links (last 5)
    private List<String[]> recents() {
        List<String[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("recents", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new String[]{o.getString("url"), o.optString("title", "")});
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void addRecent(String url, String title) {
        List<String[]> r = recents();
        r.removeIf(x -> x[0].equals(url));
        r.add(0, new String[]{url, title == null ? "" : title});
        JSONArray a = new JSONArray();
        for (int i = 0; i < Math.min(5, r.size()); i++) {
            try { a.put(new JSONObject().put("url", r.get(i)[0]).put("title", r.get(i)[1])); } catch (Exception ignored) {}
        }
        prefs.edit().putString("recents", a.toString()).apply();
    }

    // ================================================================ app tiles

    private LinearLayout appGrid;

    /** Tiles are kept per TV, under its name (a new IP from the router keeps them). */
    /** The name the tiles are kept under: set when a TV is chosen, not on every list refresh. */
    private String tilesId;
    private String appsKey() { return "apps:" + nz(tilesId, nz(devName, nz(host, ""))); }

    /** {name, link, package}; a tile without a link opens by package (market://launch?id=…). */
    private List<String[]> apps() {
        List<String[]> out = new ArrayList<>();
        String raw = prefs.getString(appsKey(), null);
        if (demo && raw == null) {                                   // the demo TV: a usual set of tiles
            String[][] d = {{"YouTube", "", "com.google.android.youtube.tv"}, {"Netflix", "", "com.netflix.ninja"},
                    {"Prime Video", "", "com.amazon.amazonvideo.livingroom"}, {"Disney+", "", "com.disney.disneyplus"},
                    {"Spotify", "", "com.spotify.tv.android"}, {"Plex", "", "com.plexapp.android"}};
            for (String[] x : d) out.add(x.clone());
            return out;
        }
        if (raw != null) {
            try {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    out.add(new String[]{o.optString("name"), o.optString("link"), o.optString("pkg")});
                }
                return out;
            } catch (Exception ignored) { out.clear(); }
        }
        if (isSamsung()) { for (String[] a : TV_APPS) out.add(a.clone()); return out; }   // Samsung: its own app ids
        TvLink ownK = own();
        List<String[]> mine = ownK == null ? null : ownK.apps(host);
        if (mine != null) {                                          // a TV that lists its own apps (LG)
            for (String[] a : mine) { if (out.size() >= AUTO_APPS) break; out.add(a); }
            return out;
        }
        // nothing chosen yet: only apps the TV is known to have (seen in front over the remote)
        for (String p : seenApps()) {
            if (out.size() >= AUTO_APPS) break;
            boolean known = !knownLink(p).isEmpty();
            for (String[] k : KNOWN_APPS) if (k[0].equals(p)) known = true;
            if (!known) continue;                                    // anything else waits for ADB (it may be a screensaver)
            out.add(new String[]{nz(TvIcons.label(this, p), labelFor(p)), knownLink(p), p});
        }
        return out;
    }

    /** An app's own link from TV_APPS (opens it over the remote without ADB), or "". */
    private static String knownLink(String pkg) {
        for (String[] a : TV_APPS) if (a[2].equals(pkg)) return a[1];
        return "";
    }

    private String seenKey() { return "seen:" + nz(tilesId, nz(devName, nz(host, ""))); }

    /** Apps the remote reported in front on this TV: they are installed there for sure. */
    private List<String> seenApps() {
        List<String> out = new ArrayList<>();
        for (String p : prefs.getString(seenKey(), "").split(",")) if (!p.isEmpty()) out.add(p);
        return out;
    }

    private void sawApp(String pkg) {
        if (pkg == null || !pkg.matches("[A-Za-z][\\w]*(\\.[\\w]+)+") || HIDDEN.contains(pkg)) return;
        List<String> s = seenApps();
        if (s.contains(pkg)) return;
        s.add(pkg);
        prefs.edit().putString(seenKey(), String.join(",", s)).apply();
        if (prefs.getString(appsKey(), null) == null) buildApps();      // auto tiles: show it now
    }

    private final java.util.Set<String> tilesChecked = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    /** Once per TV and run, over ADB: tiles only for apps the TV really has. "Installed" is the
     *  TV's whole package list (`pm list packages`), never the helper's icons: an icon that didn't
     *  come back (the TV asleep, the helper off) says nothing about the app. A short or failed
     *  answer prunes nothing. Nothing chosen yet: the TV's launcher apps (well-known ones first),
     *  with icons when the helper may run, names only when not. Blocking: off the main thread. */
    private void checkTiles(String h) {
        if (h == null || links.of(h) != null || ir.handles(h) || !tilesChecked.add(h)) return;
        final java.util.Set<String> installed = new java.util.HashSet<>();
        try {
            for (String l : sh(h, "pm list packages").split("\n")) {
                l = l.trim();
                if (l.startsWith("package:")) installed.add(l.substring(8));
            }
        } catch (Exception e) { tilesChecked.remove(h); return; }
        if (installed.size() < 10) { tilesChecked.remove(h); return; }   // a partial answer: touch nothing
        List<String> pkgs = new ArrayList<>();                     // launcher apps: candidates for new tiles
        if (helperAllowed()) {
            try { pkgs = TvIcons.allApps(this, adb, h); }          // the helper: names and icons too
            catch (Exception e) { Diag.log("icons", "tiles from the TV: " + e.getMessage()); }
        }
        try {                                                      // the TV launcher's own list: only those become tiles
            List<String> tvApps = launcherPackages(sh(h, "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER"));
            if (!tvApps.isEmpty()) {
                pkgs.retainAll(tvApps);
                for (String p : tvApps) if (!pkgs.contains(p)) pkgs.add(p);
            }
        } catch (Exception ignored) {}
        pkgs.retainAll(installed);
        pkgs.removeAll(HIDDEN);
        final List<String> have = pkgs;
        main.post(() -> {
            if (!h.equals(host) || isFinishing() || isDestroyed()) return;
            boolean chosen = prefs.getString(appsKey(), null) != null;
            List<String[]> out = new ArrayList<>();
            if (chosen) {
                List<String[]> cur = apps();
                for (String[] a : cur) if (a[2].isEmpty() || installed.contains(a[2])) out.add(a);
                if (out.size() != cur.size()) saveApps(out);           // only tiles of apps the TV no longer has go
                return;
            }
            if (have.isEmpty()) return;
            java.util.LinkedHashSet<String> order = new java.util.LinkedHashSet<>();
            for (String p : seenApps()) if (have.contains(p)) order.add(p);   // used on this TV
            for (String[] t : TV_APPS) if (have.contains(t[2])) order.add(t[2]);   // well-known
            for (String[] t : KNOWN_APPS) if (have.contains(t[0])) order.add(t[0]);
            List<String> rest = new ArrayList<>(have);
            rest.removeAll(order);
            rest.sort((x, y) -> nz(TvIcons.label(this, x), labelFor(x)).compareToIgnoreCase(nz(TvIcons.label(this, y), labelFor(y))));
            order.addAll(rest);
            for (String p : order) {
                if (out.size() >= AUTO_APPS) break;
                out.add(new String[]{nz(TvIcons.label(this, p), labelFor(p)), knownLink(p), p});
            }
            saveApps(out);                                          // from now on: the user's to change
        });
    }

    /** The helper on the TV (names and icons of its apps): "yes" / "no" from First steps; an
     *  older install that was never asked keeps it on. */
    /** One line over the tiles: the TV's real app icons need Flingport's small helper on the TV —
     *  asked here when the first-steps question was skipped (else the icons never come). */
    private View helperAsk() {
        LinearLayout box = ui.col();
        box.setBackground(ui.round(ui.surfVar, 12));
        box.setPadding(ui.dp(12), ui.dp(10), ui.dp(8), ui.dp(8));
        box.addView(ui.text(L.t("Показать значки приложений?"), 14, ui.fg, true));
        TextView why = ui.text(L.t("Flingport поставит на ТВ помощник: он только читает названия и значки."), 12, ui.fgA(0.6f), false);
        why.setPadding(0, ui.dp(2), 0, ui.dp(6));
        box.addView(why);
        LinearLayout row = ui.row();
        row.setGravity(Gravity.END);
        TextView no = ui.chip(L.t("Не нужно"), v -> { prefs.edit().putString("tv_helper", "no").apply(); buildApps(); });
        TextView yes = ui.chip(L.t("Показать"), v -> {
            prefs.edit().putString("tv_helper", "yes").apply();
            buildApps();
            fetchTileIcons(apps());
        });
        row.addView(no, ui.margins(Ui.lp(-2, -2), 0, 0, 8, 0));
        row.addView(yes);
        box.addView(row);
        return box;
    }

    private final java.util.Set<String> helperChecked = new java.util.HashSet<>();
    private String helperChecking;

    /** The helper question is due: debugging works, nothing was decided, and the TV has neither
     *  the helper file nor Fling Agent. A TV that has one counts as "yes" without asking. */
    private boolean helperAsking() {
        final String h = host;
        if (h == null || !adbOk() || !"ask".equals(prefs.getString("tv_helper", ""))) return false;
        if (helperChecked.contains(h)) return true;
        if (h.equals(helperChecking)) return false;
        helperChecking = h;
        bg(() -> {
            boolean there = false;
            try {
                String out = sh(h, "pm path " + TvAgent.PKG + "; ls /data/local/tmp/fling-icons.dex 2>/dev/null");
                there = out != null && (out.contains("package:") || out.contains("fling-icons.dex"));
            } catch (Exception ignored) {}
            final boolean found = there;
            main.post(() -> {
                helperChecking = null;
                if (found) {
                    prefs.edit().putString("tv_helper", "yes").apply();
                    fetchTileIcons(apps());
                } else helperChecked.add(h);
                buildApps();
                sync();
            });
        });
        return false;
    }

    private boolean helperAllowed() { return !prefs.contains("tv_helper") || "yes".equals(prefs.getString("tv_helper", "")); }

    private void saveApps(List<String[]> list) {
        JSONArray a = new JSONArray();
        for (String[] x : list) {
            try { a.put(new JSONObject().put("name", x[0]).put("link", x[1]).put("pkg", x[2])); } catch (Exception ignored) {}
        }
        prefs.edit().putString(appsKey(), a.toString()).apply();
        buildApps();
        sync();
    }

    /** Edit mode (a long press on a tile): drag a tile to move it, ✕ removes it, + adds one. */
    private boolean editTiles;
    private final List<View> tileBadges = new ArrayList<>();
    private View tileBar;

    private void buildApps() {
        if (appGrid == null) return;
        appGrid.removeAllViews();
        if (!demo && helperAsking()) {
            appGrid.addView(helperAsk(), ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));
        }
        chips.clear();
        tileNames.clear();
        tileBadges.clear();
        List<String[]> list = apps();
        for (String[] a : list) {                                     // a name made from the package -> the TV's own
            String tvName = TvIcons.label(this, a[2]);
            if (tvName != null && a[0].equals(labelFor(a[2]))) a[0] = tvName;
            if (!a[2].isEmpty()) tileNames.put(a[2], a[0]);           // "Now: …" uses the same name
        }
        boolean icons = false;
        for (String[] a : list) if (TvIcons.icon(this, a[2]) != null) { icons = true; break; }
        final int tileH = ui.dp(Math.max(40, 44 * RemoteLayout.SIZE[lay.size]));   // one height for every tile, "+" too
        // with icons: wider tiles, icon + name in a line; a big display size: one column less (at most 3)
        final int cols = lay.cols == 0 ? (icons ? 3 : 4) - (narrow() ? 1 : 0) : narrow() ? Math.min(3, lay.cols) : lay.cols;
        int n = list.size() + (list.size() < MAX_APPS ? 1 : 0);   // + the "+" tile
        // more tiles than a row holds: one row that scrolls sideways (the next tile peeks in), so
        // the keys below stay under the thumb; while arranging, the full grid as before
        final boolean strip = tilesStrip = !editTiles && !editLayout && n > cols;
        final int sw = Math.min(getResources().getConfiguration().screenWidthDp, 508);
        final int stripW = ui.dp(((sw <= 0 ? 360 : sw) - 76 - 6 * (cols - 1)) / (cols + 0.4f));
        LinearLayout r = null;
        if (strip) {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            hs.setHorizontalFadingEdgeEnabled(true);           // the next tile fades out at the edge, not cut off
            hs.setFadingEdgeLength(ui.dp(28));
            r = ui.row();
            hs.addView(r, new FrameLayout.LayoutParams(-2, -2));
            appGrid.addView(hs, Ui.lp(-1, -2));
        }
        for (int i = 0; i < n; i++) {
            if (!strip && i % cols == 0) { r = ui.row(); appGrid.addView(r, ui.margins(Ui.lp(-1, -2), 0, i == 0 ? 0 : 6, 0, 0)); }
            View cellView;
            if (i < list.size()) {
                final int idx = i;
                final String[] app = list.get(i);
                final FrameLayout cell = new FrameLayout(this);
                TextView c = ui.chip(app[0], v -> { if (!editTiles) launchTile(app); });
                c.setTag(app[2]);
                c.setSingleLine(true);
                c.setEllipsize(android.text.TextUtils.TruncateAt.END);
                withIcon(c, app[2], 24);
                c.setMinHeight(tileH);
                c.setOnLongClickListener(v -> {
                    if (tilesStrip) { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); setEditTiles(true); }   // the grid opens; then drag
                    else startTileDrag(cell, idx);
                    return true;
                });
                chips.add(c);
                cell.addView(c, new FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView x = ui.text("✕", 10, 0xFFFFFFFF, true);   // remove: a small round badge in the corner
                x.setGravity(Gravity.CENTER);
                x.setBackground(ui.oval(ui.red));
                x.setContentDescription(L.f("Убрать %s", app[0]));
                x.setOnClickListener(v -> { List<String[]> l = apps(); if (idx < l.size()) { l.remove(idx); saveApps(l); } });
                x.setVisibility(editTiles ? View.VISIBLE : View.GONE);
                tileBadges.add(x);
                FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.TOP | Gravity.END);
                xp.setMargins(0, ui.dp(3), ui.dp(3), 0);
                cell.addView(x, xp);
                cell.setOnDragListener((v, ev) -> onTileDrag(v, ev, idx));
                cellView = cell;
            } else {
                TextView c = ui.chip("+", v -> pickTvApp(-1));
                c.setTextColor(ui.fgA(0.6f));
                c.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20);
                c.setMinHeight(tileH);
                c.setContentDescription(L.t("Добавить приложение с ТВ"));
                cellView = c;
            }
            if (strip) {
                // in the strip a tile is as wide as its name (a fixed share of the screen cut "YouTube" to "YouT…")
                if (i < list.size()) {
                    TextView c = chips.get(chips.size() - 1);
                    c.setMinWidth(Math.max(stripW, ui.dp(96)));
                    c.setMaxWidth(ui.dp(180));
                    c.setPadding(c.getPaddingLeft(), 0, ui.dp(14), 0);
                } else ((TextView) cellView).setMinWidth(ui.dp(56));
                LinearLayout.LayoutParams p = Ui.lp(-2, -2);
                p.setMargins(i == 0 ? 0 : ui.dp(6), 0, 0, 0);
                r.addView(cellView, p);
                continue;
            }
            LinearLayout.LayoutParams p = Ui.lpW(1);
            p.setMargins(i % cols == 0 ? 0 : ui.dp(3), 0, i % cols == cols - 1 ? 0 : ui.dp(3), 0);
            r.addView(cellView, p);
        }
        for (int k = strip ? 0 : n % cols; k != 0 && k < cols; k++) {       // keep the last row's tiles the same width
            LinearLayout.LayoutParams p = Ui.lpW(1);
            p.setMargins(ui.dp(3), 0, k == cols - 1 ? 0 : ui.dp(3), 0);
            r.addView(new View(this), p);
        }
        // under the tiles while editing: what to do, back to the defaults, done
        LinearLayout bar = ui.row();
        TextView hint = ui.text(L.t("Перетащите плитку, чтобы переставить"), 12, ui.fgA(0.5f), false);
        bar.addView(hint, Ui.lpW(1));
        TextView reset = ui.text(L.t("По умолчанию"), 13, ui.fgA(0.7f), false);
        reset.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
        reset.setOnClickListener(v -> { prefs.edit().remove(appsKey()).apply(); buildApps(); sync(); });
        bar.addView(reset);
        TextView done = ui.text(L.t("Готово"), 14, ui.accent, true);
        done.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
        done.setBackground(ui.rippleRound(ui.accA(ui.dark ? 0.22f : 0.14f), 14));
        done.setOnClickListener(v -> setEditTiles(false));
        bar.addView(done);
        bar.setVisibility(editTiles && !editLayout ? View.VISIBLE : View.GONE);   // arranging: the remote's own "Готово"
        tileBar = bar;
        appGrid.addView(bar, ui.margins(Ui.lp(-1, -2), 0, 10, 0, 0));
        fetchTileIcons(list);
    }

    /** Badges and the bar appear / go without redrawing, so a long press can go straight into a drag. */
    private boolean tilesStrip;                                     // the tiles are one scrolling row now

    private void setEditTiles(boolean on) {
        boolean was = editTiles;
        editTiles = on;
        if (was != on && (tilesStrip || !on)) { buildApps(); sync(); return; }   // row <-> grid
        for (View b : tileBadges) b.setVisibility(on ? View.VISIBLE : View.GONE);
        if (tileBar != null) tileBar.setVisibility(on && !editLayout ? View.VISIBLE : View.GONE);
    }

    private void startTileDrag(View cell, int idx) {
        setEditTiles(true);
        cell.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        android.content.ClipData data = android.content.ClipData.newPlainText("fling-tile", String.valueOf(idx));
        View tile = ((FrameLayout) cell).getChildAt(0);              // the tile itself: no ✕ in the shadow
        if (cell.startDragAndDrop(data, new View.DragShadowBuilder(tile), idx, 0)) cell.setAlpha(0.3f);
    }

    /** Another tile under the finger lights up; dropping there puts the dragged tile in its place. */
    private boolean onTileDrag(View v, android.view.DragEvent ev, int idx) {
        switch (ev.getAction()) {
            case android.view.DragEvent.ACTION_DRAG_STARTED:
                return ev.getLocalState() instanceof Integer;
            case android.view.DragEvent.ACTION_DRAG_ENTERED:
                if (!Integer.valueOf(idx).equals(ev.getLocalState())) v.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start();
                return true;
            case android.view.DragEvent.ACTION_DRAG_EXITED:
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                return true;
            case android.view.DragEvent.ACTION_DROP: {
                int from = (Integer) ev.getLocalState();
                if (from != idx) {
                    main.post(() -> {
                        List<String[]> l = apps();
                        if (from < l.size() && idx < l.size()) { l.add(idx, l.remove(from)); saveApps(l); }
                    });
                }
                return true;
            }
            case android.view.DragEvent.ACTION_DRAG_ENDED:
                v.setScaleX(1f); v.setScaleY(1f); v.setAlpha(1f);
                return true;
        }
        return true;
    }

    /** The app's icon from the TV (TvIcons) above the name; nothing when it isn't known yet. */
    /** The TV's icon at the start of the tile, rounded like a launcher icon; the name beside it. */
    private void withIcon(TextView t, String pkg, int dp) {
        android.graphics.Bitmap b = TvIcons.icon(this, pkg);
        if (b == null) return;
        androidx.core.graphics.drawable.RoundedBitmapDrawable d =
                androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(getResources(), b);
        d.setCornerRadius(Math.min(b.getWidth(), b.getHeight()) * 0.22f);
        d.setAntiAlias(true);
        d.setBounds(0, 0, ui.dp(dp), ui.dp(dp));
        t.setCompoundDrawablesRelative(d, null, null, null);
        t.setCompoundDrawablePadding(ui.dp(8));
        t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        t.setPadding(ui.dp(10), 0, ui.dp(8), 0);
    }

    /** Hosts whose tile icons were asked for in this run: once each, not on every redraw. */
    private final java.util.Set<String> iconsAsked = new java.util.HashSet<>();

    private void fetchTileIcons(List<String[]> list) {
        final String h = host;
        if (h == null || !"ok".equals(Adb.lastState) || !helperAllowed()) return;
        List<String> pkgs = new ArrayList<>();
        for (String[] a : list) pkgs.add(a[2]);
        final List<String> need = TvIcons.missing(this, pkgs);
        if (need.isEmpty() || !iconsAsked.add(h + need)) return;        // once per set of missing icons
        bg(() -> {
            try {
                if (TvIcons.fetch(this, adb, h, need) > 0) main.post(() -> { if (h.equals(host)) buildApps(); });
                else iconsAsked.remove(h + need);
            } catch (Exception e) {
                iconsAsked.remove(h + need);                            // the TV was asleep: try again later
                Diag.log("icons", "from the TV: " + e.getMessage());
            }
        });
    }

    /** ADB first: it opens any installed app by its package. Over the remote protocol many TVs
     *  (Google TV on Xiaomi, for one) refuse market://launch?id=… and https:// links; only an
     *  app's own link (vnd.youtube.launch://, netflix://) opens there. */
    private void launchTile(String[] app) {
        final String h = host;
        if (h == null) { showError(L.t("Устройство не выбрано")); return; }
        final String link = app[1], pkg = app[2], name = app[0];
        if (links.of(h) != null) { atv.launch(h, !link.isEmpty() ? link : pkg); return; }   // the TV's own apps (Samsung, LG)
        final boolean ownLink = link.contains("://") && !link.startsWith("http://") && !link.startsWith("https://")
                && !link.startsWith("market://");
        // always try ADB first: a stale "unauthorized" / "closed" may be over (the TV allowed it since)
        if (pkg.matches("[A-Za-z][\\w]*(\\.[\\w]+)+")) {
            bg(() -> {
                boolean opened = fast.startApp(h, pkg);            // the open channel: no shell at all
                if (!opened) try {                                 // its launcher activity, then am start: ~0.2 s (monkey took 1–2 s)
                    String out = sh(h, launchCommand(pkg));
                    opened = out != null && out.contains("Starting:") && !out.contains("Error");
                } catch (Exception ignored) {}
                final boolean ok = opened;
                main.post(() -> {
                    if (ok) { adbNext = 0; main.postDelayed(this::pollAdb, 1500); return; }   // the tile lights up when it's in front
                    if (paired() && ownLink) atv.launch(h, link);          // ADB couldn't: the remote may still
                    else if ("ok".equals(Adb.lastState)) showError(L.f("%s не установлено на ТВ.", name));
                    else needAdb(L.f("Чтобы открыть %s, нужна отладка на ТВ.", name));
                });
            });
            return;
        }
        if (paired() && ownLink) { atv.launch(h, link); return; }
        needAdb(L.f("Чтобы открыть %s, нужна отладка на ТВ.", name));
    }

    /** Opens a validated package's launcher activity (Leanback first, then a phone-style one). */
    static String launchCommand(String pkg) {
        String find = "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.";
        return "c=$(" + find + "LEANBACK_LAUNCHER " + pkg + " 2>/dev/null | tail -n 1); case \"$c\" in */*) ;; *) c=$("
                + find + "LAUNCHER " + pkg + " 2>/dev/null | tail -n 1);; esac; case \"$c\" in */*) am start -a android.intent.action.MAIN"
                + " -f 0x10200000 -n \"$c\";; *) echo 'No activities found';; esac";
    }

    /** The apps installed on the TV (over ADB), to add (idx -1) or to put in place of tile idx. */
    private void pickTvApp(int idx) {
        final String h = host;
        if (h == null) { showError(L.t("Устройство не выбрано")); return; }
        if (isSamsung()) { samsungChoices(idx, h); return; }
        TvLink k = own();
        List<String[]> mine = k == null ? null : k.apps(h);
        if (mine != null) {                                          // the TV lists its own apps (LG): no ADB
            List<String> ids = new ArrayList<>();
            for (String[] a : mine) ids.add(a[2]);
            if (ids.isEmpty()) { showError(L.t("Не удалось получить список приложений с ТВ."), fix(L.t("Повторить"), () -> pickTvApp(idx))); k.connect(h); return; }
            appChoices(idx, ids);
            return;
        }
        if (!demo && !"ok".equals(Adb.lastState)) {
            needAdb(L.t("Для списка приложений нужна отладка на ТВ."));
            return;
        }
        say(L.t("Загружаю приложения с ТВ…"));
        bg(() -> {
            List<String> pkgs = new ArrayList<>();
            try {
                pkgs = TvIcons.allApps(this, adb, h);             // the helper: every launcher app, named, with icons
                pkgs.removeAll(HIDDEN);
            } catch (Exception e) {
                Diag.log("icons", "apps from the TV: " + e.getMessage());
            }
            if (pkgs.isEmpty()) try {                              // the older way: names from packages
                String out = sh(h, "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER");
                pkgs = launcherPackages(out);
                if (pkgs.isEmpty()) pkgs = launcherPackages(sh(h, "pm list packages -3"));
            } catch (Exception ignored) {}
            final List<String> found = pkgs;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                hideNotice.run();
                if (found.isEmpty()) { showError(L.t("Не удалось получить список приложений с ТВ."), fix(L.t("Повторить"), () -> pickTvApp(idx))); return; }
                appChoices(idx, found);
            });
        });
    }

    /** A Samsung: the apps it says it has that have no tile yet (by name); nothing from it yet: the usual ones. */
    private void samsungChoices(int idx, String h) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (String[] a : apps()) names.add(a[0].toLowerCase(Locale.ROOT));
        List<String[]> own = sam.tvApps(h), choices = new ArrayList<>();
        for (String[] a : own) if (names.add(a[0].toLowerCase(Locale.ROOT))) choices.add(new String[]{a[0], a[1], ""});
        if (own.isEmpty()) for (String[] a : TV_APPS) if (!names.contains(a[0].toLowerCase(Locale.ROOT))) choices.add(a.clone());
        showChoices(idx, choices, own.isEmpty() ? L.t("ТВ ещё не прислал свои приложения") : null);
    }

    /** The TV's apps not on a tile yet, to add (idx -1) or to put in place of tile idx. Main thread. */
    private void appChoices(int idx, List<String> found) {
        List<String[]> cur = apps();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (String[] a : cur) have.add(a[2]);
        List<String[]> choices = new ArrayList<>();
        for (String p : found) if (!have.contains(p)) choices.add(new String[]{nz(TvIcons.label(this, p), labelFor(p)), "", p});
        choices.sort((a, b) -> a[0].compareToIgnoreCase(b[0]));
        showChoices(idx, choices, null);
    }

    private void showChoices(int idx, List<String[]> choices, String note) {
        if (choices.isEmpty()) { say(nz(note, L.t("Все приложения с ТВ уже на плитках."))); return; }
        LinearLayout col = ui.col();
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        for (String[] c : choices) {
            LinearLayout row = ui.row();
            row.setPadding(ui.dp(8), ui.dp(8), ui.dp(12), ui.dp(8));
            row.setBackground(ui.rippleRound(0x00000000, 12));
            android.widget.ImageView ic = new android.widget.ImageView(this);
            android.graphics.Bitmap bm = TvIcons.icon(this, c[2]);
            if (bm != null) ic.setImageBitmap(bm);
            row.addView(ic, ui.margins(Ui.lp(ui.dp(36), ui.dp(36)), 0, 0, 12, 0));
            LinearLayout names = ui.col();
            names.addView(ui.text(c[0], 16, ui.fg, false));
            if (!c[2].isEmpty() && !isSamsung()) {
                TextView pk = ui.text(c[2], 12, ui.fgA(0.45f), false);
                pk.setPadding(0, ui.dp(3), 0, 0);
                names.addView(pk);
            }
            row.addView(names, Ui.lpW(1));
            row.setOnClickListener(v -> {
                if (dlg[0] != null) dlg[0].dismiss();
                List<String[]> l = apps();
                if (idx >= 0 && idx < l.size()) l.set(idx, c); else if (l.size() < MAX_APPS) l.add(c);
                saveApps(l);
            });
            col.addView(row, Ui.lp(-1, -2));
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this) {
            @Override protected void onMeasure(int w, int hs) {
                int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        sv.addView(col);
        dlg[0] = ui.ask(this, idx >= 0 ? L.t("Заменить на…") : L.t("Добавить приложение с ТВ"), note, sv,
                new String[]{L.t("Отмена")}, new Runnable[]{null});
    }

    /** `cmd package query-activities --brief` ("pkg/activity" lines) or `pm list packages` → packages. */
    private static List<String> launcherPackages(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Pattern p = Pattern.compile("^\\s*(?:package:)?([A-Za-z][\\w]*(?:\\.[\\w]+)+)(?:/|$)");
        for (String line : text.split("\n")) {
            Matcher m = p.matcher(line.trim());
            if (m.find() && !out.contains(m.group(1)) && !HIDDEN.contains(m.group(1))) out.add(m.group(1));
        }
        return out;
    }

    private static String labelFor(String pkg) {
        for (String[] a : TV_APPS) if (a[2].equals(pkg)) return a[0];
        for (String[] a : KNOWN_APPS) if (a[0].equals(pkg)) return L.t(a[1]);
        String tail = null;
        String[] parts = pkg.split("\\.");
        for (int i = parts.length - 1; i >= 0; i--) if (!GENERIC.contains(parts[i].toLowerCase(Locale.ROOT))) { tail = parts[i]; break; }
        if (tail == null) tail = parts[parts.length - 1];
        tail = tail.replace('_', ' ');
        return tail.isEmpty() ? pkg : Character.toUpperCase(tail.charAt(0)) + tail.substring(1);
    }

    // ================================================================ device

    private void selectDevice(Discovery.Device d) { selectHost(d.host, displayName(d)); }

    private void selectHost(String h, String name) {
        if (h.equals(host)) return;
        cast.disconnect();
        atv.disconnect();
        host = h;
        devName = name;
        tilesId = name;
        Adb.lastState = "?";                                         // the old TV's answer says nothing about this one
        st = null; tvOn = null; tvApp = null; pairState = "idle"; samState = "";
        adbSt = null; adbNext = 0;   // now-playing came from the old TV; read the new one right away
        tvVol = -1; tvVolMax = -1;   // and its volume
        prefs.edit().putString("host", h).putString("name", name).apply();
        buildApps();                                                   // this TV's own tiles
        maybeSetup();
        // (the remote no longer lives in the shade)
        reachable = null; pathMs = -1;
        connectDevice();
        if (!ir.handles(h)) atv.adopt(h);                              // paired at home → paired here too
        probeDelay = PROBE_MIN; main.removeCallbacks(probe); main.post(probe);
        if (pendingAutoCast && link != null) { pendingAutoCast = false; castLink(link, linkTitle); }
        if (pendingLocal != null) castLocal(pendingLocal, pendingLocalType);
        sync();
    }

    // ================================================================ several TVs

    /** TVs added by IP are stored as a JSON array [{name, host}] in prefs "manual". */
    private List<Discovery.Device> manualDevices() {
        List<Discovery.Device> out = new ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(prefs.getString("manual", "[]"));
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                out.add(new Discovery.Device(o.getString("name"), o.getString("host"), "manual"));   // model "manual" marks them
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void saveManual(List<Discovery.Device> list) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (Discovery.Device d : list) {
            try { a.put(new org.json.JSONObject().put("name", d.name).put("host", d.host)); } catch (Exception ignored) {}
        }
        prefs.edit().putString("manual", a.toString()).apply();   // survives app restarts
    }

    /** Discovered TVs first, then manual ones that discovery didn't see (no duplicates by address). */
    private List<Discovery.Device> withManual(List<Discovery.Device> found) {
        List<Discovery.Device> out = new ArrayList<>(found);
        List<Discovery.Device> extra = new ArrayList<>(links.known());   // Samsung / LG TVs seen before
        extra.addAll(manualDevices());
        extra.addAll(ir.devices());                                    // IR TVs (phones with an emitter)
        for (Discovery.Device m : extra) {
            boolean seen = false;
            for (Discovery.Device d : out) if (d.host.equals(m.host)) seen = true;
            if (!seen) out.add(m);
        }
        return out;
    }

    private boolean isManual(Discovery.Device d) { return "manual".equals(d.model) || IrRemote.MODEL.equals(d.model); }

    /** IPv4 check: exactly 4 numbers separated by dots, each 0..255. */
    private static boolean validIp(String ip) {
        String[] p = ip.split("\\.", -1);
        if (p.length != 4) return false;
        for (String x : p) {
            if (!x.matches("\\d{1,3}") || Integer.parseInt(x) > 255) return false;
        }
        return true;
    }

    /** An IPv4 address or a host name such as a Tailscale MagicDNS name (tv.tail1234.ts.net). */
    private static boolean validHost(String h) {
        if (validIp(h)) return true;
        if (h.matches("[\\d.]+")) return false;                        // a mistyped IPv4, not a name
        return h.length() <= 253 && h.matches("(?i)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*");
    }

    /** True when another TV in the list has exactly the same name. */
    private boolean nameClash(Discovery.Device d) {
        int n = 0;
        for (Discovery.Device x : devices) if (x.name.equals(d.name)) n++;
        return n > 1;
    }

    /** Name shown in the header/footer: adds the address when two TVs share a name. */
    private String displayName(Discovery.Device d) {
        return !nameClash(d) ? d.name : ir.handles(d.host) ? d.name + " (" + L.t("ИК") + ")" : d.name + " (" + d.host + ")";
    }

    /** The TV chooser (DevicePicker): Wi‑Fi, ADB and Tailscale in one screen, searching at once. */
    private void openPicker() {
        DevicePicker.show(this, ui, new DevicePicker.Host() {
            public List<Discovery.Device> devices() { return devices; }
            public String current() { return host; }
            public boolean paired(String h) { return atv.paired(h); }
            public TvLinks links() { return links; }
            public boolean manual(Discovery.Device d) { return isManual(d); }
            public void select(Discovery.Device d) { tvPicked = true; selectDevice(d); }
            public void addByAddress(String text) { addByIp(text); }
            public void addAdbOnly(String h, String name) {
                Discovery.Device d = new Discovery.Device(name, h, "manual");
                List<Discovery.Device> manual = manualDevices();
                manual.removeIf(x -> x.host.equals(h));
                manual.add(d);
                saveManual(manual);
                devices = withManual(devices);
                tvPicked = true;
                selectDevice(d);
            }
            public void forget(Discovery.Device d) { forgetManual(d); }
            public void rescan() {
                discovery.stop(); discovery.start();
                links.discover(() -> main.post(() -> onDevices(lastFound)));
            }
            public void tailscaleHelp() { remoteAccess(); }
            public IrRemote ir() { return ir; }
            public void irChanged(Discovery.Device d) {
                devices = withManual(lastFound);
                if (d != null) { tvPicked = true; selectDevice(d); return; }
                for (Discovery.Device x : devices) if (x.host.equals(host)) {   // renamed: the header too
                    devName = displayName(x);
                    prefs.edit().putString("name", devName).apply();
                }
                sync();
            }
        });
    }

    private void askIp() {
        EditText e = ui.field("192.168.1.50", false);   // example address, not a real one
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        ui.ask(this, L.t("Адрес телевизора"),
                L.t("Адрес из настроек сети ТВ или из Tailscale"),
                e, new String[]{L.t("Добавить"), L.t("Отмена")},
                new Runnable[]{() -> addByIp(e.getText().toString().trim()), null});
    }

    /** Checks there is a Cast device or a Google TV remote at the address, asks the TV its
     *  name, saves and selects it. Takes LAN and tailnet addresses and MagicDNS names. */
    private void addByIp(String input) {
        final String ip = input.toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
        if (!validHost(ip)) { showError(L.t("Это не адрес. Пример: 192.168.1.50")); return; }
        bg(() -> {
            String name = ip;
            // 8009 = Google Cast; 6466 = the Android TV remote (a tailnet may reach only some ports)
            if (links.probe(ip)) {                         // a Samsung or LG: its own remote, remembered there
                main.post(() -> {
                    devices = withManual(lastFound);
                    for (Discovery.Device d : devices) if (d.host.equals(ip)) { tvPicked = true; selectDevice(d); break; }
                    DevicePicker.close();
                    sync();
                });
                return;
            }
            boolean tv = Tailnet.connectMs(ip, 8009, 3000) >= 0 || Tailnet.connectMs(ip, 6466, 3000) >= 0;
            // only network debugging answers (a box with its remote service off, a Fire TV): LIVE and
            // the ADB tools work with it, as with the ones the search finds. Not a proxy that answers
            // on every port.
            boolean adbOnly = !tv && Tailnet.connectMs(ip, 5555, 3000) >= 0 && Tailnet.connectMs(ip, 1, 600) < 0;
            if (!tv && !adbOnly) {
                main.post(() -> showError(L.f("По адресу %s нет ТВ, которым Flingport умеет управлять.", ip)));
                return;
            }
            if (adbOnly) name = L.t("Устройство с ADB") + " " + ip;
            if (tv) try {   // the TV's own name from its DIAL device description
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL("http://" + ip + ":8008/ssdp/device-desc.xml").openConnection();
                c.setConnectTimeout(3000); c.setReadTimeout(3000);
                String xml;
                try (java.io.InputStream in = c.getInputStream()) {          // stream closed automatically
                    xml = new String(Cast.readAll(in), java.nio.charset.StandardCharsets.UTF_8);
                } finally {
                    c.disconnect();                                          // release the HTTP connection
                }
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<friendlyName>([^<]+)</friendlyName>").matcher(xml);
                if (m.find()) name = m.group(1).trim();
            } catch (Exception ignored) {}   // keep the IP as the name
            final Discovery.Device d = new Discovery.Device(name, ip, "manual");
            main.post(() -> {
                List<Discovery.Device> manual = manualDevices();
                manual.removeIf(x -> x.host.equals(ip));   // replace an older entry for the same address
                manual.add(d);
                saveManual(manual);
                devices = withManual(devices);              // show it in the list right away
                tvPicked = true;
                selectDevice(d);
                DevicePicker.close();
            });
        });
    }

    private void forgetManual(Discovery.Device d) {
        if (ir.handles(d.host)) ir.forget(d.host);
        List<Discovery.Device> manual = manualDevices();
        manual.removeIf(x -> x.host.equals(d.host));
        saveManual(manual);
        devices.removeIf(x -> x.host.equals(d.host) && isManual(x));   // discovered copies stay
        if (d.host.equals(host)) {
            if (!devices.isEmpty()) selectDevice(devices.get(0));   // fall back to another TV
            else {                                                  // that was the only TV: disconnect and forget it
                cast.disconnect(); atv.disconnect();
                host = null; devName = null; st = null; adbSt = null;
                prefs.edit().remove("host").remove("name").apply();
            }
        }
        sync();
    }

    /** Tailscale: Flingport has no VPN of its own; the official app puts the phone on the tailnet. */
    private void remoteAccess() {
        String title = L.t("Удалённый доступ");
        if (!Tailnet.installed(this)) {
            ui.ask(this, title,
                    L.t("Чтобы управлять телевизором вне дома, установите Tailscale на телефон и на ТВ. На ТВ его установит Flingport для ПК — из «Каталога»."),
                    null, new String[]{L.t("Установить Tailscale"), L.t("Отмена")},
                    new Runnable[]{() -> Tailnet.openStore(this), null});
        } else {
            ui.ask(this, title,
                    Tailnet.vpnActive(this)
                            ? L.t("Tailscale включён. Добавьте ТВ по адресу из Tailscale.")
                            : L.t("Tailscale выключен. Включите его, чтобы управлять телевизором вне дома."),
                    null, new String[]{L.t("Добавить ТВ…"), L.t("Открыть Tailscale"), L.t("Отмена")},
                    new Runnable[]{this::askIp, () -> Tailnet.open(this), null});
        }
    }

    // ================================================================ playback actions

    private void togglePlay() {
        if (tvMedia()) {
            tvKey(Atv.PLAY_PAUSE);
            adbSt.elapsed = adbSt.elapsedNow(); adbSt.updatedAt = SystemClock.elapsedRealtime();
            adbSt.state = adbSt.playing() ? "PAUSED" : "PLAYING";
            adbNext = 0; main.postDelayed(this::pollAdb, 1200);
            sync(); return;
        }
        if (st == null) return;
        if (paired() || (st.stuck() && adbOk())) { tvKey(Atv.PLAY_PAUSE); return; }
        if (st.stuck()) { showError(L.t("Телевизор игнорирует паузу по Chromecast (так ведёт себя YouTube на ТВ). Нажмите «Связать с ТВ» ниже — пауза будет работать как кнопка пульта.")); return; }
        if (st.playing()) cast.pause(); else cast.play();
        st = cast.status();   // Cast updates its status optimistically without onStatus
        sync();
    }

    private void seek(int s) {
        Cast.Status v = view();
        if (v == null) return;
        double target = Math.max(0, v.elapsedNow() + s);
        if (v.duration > 0) target = Math.min(target, v.duration);
        seekTo(target);
    }

    /** A Cast session playing the same thing seeks to the exact second. Its own position can be
     *  wrong (YouTube started from a phone reports ~0 s), so the target comes from the TV (view()),
     *  else seeking "+30 s" jumped back to the start. */
    private boolean castSeeks(Cast.Status v) {
        // Only Flingport's own cast: YouTube's Cast session on these TVs jumps to 0:00 and pauses on SEEK
        return st != null && v == st && st.hasMedia() && !st.stuck() && !ytOnTv(st);
    }

    /** n presses of fast-forward (n > 0) or rewind, then Play: YouTube on the TV treats them as
     *  scrubbing (paused) and jumps only on Play. One ADB command for all. */
    private void seekKeys(int n, boolean resume) {
        if (n == 0) return;
        final int code = n > 0 ? Atv.FFWD : Atv.REWIND, k = Math.min(Math.abs(n), 60);
        final String h = host;
        if (!fast.ready(h) && !paired() && adbOk() && h != null) {
            StringBuilder cmd = new StringBuilder("input keyevent");
            for (int i = 0; i < k; i++) cmd.append(' ').append(code);
            bg(() -> {
                try {
                    adb.shell(h, cmd.toString());
                    if (resume) { Thread.sleep(900); adb.shell(h, "input keyevent 126"); }   // Play applies the jump
                } catch (Exception ignored) {}
            });
        } else if (fast.ready(h)) {                                    // the open channel: the presses at once
            for (int i = 0; i < k; i++) tvKey(code);
            if (resume) main.postDelayed(() -> tvKey(126), 900);      // Play applies the jump
        } else {
            for (int i = 0; i < k; i++) tvKey(code);
            if (resume) tvKey(126);
        }
        adbNext = 0; main.postDelayed(this::pollAdb, 1500);
    }

    /** Seek to a second: exactly over Cast when it plays this; else by presses on the TV. */
    private void seekTo(double target) {
        Cast.Status v = view();
        if (v == null) return;
        if (ytOnTv(v) && ytExact()) { ytDo(() -> yt.seekTo(target)); return; }   // to the second
        if (castSeeks(v)) {
            cast.seekTo(target);
            adbNext = 0; main.postDelayed(this::pollAdb, 1500);
            return;
        }
        if (tvMedia() || v.stuck()) {
            if (!paired() && !adbOk()) { showError(L.t("Перемотка этого видео работает только после «Связать с ТВ» — кнопка ниже.")); return; }
            seekKeys((int) Math.round((target - v.elapsedNow()) / 10.0), v.playing());
            return;
        }
        cast.seekTo(target);
    }

    private final Runnable seekNow = () -> {
        Cast.Status v = view();
        if (v != null && v.duration > 0) seekTo(v.duration * nowProg.value / 100.0);
    };

    private void copyLink() {
        Cast.Status v = view();
        if (v == null || v.contentId == null) return;
        String url = "https://youtu.be/" + v.contentId + "?t=" + (int) v.elapsedNow();
        android.content.ClipboardManager cb = getSystemService(android.content.ClipboardManager.class);
        if (cb != null) cb.setPrimaryClip(android.content.ClipData.newPlainText("YouTube", url));
        say(L.t("Ссылка с текущим моментом скопирована."));
    }

    private static String speedLabel(double r) {
        String n = r == Math.rint(r) ? String.valueOf((int) r) : String.valueOf(r).replace('.', ',');
        return n + "×";
    }

    private void askSpeed() {
        final double[] rates = {0.5, 0.75, 1, 1.25, 1.5, 2};
        String[] labels = new String[rates.length + 1];
        Runnable[] acts = new Runnable[rates.length + 1];
        for (int i = 0; i < rates.length; i++) {
            final double r = rates[i];
            labels[i] = speedLabel(r);
            acts[i] = () -> {
                if (ytOnTv(view()) && ytExact()) { ytDo(() -> yt.speed(r)); xSpeed.setText(speedLabel(r)); }
                else { cast.setRate(r); st = cast.status(); sync(); }
            };
        }
        labels[rates.length] = L.t("Отмена");
        ui.ask(this, L.t("Скорость"), null, null, labels, acts);
    }

    private static final java.util.regex.Pattern VOL_GET = java.util.regex.Pattern.compile("volume is (\\d+) in range \\[0\\.\\.(\\d+)\\]");
    private volatile int volWant = -1;                            // the slider's latest value, 0..100

    /** HDMI-CEC "fixed volume": the box's own level stays at its top and its volume keys go to the
     *  TV over CEC. The keys work; a level to show on a slider doesn't exist. */
    private boolean volFixed(String h) { return h != null && prefs.getBoolean("vol_fixed_" + h, false); }
    private boolean volBusy;                                      // main thread only
    private final java.util.Set<String> volSetRefused = java.util.Collections.synchronizedSet(new java.util.HashSet<>());   // hosts whose shell may not --set (Android 14+)

    /** The TV's own volume (0..100 on the slider) over ADB: absolute, works for any app.
     *  One worker at a time walks to the latest value: it reads the TV's level before every
     *  step, so the direction always comes from the TV, never from an older reading, and
     *  overlapping walks can't add up. */
    private void setTvVolume(int pct) {
        final String h = host;
        if (h == null) return;
        volWant = pct;
        if (volBusy) return;
        volBusy = true;
        bg(() -> {
            int cur = -1, max = -1, stuck = 0;
            try {
                for (int round = 0; round < 60 && stuck < 3 && h.equals(host); round++) {
                    java.util.regex.Matcher m = VOL_GET.matcher(sh(h, "cmd media_session volume --stream 3 --get"));
                    if (!m.find()) { Diag.log("vol", "no level from " + h); break; }
                    int was = cur;
                    cur = Integer.parseInt(m.group(1));
                    max = Integer.parseInt(m.group(2));
                    tvVol = cur; tvVolMax = max;
                    int want = volWant, level = Math.round(want * max / 100f);
                    if (level == cur) {
                        if (want == volWant) break;
                        continue;
                    }
                    stuck = was == cur ? stuck + 1 : 0;              // keys that change nothing: stop, don't keep pressing
                    if (!volSetRefused.contains(h)) {
                        m = VOL_GET.matcher(sh(h, "cmd media_session volume --stream 3 --set " + level
                                + "; cmd media_session volume --stream 3 --get"));
                        if (m.find() && Integer.parseInt(m.group(1)) != cur) { stuck = 0; continue; }
                        volSetRefused.add(h);                         // Android 14 refuses --set from the shell (AUDIO_MEDIA_VOLUME)
                        Diag.log("vol", h + ": --set refused, volume keys");
                    }
                    int n = Math.min(Math.abs(level - cur), 3);        // a few keys, then look again: the TV drops keys sent too fast
                    StringBuilder k = new StringBuilder("input keyevent");
                    for (int i = 0; i < n; i++) k.append(level > cur ? " 24" : " 25");
                    sh(h, k.toString());
                    Thread.sleep(120);
                }
            } catch (Exception e) {
                Diag.log("vol", "set: " + e);
            }
            final int now = cur, top = max, asked = volWant;
            final boolean dead = stuck >= 3;
            main.post(() -> {
                volBusy = false;
                if (dead && top > 0 && now == top && !volFixed(h)) {   // keys go out, the box's level stays at the top
                    prefs.edit().putBoolean("vol_fixed_" + h, true).apply();
                    Diag.log("vol", h + ": fixed volume (HDMI-CEC), slider hidden; volume keys go to the TV");
                }
                Diag.log("vol", "want " + asked + "%: " + now + " of " + top + (dead ? " (keys change nothing)" : ""));
                if (!dead && volWant != asked) setTvVolume(volWant);    // the slider moved while the last steps went
                else sync();
            });
        });
    }

    private final Runnable sendVolume = () -> {
        if (volPending < 0) return;
        TvLink k = own();
        if (k != null && k.volume(host) >= 0) k.setVolume(host, volPending);   // the TV's own remote knows its volume (LG)
        else if (adbOk() && !isSamsung()) setTvVolume(volPending);             // the TV's volume, whatever plays
        else if (atv.volume(host) != null) walkAtv(volPending);               // no ADB: the remote session tells the level
        else { cast.setVolume(volPending); st = cast.status(); }
        volPending = -1;
    };

    private boolean atvWalking;
    private volatile int atvWant = -1;

    /** The device's own level (0–100 of its scale) with no ADB: its volume keys over the remote
     *  session, a few at a time, reading back the level it tells (RemoteSetVolumeLevel). */
    private void walkAtv(int pct) {
        final String h = host;
        atvWant = pct;
        if (atvWalking || h == null) return;
        atvWalking = true;
        bg(() -> {
            int last = -1, stuck = 0;
            try {
                for (int round = 0; round < 80 && stuck < 4 && h.equals(host); round++) {
                    int[] v = atv.volume(h);
                    if (v == null) break;
                    int want = Math.round(atvWant * v[1] / 100f);
                    if (v[0] == want) break;
                    stuck = v[0] == last ? stuck + 1 : 0;          // keys that change nothing: stop
                    last = v[0];
                    atv.key(h, want > v[0] ? Atv.VOL_UP : Atv.VOL_DOWN);
                    Thread.sleep(300);                               // the TV drops keys sent faster
                }
            } catch (InterruptedException ignored) {}
            main.post(() -> { atvWalking = false; sync(); });
        });
    }

    @Override public void onVolume() { main.post(this::sync); }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (blocked) return super.onKeyDown(code, e);
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && ir.handles(host) && volKeys()) {
            if (e.getRepeatCount() == 0) ir.down(host, code == KeyEvent.KEYCODE_VOLUME_UP ? Atv.VOL_UP : Atv.VOL_DOWN);   // held: IR repeats
            return true;
        }
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && host != null && volKeys()) {
            boolean up = code == KeyEvent.KEYCODE_VOLUME_UP;
            if (paired() || adbOk() || volNet() != null) tvKey(up ? Atv.VOL_UP : Atv.VOL_DOWN);
            else if (st != null && st.volume >= 0) {
                int v = Math.max(0, Math.min(100, (volPending >= 0 ? volPending : st.volume) + (up ? 5 : -5)));
                volPending = v;
                castVol.set(v);
                castVolNum.setText(String.valueOf(v));
                main.removeCallbacks(sendVolume);
                main.postDelayed(sendVolume, 150);
            } else return super.onKeyDown(code, e);
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (blocked) return super.onKeyUp(code, e);
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && ir.handles(host) && volKeys()) { ir.up(); return true; }
        if ((code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) && host != null && volKeys()
                && (paired() || adbOk() || volNet() != null || (st != null && st.volume >= 0))) return true;
        return super.onKeyUp(code, e);
    }

    private boolean volKeys() { return prefs.getBoolean("volKeys", true); }

    // ================================================================ voice

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (blocked || req == REQ_NOTIFY) return;   // without it the playback controls just stay hidden
        if (req == REQ_MIC && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) dictation().start();
        else if (req == REQ_MIC) showError(L.t("Без доступа к микрофону голосовой ввод не работает."), micFix());
    }

    private Dictation dictation() {
        if (dictation == null) dictation = new Dictation(this, new Dictation.Listener() {
            @Override public void onState(boolean on) { voice = on; sync(); }
            @Override public void onPartial(String text) {          // shown on the phone only: the TV gets the final text
                typeClearing = true;
                typeEdit.setText(text);
                typeEdit.setSelection(text.length());
                typeClearing = false;
            }
            @Override public void onText(String text) {
                typeClearing = true;
                typeEdit.setText("");
                typeClearing = false;
                typedSent = "";
                typeOnTv(text);
            }
            @Override public void onError(String message) {
                typeClearing = true;
                typeEdit.setText("");
                typeClearing = false;
                showError(message);
            }
        });
        return dictation;
    }

    /** Hold to talk; a short tap starts it and the recognizer stops at a pause. */
    private boolean micTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                v.setPressed(true);
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                micDown = SystemClock.uptimeMillis();
                micWasOn = voice;
                if (voice) { dictation().stop(); return true; }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                    return true;
                }
                dictation().start();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                v.setPressed(false);
                if (!micWasOn && voice && SystemClock.uptimeMillis() - micDown > 400) dictation().stop();
                return true;
        }
        return true;
    }

    // ================================================================ images / oEmbed

    interface StrCb { void on(String s); }

    private void fetchYoutubeTitle(String id, StrCb cb) {
        if (ytTitles.containsKey(id)) { cb.on(ytTitles.get(id)); return; }
        bg(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=" + id).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                try (InputStream in = c.getInputStream()) {
                    JSONObject o = new JSONObject(new String(Cast.readAll(in), "UTF-8"));
                    String t = o.optString("title", null);
                    String a = o.optString("author_name", null);
                    main.post(() -> {
                        ytTitles.put(id, t);
                        if (a != null) ytTitles.put(id + "#author", a);
                        cb.on(t);
                    });
                }
            } catch (Exception ignored) {}
        });
    }

    private void loadImage(String url, Ui.Artwork into) {
        if (url == null) { into.url = null; into.setBitmap(null); return; }
        if (url.equals(into.url)) return;
        into.url = url;
        Bitmap cached = images.get(url);
        into.setBitmap(cached);
        if (cached != null) return;
        bg(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream()) {
                    Bitmap b = BitmapFactory.decodeStream(in);
                    if (b != null) main.post(() -> {
                        images.put(url, b);
                        if (url.equals(into.url)) into.setBitmap(b);
                    });
                }
            } catch (Exception ignored) {}
        });
    }

    // ================================================================ UI construction

    // ================================================================ arranging the remote

    // ================================================================ the person's own keys

    private CustomKeys custom = new CustomKeys();
    private LinearLayout customGrid;

    private void saveCustom() {
        prefs.edit().putString("custom_keys", custom.toString()).apply();
        buildCustom();
    }

    /** The grid: each key a round button with its name under it, then "+". Empty: one line that
     *  says what it is, and "+". Tap: run it; long press: rename / move / remove. */
    private void buildCustom() {
        if (customGrid == null) return;
        customGrid.removeAllViews();
        final int cols = lay.cols == 0 ? (narrow() ? 3 : 4) : narrow() ? Math.min(3, lay.cols) : lay.cols;
        final int ks = Math.round(52 * RemoteLayout.SIZE[lay.size]);
        if (custom.keys.isEmpty() && !editLayout) return;
        if (custom.keys.isEmpty()) {
            TextView hint = ui.text(L.t("Свои кнопки: клавиша пульта, приложение, текст или громкость. Добавить — «+»."),
                    13, ui.fgA(0.55f), false);
            customGrid.addView(hint, ui.margins(Ui.lp(-1, -2), 2, 0, 2, 10));
        }
        int n = custom.keys.size() + (editLayout && custom.keys.size() < CustomKeys.MAX ? 1 : 0);
        LinearLayout r = null;
        for (int i = 0; i < n; i++) {
            if (i % cols == 0) {
                r = ui.row();
                r.setGravity(Gravity.TOP);
                customGrid.addView(r, ui.margins(Ui.lp(-1, -2), 0, i == 0 ? 0 : 10, 0, 0));
            }
            LinearLayout cell = ui.col();
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            View key;
            TextView name;
            if (i < custom.keys.size()) {
                final int idx = i;
                final CustomKeys.Key k = custom.keys.get(i);
                String word = k.icon.isEmpty() ? shortWord(k) : null;
                key = ui.key(k.icon.isEmpty() ? null : k.icon, word, ks, false, v -> { if (editLayout) customMenu(v, idx); else runCustom(k); });
                key.setOnLongClickListener(v -> { customMenu(v, idx); return true; });
                key.setContentDescription(k.label);
                name = ui.text(k.label, 12, ui.fgA(0.7f), false);
            } else {
                key = ui.key(null, "+", ks, false, v -> addCustom());
                ((TextView) ((FrameLayout) key).getChildAt(0)).setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, ks * 0.42f);
                key.setContentDescription(L.t("Добавить кнопку"));
                name = ui.text(L.t("Добавить"), 12, ui.fgA(0.5f), false);
            }
            cell.addView(key, Ui.lp(ui.dp(ks), ui.dp(ks)));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER);
            cell.addView(name, ui.margins(Ui.lp(-1, -2), 0, 5, 0, 0));
            r.addView(cell, Ui.lpW(1));
        }
        for (int i = n % cols == 0 ? cols : n % cols; i < cols; i++) r.addView(new View(this), Ui.lpW(1));   // the last row keeps the columns
    }

    /** A key without a glyph shows a short word: "OK", "5", "CH+", the first letters of its name. */
    private static String shortWord(CustomKeys.Key k) {
        String l = k.label.trim();
        if ("k".equals(k.kind)) {
            switch (k.value) {
                case "166": return "CH+";
                case "167": return "CH−";
                case "183": return "●";
                case "184": return "●";
                case "185": return "●";
                case "186": return "●";
            }
        }
        if (l.length() <= 3) return l;
        return "v".equals(k.kind) ? k.value + "%" : l.substring(0, 2);
    }

    private void runCustom(CustomKeys.Key k) {
        if (host == null) { showError(L.t("Устройство не выбрано")); return; }
        switch (k.kind) {
            case "k": tvKey(Integer.parseInt(k.value)); break;
            case "a":
                if (SamsungProto.parseLink(k.value) != null) launchTile(new String[]{k.label, k.value, ""});
                else launchTile(new String[]{k.label, "", k.value});
                break;
            case "t": typeOnTv(k.value); break;
            case "v": {
                int v = Integer.parseInt(k.value);
                AudioChain.Hop m = host == null ? null : chain().main;
                if (m != null && m.via == AudioChain.VIA_NET) walkBehind(m.host, v);   // the TV / receiver behind the box: there at once
                else { volPending = v; main.removeCallbacks(sendVolume); main.post(sendVolume); }
                break;
            }
            default:
        }
    }

    private void customMenu(View anchor, int idx) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, L.t("Переименовать"));
        if (idx > 0) pm.getMenu().add(0, 2, 1, L.t("Сдвинуть левее"));
        if (idx < custom.keys.size() - 1) pm.getMenu().add(0, 3, 2, L.t("Сдвинуть правее"));
        pm.getMenu().add(0, 4, 3, L.t("Удалить"));
        pm.setOnMenuItemClickListener(it -> {
            switch (it.getItemId()) {
                case 1: renameCustom(idx); break;
                case 2: custom.move(idx, -1); saveCustom(); break;
                case 3: custom.move(idx, 1); saveCustom(); break;
                case 4: custom.keys.remove(idx); saveCustom(); break;
                default:
            }
            return true;
        });
        pm.show();
    }

    private void renameCustom(int idx) {
        final CustomKeys.Key k = custom.keys.get(idx);
        final EditText e = ui.field(L.t("Название"), false);
        e.setText(k.label);
        e.setSelection(e.length());
        ui.ask(this, L.t("Название кнопки"), null, e, new String[]{L.t("Отмена"), L.t("Сохранить")}, new Runnable[]{null, () -> {
            String t = e.getText().toString().trim();
            if (!t.isEmpty()) { k.label = t.length() > 24 ? t.substring(0, 24) : t; saveCustom(); }
        }});
    }

    /** "+": the catalogue by group, then apps from the TV, text and a volume level. */
    private void addCustom() {
        LinearLayout col = ui.col();
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        for (CustomKeys.Choice[] g : CustomKeys.GROUPS) {
            col.addView(pickerHeader(L.t(g[0].label)));
            LinearLayout grid = null;
            for (int i = 1; i < g.length; i++) {
                if ((i - 1) % 3 == 0) { grid = ui.row(); col.addView(grid, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 6)); }
                final CustomKeys.Choice c = g[i];
                TextView chip = ui.chip(L.t(c.label), v -> {
                    if (dlg[0] != null) dlg[0].dismiss();
                    custom.add(new CustomKeys.Key("k", String.valueOf(c.code), L.t(c.label), c.icon));
                    saveCustom();
                });
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setGravity(Gravity.CENTER);
                grid.addView(chip, ui.margins(Ui.lpW(1), 3, 0, 3, 0));
            }
            for (int i = (g.length - 1) % 3; i != 0 && i < 3; i++) grid.addView(new View(this), ui.margins(Ui.lpW(1), 3, 0, 3, 0));
        }
        col.addView(pickerHeader(L.t("Другое")));
        col.addView(ui.row(L.t("Приложение с ТВ"), "tv_play", null, false, v -> { dlg[0].dismiss(); addCustomApp(); }));
        col.addView(ui.row(L.t("Свой текст"), "send", null, false, v -> { dlg[0].dismiss(); addCustomText(); }));
        col.addView(ui.row(L.t("Громкость на уровень"), "spk_wave", null, false, v -> { dlg[0].dismiss(); addCustomVolume(); }));
        android.widget.ScrollView sv = new android.widget.ScrollView(this) {
            @Override protected void onMeasure(int w, int hs) {
                int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.6f);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        sv.addView(col);
        dlg[0] = ui.ask(this, L.t("Добавить кнопку"), null, sv, new String[]{L.t("Отмена")}, new Runnable[]{null});
    }

    private TextView pickerHeader(String t) {
        TextView h = ui.label(t);
        h.setPadding(ui.dp(4), ui.dp(12), 0, ui.dp(6));
        return h;
    }

    private void addCustomApp() {
        List<String[]> list = apps();
        if (list.isEmpty()) { say(L.t("Сначала добавьте приложение на плитки — его можно будет поставить и сюда.")); return; }
        LinearLayout col = ui.col();
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        for (String[] a : list) {
            final String what = !a[2].isEmpty() ? a[2] : SamsungProto.parseLink(a[1]) != null ? a[1] : null;
            if (what == null) continue;
            col.addView(ui.row(a[0], "tv_play", null, false, v -> {
                dlg[0].dismiss();
                custom.add(new CustomKeys.Key("a", what, a[0], ""));
                saveCustom();
            }));
        }
        dlg[0] = ui.ask(this, L.t("Приложение с ТВ"), null, col, new String[]{L.t("Отмена")}, new Runnable[]{null});
    }

    private void addCustomText() {
        final EditText text = ui.field(L.t("Что напечатать на ТВ"), false);
        final EditText name = ui.field(L.t("Название кнопки"), false);
        LinearLayout col = ui.col();
        col.addView(text);
        col.addView(name, ui.margins(Ui.lp(-1, -2), 0, 10, 0, 0));
        ui.ask(this, L.t("Свой текст"), L.t("Кнопка напечатает этот текст в поле, открытом на ТВ (поиск, логин)."), col,
                new String[]{L.t("Отмена"), L.t("Добавить")}, new Runnable[]{null, () -> {
                    String t = text.getText().toString();
                    if (t.isEmpty()) return;
                    String n = name.getText().toString().trim();
                    custom.add(new CustomKeys.Key("t", t, n.isEmpty() ? (t.length() > 12 ? t.substring(0, 12) + "…" : t) : n, "send"));
                    saveCustom();
                }});
    }

    private void addCustomVolume() {
        final EditText lvl = ui.field("20", false);
        lvl.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        ui.ask(this, L.t("Громкость на уровень"), L.t("Кнопка сразу поставит эту громкость (0–100)."), lvl,
                new String[]{L.t("Отмена"), L.t("Добавить")}, new Runnable[]{null, () -> {
                    String v = lvl.getText().toString().trim();
                    if (!CustomKeys.valid("v", v)) { say(L.t("Нужно число от 0 до 100.")); return; }
                    custom.add(new CustomKeys.Key("v", v, L.f("Громкость %s", v), "spk_wave"));
                    saveCustom();
                }});
    }

    /** The remote as the person arranged it (prefs "remote_layout"); RemoteLayout validates it. */
    private RemoteLayout lay = new RemoteLayout();
    /** Arranging now (the pencil): the blocks show their bars, hidden ones stay dimmed. */
    private boolean editLayout;
    /** The layout before arranging began: Back puts it back. */
    private RemoteLayout layBefore;
    private LinearLayout editPanel, blocksBox, volKeysRow;
    private final Map<String, Block> blocks = new java.util.HashMap<>();
    private Block linkBlock;
    private final List<TextView> presetChips = new ArrayList<>();
    private Object backCb;
    private Block dragBlock;
    private int dragFrom, dragTo;
    private float dragY;
    private boolean dragSettling, dragReady;
    private View editKey;

    /** One block of the remote: its bar (only while arranging: name, up, down, shown) over its views. */
    private final class Block extends LinearLayout {
        final String id;
        final LinearLayout bar, body;
        final View up, down;
        final Ui.M3Switch shown;

        Block(String id, String title) {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            this.id = id;
            bar = ui.row();
            bar.setBackground(ui.round(ui.surfVar, 12));
            bar.setPadding(ui.dp(12), ui.dp(4), ui.dp(6), ui.dp(4));
            if (!id.equals("link")) {
                View grip = ui.key("grip", null, 34, false, null);
                grip.setBackground(null);
                grip.setContentDescription(L.t("Перетащить"));
                grip.setOnTouchListener((v, e) -> gripTouch(this, e));
                bar.addView(grip, ui.margins(Ui.lp(ui.dp(34), ui.dp(34)), -8, 0, 2, 0));
            }
            TextView t = ui.text(title, 13, ui.onSurfVar, true);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            bar.addView(t, Ui.lpW(1));
            up = ui.key("up", null, 34, false, v -> moveBlock(id, -1));
            up.setContentDescription(L.t("Выше"));
            bar.addView(up, ui.margins(Ui.lp(ui.dp(34), ui.dp(34)), 4, 0, 0, 0));
            down = ui.key("down", null, 34, false, v -> moveBlock(id, 1));
            down.setContentDescription(L.t("Ниже"));
            bar.addView(down, ui.margins(Ui.lp(ui.dp(34), ui.dp(34)), 6, 0, 0, 0));
            shown = ui.new M3Switch(true);
            shown.setContentDescription(title);
            shown.onChange = () -> { lay.setHidden(id, !shown.on); applyLayout(); };
            bar.addView(shown, ui.margins(Ui.lp(-2, -2), 10, 0, 2, 0));
            bar.setVisibility(View.GONE);
            bar.setLayoutParams(ui.margins(Ui.lp(-1, -2), 4, 6, 4, 6));
            if (!id.equals("link")) addView(bar);                     // the link card puts the bar in itself
            body = new LinearLayout(MainActivity.this) {
                // while arranging, the keys don't go to the TV; the tiles still drag
                @Override public boolean onInterceptTouchEvent(MotionEvent e) {
                    return (editLayout && !id.equals("apps") && !id.equals("custom")) || super.onInterceptTouchEvent(e);
                }
            };
            body.setOrientation(VERTICAL);
            addView(body, Ui.lp(-1, -2));
        }
    }

    private Block block(String id, String title) {
        Block b = new Block(id, title);
        blocks.put(id, b);
        blocksBox.addView(b, Ui.lp(-1, -2));
        return b;
    }

    /** The d-pad and volume keys: the screen's scale (padScale) times the chosen size, never wider than the card. */
    private float keyScale() {
        int w = Math.min(getResources().getConfiguration().screenWidthDp, 508);   // tablets: the 480 dp column
        float base = padScale(), fit = w <= 0 ? 1f : (w - 76) / 314f;
        return Math.max(0.6f, Math.min(base * RemoteLayout.SIZE[lay.size], Math.max(base, fit)));
    }

    private boolean analogBuilt;
    private int heldKey = -1;
    private boolean heldByTv;
    private final Runnable heldRepeat = new Runnable() {
        @Override public void run() {
            if (heldKey < 0) return;
            tvKey(heldKey);
            main.postDelayed(this, 110);
        }
    };

    /** A paired Android TV gets the key down and repeats it itself; any other TV gets presses on a timer. */
    private void holdDown(int code) {
        holdUp(heldKey);
        final String h = host;
        if (h == null) return;
        boolean vol = code == Atv.VOL_UP || code == Atv.VOL_DOWN || code == Atv.MUTE;
        heldKey = code;
        heldByTv = own() == null && atv.paired(h) && !(vol && volNet() != null);
        if (heldByTv) { atv.hold(h, code, true); return; }
        tvKey(code);
        if (code != Atv.OK && code != Atv.HOME && code != Atv.BACK && code != Atv.MUTE) main.postDelayed(heldRepeat, 420);
    }

    private void holdUp(int code) {
        if (heldKey < 0 || code != heldKey) return;
        main.removeCallbacks(heldRepeat);
        if (heldByTv && host != null) atv.hold(host, heldKey, false);
        heldKey = -1;
    }

    private View volHold(View k, int code) {
        k.setOnTouchListener((v, e) -> {
            if (ir.handles(host)) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); ir.down(host, code); }
                else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) ir.up();
                return false;
            }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    v.setPressed(true);
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    holdDown(code);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    holdUp(code);
                    break;
            }
            return true;
        });
        return k;
    }

    private LinearLayout buildAnalog(float kf) {
        LinearLayout dp = ui.col();
        dp.setGravity(Gravity.CENTER_HORIZONTAL);
        dp.setPadding(0, ui.dp(8), 0, ui.dp(6));
        AnalogPad pad = new AnalogPad(this, ui, new AnalogPad.Listener() {
            @Override public void key(int code) { tvKey(code); }
        });
        int size = ui.dp(Math.min(256 * kf, 300));
        dp.addView(pad, Ui.lp(size, size));
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, ui.dp(10), 0, 0);
        View back = fast.hold(ui.key("back", null, 50 * kf, false, v -> tvKey(Atv.BACK)), Atv.BACK, () -> host);
        back.setContentDescription(L.t("Назад"));
        View home = fast.hold(ui.key("home", null, 50 * kf, false, v -> tvKey(Atv.HOME)), Atv.HOME, () -> host);
        home.setContentDescription(L.t("Домой"));
        row.addView(back);
        row.addView(new View(this), Ui.lp(ui.dp(96 * kf), 1));
        row.addView(home);
        dp.addView(row);
        TextView hint = ui.text(L.t("Край круга или наклон — стрелки. Центр: касание — OK, удержание — «Назад»."), 12, ui.fgA(0.4f), false);
        hint.setGravity(Gravity.CENTER);
        dp.addView(hint, ui.margins(Ui.lp(-1, -2), 10, 8, 10, 14));
        return dp;
    }

    private LinearLayout buildDpad(float kf) {
        analogBuilt = prefs.getBoolean("analog_pad", false);
        if (analogBuilt) return buildAnalog(kf);
        // one ring for the thumb: arrows on its edge, OK in the middle. Back and Home are wide keys
        // under it, away from the arrows; the volume is a rocker on the right when its block
        // follows this one (volSide), else its own row of keys.
        final boolean side = builtSide = volSide();
        final int ring = ui.dp(208 * kf), arrow = ui.dp(54 * kf), ok = ui.dp(78 * kf), in = ui.dp(6 * kf);
        final int rockW = ui.dp(58 * kf), gap = ui.dp(12 * kf), keyH = ui.dp(48 * kf);
        LinearLayout dp = ui.col();
        dp.setGravity(Gravity.CENTER_HORIZONTAL);
        dp.setPadding(0, ui.dp(8), 0, ui.dp(8));
        LinearLayout top = ui.row();
        top.setGravity(Gravity.CENTER);
        FrameLayout r = new FrameLayout(this);
        r.setBackground(ui.oval(ui.fgA(ui.dark ? 0.06f : 0.05f)));
        String[] names = {"up", "left", "right", "down"};
        int[] codes = {Atv.UP, Atv.LEFT, Atv.RIGHT, Atv.DOWN};
        int[] grav = {Gravity.TOP | Gravity.CENTER_HORIZONTAL, Gravity.START | Gravity.CENTER_VERTICAL,
                Gravity.END | Gravity.CENTER_VERTICAL, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL};
        for (int i = 0; i < 4; i++) {
            final int code = codes[i];
            FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(arrow, arrow, grav[i]);
            kp.setMargins(in, in, in, in);
            r.addView(fast.hold(ui.key(names[i], null, 54 * kf, false, v -> tvKey(code)), code, () -> host), kp);
        }
        r.addView(fast.hold(ui.key(null, "OK", 78 * kf, true, v -> tvKey(Atv.OK)), Atv.OK, () -> host),
                new FrameLayout.LayoutParams(ok, ok, Gravity.CENTER));
        top.addView(r, Ui.lp(ring, ring));
        if (side) {
            LinearLayout rock = ui.col();
            rock.setBackground(ui.round(ui.tonal, 29 * kf));
            rock.setClipToOutline(true);
            rock.addView(rockKey("spk_plus", "Громче", Atv.VOL_UP, kf), new LinearLayout.LayoutParams(-1, 0, 1));
            View line = new View(this);
            line.setBackgroundColor(ui.fgA(0.1f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(rockW / 2, Math.max(1, ui.dp(1)));
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            rock.addView(line, lp);
            rock.addView(rockKey("spk_minus", "Тише", Atv.VOL_DOWN, kf), new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout.LayoutParams rp = Ui.lp(rockW, ring);
            rp.setMargins(gap, 0, 0, 0);
            top.addView(rock, rp);
        }
        dp.addView(top);
        LinearLayout low = ui.row();
        low.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, keyH, 1);
        low.addView(wideKey("back", "Назад", Atv.BACK, kf), bp);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, keyH, 1);
        hp.setMargins(ui.dp(8 * kf), 0, 0, 0);
        low.addView(wideKey("home", "Домой", Atv.HOME, kf), hp);
        if (side) {
            View mute = ui.key("spk_slash", null, 48 * kf, false, v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); tvKey(Atv.MUTE); });
            mute.setContentDescription(L.t("Без звука"));
            volHold(mute, Atv.MUTE);
            FrameLayout box = new FrameLayout(this);                  // under the rocker, on its axis
            box.addView(mute, new FrameLayout.LayoutParams(keyH, keyH, Gravity.CENTER));
            LinearLayout.LayoutParams mp = Ui.lp(rockW, keyH);
            mp.setMargins(gap, 0, 0, 0);
            low.addView(box, mp);
        }
        dp.addView(low, ui.margins(Ui.lp(ring + (side ? gap + rockW : 0), -2), 0, 12, 0, 0));
        return dp;
    }

    private boolean builtSide;                                      // the d-pad was built with the rocker

    /** The volume keys sit beside the d-pad when the volume block comes right after the pad block
     *  and both are shown; moved elsewhere, the volume is a row of its own again. */
    private boolean volSide() {
        // The rocker beside the ring pushed the arrows off centre and made a third volume control next to
        // the sliders: the ring stays in the middle, the volume is one line under it (keys or one slider).
        return false;
    }

    /** Half of the volume rocker. */
    private View rockKey(String glyph, String name, int code, float kf) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(ui.rippleRound(0x00000000, 0));
        ImageView i = new ImageView(this);
        i.setImageDrawable(new Ui.Glyph(glyph, ui.onTonal, 1.3f));
        int is = ui.dp(26 * kf);
        f.addView(i, new FrameLayout.LayoutParams(is, is, Gravity.CENTER));
        f.setClickable(true);
        f.setContentDescription(L.t(name));
        f.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); tvKey(code); });
        volHold(f, code);
        return f;
    }

    /** Back / Home: a wide key with its name, an easy target away from the arrows. */
    private View wideKey(String glyph, String name, int code, float kf) {
        LinearLayout k = ui.row();
        k.setGravity(Gravity.CENTER);
        k.setBackground(ui.rippleRound(ui.tonal, 24 * kf));
        ImageView i = new ImageView(this);
        i.setImageDrawable(new Ui.Glyph(glyph, ui.onTonal, glyph.equals("back") ? 2.0f : 1.3f));
        int is = ui.dp(20 * kf);
        k.addView(i, Ui.lp(is, is));
        TextView t = ui.text(L.t(name), 14 * Math.min(1f, kf), ui.onTonal, true);
        t.setSingleLine(true);
        t.setPadding(ui.dp(7 * kf), 0, 0, 0);
        k.addView(t);
        k.setClickable(true);
        k.setContentDescription(L.t(name));
        k.setOnClickListener(v -> tvKey(code));
        k.setHapticFeedbackEnabled(true);
        return fast.hold(k, code, () -> host);
    }

    private LinearLayout buildVolKeys(float kf) {
        LinearLayout vk = ui.row();
        vk.setGravity(Gravity.CENTER);
        vk.setPadding(ui.dp(6), ui.dp(12), ui.dp(6), ui.dp(4));
        String[][] vol = {{"spk_minus", "Тише"}, {"spk_slash", "Без звука"}, {"spk_plus", "Громче"}};
        int[] codes = {Atv.VOL_DOWN, Atv.MUTE, Atv.VOL_UP};
        for (int i = 0; i < 3; i++) {
            final int code = codes[i];
            View k = ui.key(vol[i][0], null, 56 * kf, false, v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); tvKey(code); });
            k.setContentDescription(L.t(vol[i][1]));
            volHold(k, code);
            LinearLayout.LayoutParams kp = Ui.lp(ui.dp(56 * kf), ui.dp(56 * kf));
            kp.setMargins(ui.dp(i == 0 ? 0 : 14), 0, ui.dp(i == 2 ? 0 : 14), 0);
            vk.addView(k, kp);
        }
        return vk;
    }

    /** A new key size: the d-pad and the volume keys are made again in their places. */
    private void rebuildKeys() {
        if (dpadBox == null || volKeysRow == null) return;
        float kf = keyScale();
        LinearLayout p = (LinearLayout) dpadBox.getParent();
        int i = p.indexOfChild(dpadBox);
        p.removeView(dpadBox);
        dpadBox = buildDpad(kf);
        p.addView(dpadBox, i);
        p = (LinearLayout) volKeysRow.getParent();
        i = p.indexOfChild(volKeysRow);
        p.removeView(volKeysRow);
        volKeysRow = buildVolKeys(kf);
        p.addView(volKeysRow, i);
    }

    private void moveBlock(String id, int dir) {
        if (id.equals("link")) {
            lay.linkAbove = dir < 0;
            lay.preset = "custom";
        } else if (!lay.move(id, dir)) return;
        applyLayout();
        View b = id.equals("link") ? linkCard : blocks.get(id);       // keep the moved block in sight
        if (b != null) main.post(() -> b.requestRectangleOnScreen(new android.graphics.Rect(0, 0, b.getWidth(), Math.min(b.getHeight(), ui.dp(120))), false));
    }

    private boolean gripTouch(Block b, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (dragBlock != null || dragSettling) return false;
                b.getParent().requestDisallowInterceptTouchEvent(true);
                startDrag(b, e.getRawY());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragBlock == b) dragMove(e.getRawY());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragBlock == b) endDrag();
                return true;
        }
        return true;
    }

    /** The blocks fold to their bars, so the whole order fits under the finger. */
    private void startDrag(Block b, float rawY) {
        dragBlock = b;
        dragFrom = dragTo = lay.order.indexOf(b.id);
        dragY = rawY;
        dragReady = false;
        for (Block x : blocks.values()) x.body.setVisibility(View.GONE);
        b.setTranslationZ(ui.dp(8));
        b.bar.setBackground(ui.round(ui.tonal, 12));
        b.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        blocksBox.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                blocksBox.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (dragBlock == null) return;
                blocksBox.requestRectangleOnScreen(new android.graphics.Rect(0, 0, blocksBox.getWidth(), blocksBox.getHeight()), true);
                blocksBox.post(() -> { dragReady = true; dragMove(dragY); });
            }
        });
    }

    private void dragMove(float rawY) {
        dragY = rawY;
        Block b = dragBlock;
        if (b == null || !dragReady) return;
        int h = b.getHeight(), n = lay.order.size();
        if (h <= 0) return;
        int[] loc = new int[2];
        blocksBox.getLocationOnScreen(loc);
        float top = Math.max(0, Math.min(rawY - h / 2f - loc[1], (n - 1) * h));
        b.setTranslationY(top - dragFrom * h);
        int to = Math.round(top / h);
        if (to == dragTo) return;
        dragTo = to;
        b.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        for (int i = 0; i < n; i++) {
            Block x = blocks.get(lay.order.get(i));
            if (x == null || x == b) continue;
            float shift = i > dragFrom && i <= to ? -h : i < dragFrom && i >= to ? h : 0;
            x.animate().translationY(shift).setDuration(120).start();
        }
    }

    private void endDrag() {
        final Block b = dragBlock;
        if (b == null) return;
        dragBlock = null;
        dragSettling = true;
        final int to = dragTo;
        b.animate().translationY((to - dragFrom) * b.getHeight()).setDuration(120).withEndAction(() -> {
            lay.place(b.id, to);
            settleDrag(b);
            applyLayout();
            main.post(() -> b.requestRectangleOnScreen(new android.graphics.Rect(0, 0, b.getWidth(), Math.min(b.getHeight(), ui.dp(120))), false));
        }).start();
    }

    private void settleDrag(Block b) {
        for (Block x : blocks.values()) {
            x.animate().cancel();
            x.setTranslationY(0);
            x.body.setVisibility(View.VISIBLE);
        }
        b.setTranslationZ(0);
        b.bar.setBackground(ui.round(ui.surfVar, 12));
        dragSettling = false;
    }

    private static void enable(View v, boolean on) { v.setEnabled(on); v.setAlpha(on ? 1f : 0.3f); }

    /** Puts the blocks and the link card where the layout says; the hidden ones go (dimmed while arranging). */
    private void applyLayout() {
        if (blocksBox == null) return;
        if (dpadBox != null && !analogBuilt && builtSide != volSide()) rebuildKeys();
        blocksBox.removeAllViews();
        int n = lay.order.size();
        for (int i = 0; i < n; i++) {
            Block b = blocks.get(lay.order.get(i));
            if (b == null) continue;
            boolean hid = lay.hides(b.id);
            blocksBox.addView(b);
            boolean none = hid || (b.id.equals("custom") && custom.keys.isEmpty());
            b.setVisibility(none && !editLayout ? View.GONE : View.VISIBLE);
            b.bar.setVisibility(editLayout ? View.VISIBLE : View.GONE);
            b.body.setAlpha(editLayout && hid ? 0.35f : 1f);
            b.shown.set(!hid, false);
            enable(b.up, i > 0);
            enable(b.down, i < n - 1);
        }
        if (linkBlock != null) {
            linkBlock.bar.setVisibility(editLayout ? View.VISIBLE : View.GONE);
            linkBlock.shown.set(!lay.hides("link"), false);
            enable(linkBlock.up, !lay.linkAbove);
            enable(linkBlock.down, lay.linkAbove);
        }
        if (root != null && linkCard != null && tvCard != null && nowCard != null && linkCard.getParent() == root) {
            root.removeView(linkCard);                                  // its margins stay with it
            root.addView(linkCard, lay.linkAbove ? root.indexOfChild(tvCard) : root.indexOfChild(nowCard) + 1);
        }
        editPanel.setVisibility(editLayout ? View.VISIBLE : View.GONE);
        for (TextView c : presetChips) ui.setChipActive(c, c.getTag().equals(lay.preset));
        sync();
    }

    private void setEditLayout(boolean on) {
        if (on == editLayout) return;
        if (on) { layBefore = lay.copy(); fillEditPanel(); }
        editLayout = on;
        setEditTiles(on);                                              // the tiles drag and lose ✕ as before
        buildCustom();
        backWhileEditing(on);
        if (on) ctlBox.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        applyLayout();
    }

    /** "Готово" keeps it; Back puts the layout from before back. */
    private void finishEdit(boolean save) {
        if (dragBlock != null) { Block b = dragBlock; dragBlock = null; settleDrag(b); }
        if (save) prefs.edit().putString("remote_layout", lay.toString()).apply();
        else if (layBefore != null) { lay = layBefore; rebuildKeys(); buildApps(); buildCustom(); }
        layBefore = null;
        setEditLayout(false);
        if (save) toast(L.t("Пульт сохранён"));
    }

    /** Another preset, or back to the default: keys, tiles and the panel follow. */
    private void useLayout(RemoteLayout l) {
        lay = l;
        rebuildKeys();
        buildApps();
        buildCustom();
        fillEditPanel();
        applyLayout();
    }

    private static String presetName(String id) {
        switch (id) {
            case "compact": return L.t("Компактный");
            case "large": return L.t("Крупные кнопки");
            default: return L.t("Классический");
        }
    }

    private void fillEditPanel() {
        editPanel.removeAllViews();
        presetChips.clear();
        editPanel.addView(ui.label(L.t("Вид пульта")), ui.margins(Ui.lp(-1, -2), 10, 0, 10, 8));
        LinearLayout pr = ui.row();
        for (int i = 0; i < RemoteLayout.PRESETS.length; i++) {
            final String id = RemoteLayout.PRESETS[i];
            TextView c = ui.chip(presetName(id), v -> useLayout(RemoteLayout.preset(id)));
            c.setTag(id);
            c.setSingleLine(false);
            c.setMaxLines(2);
            c.setMinHeight(ui.dp(40));
            presetChips.add(c);
            LinearLayout.LayoutParams p = Ui.lpW(1);
            p.setMargins(i == 0 ? 0 : ui.dp(3), 0, i == RemoteLayout.PRESETS.length - 1 ? 0 : ui.dp(3), 0);
            pr.addView(c, p);
        }
        editPanel.addView(pr, ui.margins(Ui.lp(-1, -2), 6, 0, 6, 6));
        editPanel.addView(optionRow(L.t("Плиток в ряд"), ui.segmentedCompact(new String[]{L.t("Авто"), "3", "4"},
                lay.cols == 0 ? 0 : lay.cols - 2, i -> { lay.cols = i == 0 ? 0 : i + 2; lay.preset = "custom"; buildApps(); buildCustom(); applyLayout(); })));
        editPanel.addView(optionRow(L.t("Размер кнопок"), ui.segmentedCompact(new String[]{"S", "M", "L"},
                lay.size, i -> { lay.size = i; lay.preset = "custom"; rebuildKeys(); buildApps(); buildCustom(); applyLayout(); })));
        TextView hint = ui.text(L.t("Порядок — тяните блок за точки. Переключатель — показать или скрыть."), 12, ui.fgA(0.5f), false);
        editPanel.addView(hint, ui.margins(Ui.lp(-1, -2), 10, 6, 10, 0));
        LinearLayout btns = ui.row();
        btns.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        TextView reset = ui.text(L.t("Сбросить"), 14, ui.onTonal, false);
        reset.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9));
        reset.setBackground(ui.rippleRound(ui.tonal, 14));
        reset.setOnClickListener(v -> useLayout(new RemoteLayout()));
        btns.addView(reset);
        TextView done = ui.text(L.t("Готово"), 14, ui.accent, true);
        done.setPadding(ui.dp(16), ui.dp(9), ui.dp(16), ui.dp(9));
        done.setBackground(ui.rippleRound(ui.accA(ui.dark ? 0.22f : 0.14f), 14));
        done.setOnClickListener(v -> finishEdit(true));
        btns.addView(done, ui.margins(Ui.lp(-2, -2), 8, 0, 0, 0));
        editPanel.addView(btns, ui.margins(Ui.lp(-1, -2), 6, 8, 6, 4));
    }

    private LinearLayout optionRow(String title, View control) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(10), ui.dp(4), ui.dp(6), ui.dp(4));
        TextView t = ui.text(title, 14, ui.fg, false);
        t.setPadding(0, 0, ui.dp(8), 0);
        r.addView(t, Ui.lpW(1));
        r.addView(control);
        return r;
    }

    /** Back while arranging: the layout from before, not leaving the app. */
    private void backWhileEditing(boolean on) {
        if (Build.VERSION.SDK_INT < 33) return;                        // onBackPressed below
        android.window.OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        if (on && backCb == null) {
            android.window.OnBackInvokedCallback cb = () -> finishEdit(false);
            backCb = cb;
            d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        } else if (!on && backCb != null) {
            d.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) backCb);
            backCb = null;
        }
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (editLayout) { finishEdit(false); return; }
        super.onBackPressed();
    }

    private void buildUi() {
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().getDecorView();   // the insets controller needs the decor to exist
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().getDecorView();                  // creates the decor: no controller before it (Android 17 crashed)
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(ui.dark ? 0 : light, light);
            }
        } else {
            View d = getWindow().getDecorView();
            int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!ui.dark) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            d.setSystemUiVisibility(f);
        }

        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(ui.page));
        scroll = new ScrollView(this) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    pinTouching = true;
                    main.removeCallbacks(pinSnap);
                    if (pinAnim != null) pinAnim.cancel();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    pinTouching = false;
                    main.removeCallbacks(pinSnap);
                    main.post(pinSnap);
                }
                return super.dispatchTouchEvent(e);
            }
            @Override protected boolean overScrollBy(int dx, int dy, int sx, int sy, int rx, int ry, int mx, int my, boolean touch) {
                if (touch && pinActive()) {
                    int[] r = pinRange();
                    int to = sy + dy;
                    if (to < r[0] || to > r[1]) dy = dy / 4;        // outside the remote: the page resists
                }
                return super.overScrollBy(dx, dy, sx, sy, rx, ry, mx, my, touch);
            }
            @Override public void fling(int velocityY) {
                if (pinActive()) return;                            // released: it goes back, it doesn't coast
                super.fling(velocityY);
            }
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                main.removeCallbacks(pinHold);
                main.post(pinHold);
            }
        };
        scroll.setBackgroundColor(ui.page);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(true);                              // nothing under the status bar while scrolling
        root = ui.col();
        root.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(20));
        // phones get the full width, tablets a centered column like the panel
        FrameLayout center = new FrameLayout(this);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        center.addView(root, cp);
        scroll.addView(center);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int max = ui.dp(480);
            if (r - l > max && v.getLayoutParams().width != max) { v.getLayoutParams().width = max; v.requestLayout(); }
        });
        FrameLayout frame = new FrameLayout(this);
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        noticeBar = ui.row();
        noticeBar.setGravity(Gravity.CENTER_VERTICAL);
        noticeBar.setPadding(ui.dp(14), ui.dp(6), ui.dp(8), ui.dp(6));
        noticeBar.setMinimumHeight(ui.dp(48));
        noticeBar.setElevation(ui.dp(10));                          // a clear shadow: it floats above the page
        noticeBar.setVisibility(View.GONE);
        noticeBar.setOnClickListener(v -> hideNotice.run());
        notice = ui.text("", 14, ui.fg, false);
        notice.setLineSpacing(0, 1.15f);
        notice.setCompoundDrawablePadding(ui.dp(10));
        notice.setGravity(Gravity.CENTER_VERTICAL);
        notice.setPadding(0, ui.dp(6), 0, ui.dp(6));
        noticeBar.addView(notice, Ui.lpW(1));
        noticeActs = ui.row();
        noticeActs.setGravity(Gravity.CENTER_VERTICAL);
        noticeBar.addView(noticeActs);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        frame.addView(noticeBar, np);
        setContentView(frame);
        frame.setOnApplyWindowInsetsListener((v, ins) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                top = i.top; bottom = i.bottom; left = i.left; right = i.right;
            } else {
                top = ins.getSystemWindowInsetTop(); bottom = ins.getSystemWindowInsetBottom();
                left = ins.getSystemWindowInsetLeft(); right = ins.getSystemWindowInsetRight();
            }
            scroll.setPadding(left, top, right, bottom);
            int side = ui.dp(14);
            np.setMargins(left + side, 0, right + side, bottom + ui.dp(14));
            np.width = getResources().getConfiguration().screenWidthDp > 520 ? ui.dp(480) : -1;   // tablets: the column's width
            noticeBar.setLayoutParams(np);
            return Build.VERSION.SDK_INT >= 30 ? WindowInsets.CONSUMED : ins.consumeSystemWindowInsets();
        });

        // header
        // two lines: "Flingport" with LIVE, ? and Settings beside it; under them, the full width, what it
        // is and the TV (its dot). No in-app logo: the title lines up with the cards.
        LinearLayout headerBox = ui.col();
        headerBox.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(16));
        LinearLayout header = ui.row();
        LinearLayout ht = ui.col();
        TextView title = ui.text("Flingport", 26, ui.fg, true);
        ht.addView(title);
        subtitleHeader = ui.text(L.t("Пульт и трансляция на телевизор"), 13, ui.fgA(0.5f), false);
        subtitleHeader.setPadding(0, ui.dp(2), 0, 0);
        pathChip = ui.text("", 14, ui.fgA(0.8f), true);                 // ● TV name: green / red / grey
        pathChip.setSingleLine(true);
        pathChip.setEllipsize(TextUtils.TruncateAt.END);
        pathChip.setGravity(Gravity.CENTER_VERTICAL);
        pathChip.setCompoundDrawablePadding(ui.dp(8));
        pathChip.setPadding(0, ui.dp(4), ui.dp(8), ui.dp(4));
        LinearLayout.LayoutParams pc = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pc.topMargin = ui.dp(6);
        pathChip.setOnClickListener(v -> {                              // the dot in words, and a fresh check
            if (host == null) return;
            say(pathLabel());
            main.removeCallbacks(probe); main.post(probe);
        });
        header.addView(ht, Ui.lpW(1));
        liveKey = ui.text("● LIVE", 13, ui.red, true);                // same name as the desktop's LIVE
        liveKey.setGravity(Gravity.CENTER);
        liveKey.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        liveKey.setBackground(ui.rippleRound(Ui.alpha(ui.red, 0.12f), 18));
        liveKey.setContentDescription(L.t("Экран ТВ на телефоне"));
        liveKey.setOnClickListener(v -> openLive());
        header.addView(liveKey, ui.margins(Ui.lp(-2, ui.dp(36)), 0, 0, 8, 0));
        irHide.add(liveKey);
        adbOnly.add(liveKey);
        TextView help = ui.text("?", 20, ui.onTonal, true);          // opens the "How to use" guide
        help.setGravity(Gravity.CENTER);
        help.setBackground(ui.rippleOval(ui.tonal));
        help.setContentDescription(L.t("Как пользоваться"));
        help.setOnClickListener(v -> startTour());
        helpView = help;
        header.addView(help, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        View gear = ui.key("gear", null, 36, false, v -> startActivity(new Intent(this, SettingsActivity.class)));
        gear.setContentDescription(L.t("Настройки"));
        gearView = gear;
        header.addView(gear, ui.margins(Ui.lp(ui.dp(36), ui.dp(36)), 8, 0, 0, 0));
        headerBox.addView(header);
        headerBox.addView(subtitleHeader);
        tvRow = ui.row();
        tvRow.setGravity(Gravity.CENTER_VERTICAL);
        tvRow.addView(pathChip, Ui.lpW(1));
        TextView sw = ui.text(L.t("Сменить"), 15, ui.accent, true);
        sw.setPadding(ui.dp(12), ui.dp(8), ui.dp(4), ui.dp(8));
        sw.setBackground(ui.rippleRound(0, 10));
        sw.setOnClickListener(v -> openPicker());
        tvRow.addView(sw);
        pc.width = ViewGroup.LayoutParams.MATCH_PARENT;
        headerBox.addView(tvRow, pc);
        root.addView(headerBox);

        buildNowCard();
        buildLinkCard();
        buildTvCard();
        root.removeView(tvCard);                                     // the remote: right under the header
        root.addView(tvCard, root.indexOfChild(headerBox) + 1);
        applyLayout();
    }

    private void addCard(LinearLayout c) { root.addView(c, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 14)); }

    private void buildNowCard() {
        nowCard = ui.card();
        nowCard.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(8));
        nowArt = ui.new Artwork();
        nowRefresh = ui.new RefreshButton(() -> {
            if (host != null) cast.refresh();
            adbNext = 0; pollAdb();
            nowArt.url = null;   // reload artwork on next sync
            main.postDelayed(() -> { sync(); nowRefresh.done(); }, 700);
        });
        nowCard.addView(ui.artFrame(nowArt, nowRefresh), Ui.lp(-1, -2));
        nowTitle = ui.text("", 17, ui.fg, true);
        nowTitle.setSingleLine(true);                                  // one running line, not two cut ones
        nowTitle.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        nowTitle.setMarqueeRepeatLimit(-1);
        nowTitle.setHorizontallyScrolling(true);
        nowTitle.setSelected(true);
        nowCard.addView(nowTitle, ui.margins(Ui.lp(-1, -2), 4, 12, 4, 0));
        nowSub = ui.text("", 14, ui.fgA(0.5f), false);
        nowCard.addView(nowSub, ui.margins(Ui.lp(-1, -2), 4, 4, 4, 0));
        nowProg = ui.new Slider();
        nowProg.listener = (v, user) -> {
            if (!user) return;
            Cast.Status cs = view();
            if (cs != null && cs.duration > 0) nowEl.setText(clock(cs.duration * v / 100.0));   // where it will go
            main.removeCallbacks(seekNow);
            main.postDelayed(seekNow, 450);                              // after the finger rests
        };
        nowCard.addView(nowProg, ui.margins(Ui.lp(-1, ui.dp(28)), 0, 8, 0, 0));
        LinearLayout times = ui.row();
        nowEl = ui.text("0:00", 12, ui.fgA(0.35f), false);
        nowEl.setFontFeatureSettings("tnum");
        nowRem = ui.text("", 12, ui.fgA(0.35f), false);
        nowRem.setFontFeatureSettings("tnum");
        times.addView(nowEl);
        times.addView(ui.spacer());
        times.addView(nowRem);
        nowCard.addView(times, ui.margins(Ui.lp(-1, -2), 4, 6, 4, 0));

        LinearLayout ctl = ui.row();
        ctl.setGravity(Gravity.CENTER);
        ctl.setPadding(0, ui.dp(10), 0, ui.dp(6));
        View back = seekBack = ui.key("back30", null, 50, false, v -> seek(-SEEK));
        playKey = (FrameLayout) ui.key("pause", null, 64, true, v -> togglePlay());
        playIcon = (ImageView) playKey.getChildAt(0);
        View fwd = seekFwd = ui.key("fwd30", null, 50, false, v -> seek(SEEK));
        // previous / next: only for a queue of phone files
        prevKey = ui.key("prev", null, 42, false, v -> {
            if (inQueue()) cast.queueJump(-1);
            else if (ytOnTv(view()) && ytExact()) ytDo(() -> yt.previous());
            else tvKey(Atv.PREV);
        });
        prevKey.setContentDescription(L.t("Предыдущий"));
        nextKey = ui.key("next", null, 42, false, v -> {
            if (inQueue()) cast.queueJump(1);
            else if (ytOnTv(view()) && ytExact()) ytDo(() -> yt.next());
            else tvKey(Atv.NEXT);
        });
        nextKey.setContentDescription(L.t("Следующий"));
        ctl.addView(prevKey, ui.margins(Ui.lp(ui.dp(42), ui.dp(42)), 0, 0, 12, 0));
        ctl.addView(back);
        gap1 = new View(this); ctl.addView(gap1, Ui.lp(ui.dp(28), 1));
        ctl.addView(playKey);
        gap2 = new View(this); ctl.addView(gap2, Ui.lp(ui.dp(28), 1));
        ctl.addView(fwd);
        ctl.addView(nextKey, ui.margins(Ui.lp(ui.dp(42), ui.dp(42)), 12, 0, 0, 0));
        nowCard.addView(ctl);

        // more: the link, speed, from the start
        LinearLayout extra = ui.row();
        extra.setGravity(Gravity.CENTER);
        xLink = ui.chip(L.t("Ссылка"), v -> copyLink());
        xSpeed = ui.chip("1×", v -> askSpeed());
        xRestart = ui.chip(L.t("С начала"), v -> { cast.seekTo(0); st = cast.status(); sync(); });
        for (TextView t : new TextView[]{xLink, xSpeed, xRestart}) {
            t.setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7));
            extra.addView(t, ui.margins(Ui.lp(-2, -2), 3, 0, 3, 0));
        }
        android.widget.HorizontalScrollView xs = new android.widget.HorizontalScrollView(this);
        xs.setHorizontalScrollBarEnabled(false);
        xs.addView(extra);
        nowCard.addView(xs, ui.margins(Ui.lp(-1, -2), 0, 2, 0, 8));

        nowHint = ui.text("", 13, ui.fgA(0.6f), false);
        nowHint.setLineSpacing(0, 1.15f);
        nowCard.addView(nowHint, ui.margins(Ui.lp(-1, -2), 4, 2, 4, 6));

        LinearLayout vol = ui.row();
        vol.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        volSpk = ui.icon("spk_wave", ui.fgA(0.5f), 18);
        vol.addView(volSpk);
        castVol = ui.new Slider();
        castVol.listener = (v, user) -> {
            castVolNum.setText(String.valueOf(v));
            volPending = v;
            main.removeCallbacks(sendVolume);
            main.postDelayed(sendVolume, 180);
        };
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, ui.dp(32), 1f);
        sp.setMargins(ui.dp(10), 0, ui.dp(10), 0);
        vol.addView(castVol, sp);
        castVolNum = ui.text("", 12, ui.fgA(0.35f), false);
        castVolNum.setFontFeatureSettings("tnum");
        castVolNum.setMinWidth(ui.dp(24));
        castVolNum.setGravity(Gravity.END);
        vol.addView(castVolNum);
        volRow = vol;
        nowCard.addView(vol);

        nowCard.addView(ui.separator());
        nowCard.addView(ui.row(L.t("Остановить трансляцию"), "stop", null, false, v -> cast.stop()));
        addCard(nowCard);
    }

    private void buildLinkCard() {
        linkCard = ui.card();
        linkCard.setPadding(ui.dp(6), ui.dp(12), ui.dp(6), ui.dp(6));
        TextView lbl = ui.label(L.t("Ссылка"));
        linkCard.addView(lbl, ui.margins(Ui.lp(-1, -2), 10, 0, 10, 10));
        linkArt = ui.new Artwork();
        linkRefresh = ui.new RefreshButton(this::refreshLink);
        linkArtFrame = ui.artFrame(linkArt, linkRefresh);
        linkCard.addView(linkArtFrame, ui.margins(Ui.lp(-1, -2), 6, 0, 6, 10));
        linkTitleView = ui.text("", 16, ui.fg, true);
        linkTitleView.setMaxLines(2);
        linkTitleView.setEllipsize(TextUtils.TruncateAt.END);
        linkCard.addView(linkTitleView, ui.margins(Ui.lp(-1, -2), 10, 0, 10, 0));
        LinearLayout hk = ui.row();
        linkHost = ui.text("", 13, ui.fgA(0.5f), false);
        TextView dot = ui.text("  ·  ", 13, ui.fgA(0.5f), false);
        linkKind = ui.text("", 13, ui.green, false);
        hk.addView(linkHost); hk.addView(dot); hk.addView(linkKind);
        linkCard.addView(hk, ui.margins(Ui.lp(-1, -2), 10, 4, 10, 4));
        linkEmpty = ui.text(L.t("Поделитесь ссылкой из YouTube или браузера → «На телевизор» — и видео сразу начнётся на ТВ. Или скопируйте ссылку и вставьте её здесь."),
                14, ui.fgA(0.55f), false);
        linkEmpty.setLineSpacing(0, 1.2f);
        linkCard.addView(linkEmpty, ui.margins(Ui.lp(-1, -2), 10, 0, 10, 6));
        linkCard.addView(ui.separator());
        linkCastRow = ui.row(L.t("Отправить на ТВ"), "tv_play", null, true, v -> { if (link != null) castLink(link, linkTitle); });
        linkCard.addView(linkCastRow);
        linkCard.addView(ui.row(L.t("Вставить ссылку из буфера"), "clipboard", null, false, v -> pasteLink()));
        linkCard.addView(ui.row(L.t("Файл с телефона"), "phone", null, false, v -> pickFiles()));
        View shot = ui.row(L.t("Сделать снимок"), "camera", null, false, v -> tvScreenshot());
        linkCard.addView(shot);
        adbOnly.add(shot);
        recentBox = ui.col();
        linkCard.addView(recentBox);
        addCard(linkCard);
    }

    /** Re-fetch the link's oEmbed title and thumbnail (and the TV status). */
    private void refreshLink() {
        if (host != null) cast.refresh();
        String id = youtubeId(link);
        if (id == null) { main.postDelayed(linkRefresh::done, 600); return; }
        ytTitles.remove(id);
        ytTitles.remove(id + "#author");
        String img = "https://img.youtube.com/vi/" + id + "/hqdefault.jpg";
        images.remove(img);
        linkArt.url = null;
        loadImage(img, linkArt);
        final String url = link;
        fetchYoutubeTitle(id, t -> { if (url.equals(link)) { linkTitle = t; sync(); } linkRefresh.done(); });
        main.postDelayed(linkRefresh::done, 6000);   // safety: stop spinning if offline
    }

    private void pasteLink() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData cd = cm == null ? null : cm.getPrimaryClip();
        CharSequence t = cd != null && cd.getItemCount() > 0 ? cd.getItemAt(0).coerceToText(this) : null;
        String url = t == null ? null : extractUrl(t.toString());
        if (url == null) { showError(L.t("В буфере обмена нет ссылки.")); return; }
        setLink(url, null);
        sync();
    }

    private void buildTvCard() {
        tvCard = ui.card();
        tvCard.setPadding(ui.dp(6), ui.dp(12), ui.dp(6), ui.dp(10));

        // starting
        startingBox = ui.row();
        startingBox.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
        android.widget.ProgressBar pb = new android.widget.ProgressBar(this);
        startingBox.addView(pb, Ui.lp(ui.dp(20), ui.dp(20)));
        TextView st1 = ui.text(L.t("Связываюсь с ТВ…"), 15, ui.fgA(0.55f), false);
        st1.setPadding(ui.dp(10), 0, 0, 0);
        startingBox.addView(st1);
        tvCard.addView(startingBox);

        // pin entry
        pinBox = ui.col();
        pinBox.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
        pinBox.addView(ui.text(L.t("Введите код с экрана телевизора"), 15, ui.fgA(0.6f), false));
        LinearLayout pr = ui.row();
        pr.setPadding(0, ui.dp(10), 0, 0);
        pinEdit = ui.field("A1B2C3", true);
        pinEdit.setFilters(new InputFilter[]{PIN_CHARS, new InputFilter.LengthFilter(6)});
        pinEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pinEdit.setLetterSpacing(0.3f);
        pinEdit.setTextSize(20);
        pinEdit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        pinEdit.setOnEditorActionListener((v, a, e) -> { submitPin(); return true; });
        pinEdit.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) {
                if (pairState.equals("pin")) pairMsg = "";                    // typing again: the old "doesn't match" goes
                if (s.length() == 6 && pairState.equals("pin")) submitPin();
                sync();
            }
        });
        pr.addView(pinEdit, Ui.lpW(1));
        pinOk = ui.text(L.t("Связать"), 15, ui.accent, true);
        pinOk.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        pinOk.setBackground(ui.rippleRound(ui.accA(0.12f), 10));
        pinOk.setOnClickListener(v -> submitPin());
        pr.addView(pinOk, ui.margins(Ui.lp(-2, -2), 8, 0, 0, 0));
        pinBox.addView(pr);
        pinBox.addView(ui.row(L.t("Отмена"), null, null, false, v -> atv.cancelPairing()), ui.margins(Ui.lp(-1, -2), -12, 6, -12, 0));
        tvCard.addView(pinBox);

        // setup (unpaired)
        setupBox = ui.col();
        TextView lbl = ui.label(L.t("Телевизор"));
        setupBox.addView(lbl, ui.margins(Ui.lp(-1, -2), 10, 0, 10, 8));
        TextView sx = ui.text(L.t("Один раз свяжите телефон с ТВ, чтобы открыть приложения, стрелки, ввод текста, голосовой ввод и отправку YouTube-ссылок."), 14, ui.fgA(0.55f), false);
        sx.setLineSpacing(0, 1.2f);
        setupBox.addView(sx, ui.margins(Ui.lp(-1, -2), 10, 0, 10, 6));
        Ui.Row pairRow = ui.row(L.t("Связать с ТВ"), "tv_plus", null, true, v -> {
            if (host == null) { showError(L.t("Телевизор ещё не найден.")); return; }
            atv.startPairing(host);
        });
        pairRow.setIconColor(ui.green);
        setupBox.addView(pairRow);
        tvCard.addView(setupBox);

        pinFail = ui.text("", 14, ui.red, false);
        tvCard.addView(pinFail, ui.margins(Ui.lp(-1, -2), 10, 4, 10, 4));

        // paired controls (RemoteView.swift)
        ctlBox = ui.col();
        LinearLayout hdr = ui.row();
        hdr.setPadding(ui.dp(10), 0, ui.dp(6), ui.dp(10));
        LinearLayout hv = ui.col();
        hv.addView(ui.label(L.t("На телевизоре")));
        tvNow = ui.text("", 17, ui.fg, true);
        tvNow.setPadding(0, ui.dp(4), 0, 0);
        hv.addView(tvNow);
        reconnKey = ui.text(L.t("Переподключить"), 14, ui.accent, true);    // "Подключаюсь…" for over 5 s
        reconnKey.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
        reconnKey.setBackground(ui.rippleRound(ui.accA(0.12f), 10));
        reconnKey.setVisibility(View.GONE);
        reconnKey.setOnClickListener(v -> reconnect());
        hv.addView(reconnKey, ui.margins(Ui.lp(-2, -2), -10, 4, 0, 0));
        hv.setOnLongClickListener(v -> { setEditLayout(true); return true; });   // a long press: arrange the remote
        hdr.addView(hv, Ui.lpW(1));
        final int hk = narrow() ? 36 : 40;                           // four keys beside the name on a small screen
        View edit = editKey = ui.key("edit", null, hk, false, v -> { if (editLayout) finishEdit(true); else setEditLayout(true); });
        edit.setContentDescription(L.t("Настроить пульт"));
        hdr.addView(edit, ui.margins(Ui.lp(ui.dp(hk), ui.dp(hk)), 0, 0, 8, 0));
        pinned = prefs.getBoolean("pin_remote", false);
        final FrameLayout pin = (FrameLayout) ui.key(pinned ? "pin_fill" : "pin", null, hk, false, null);
        pin.setContentDescription(L.t("Закрепить пульт"));
        pin.setOnClickListener(v -> {
            setPinned(!pinned);
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            pin.animate().cancel();
            pin.animate().scaleX(0.8f).scaleY(0.8f).setDuration(90).withEndAction(() -> {
                ((ImageView) pin.getChildAt(0)).setImageDrawable(new Ui.Glyph(pinned ? "pin_fill" : "pin", ui.onTonal, 1.3f));
                pin.animate().scaleX(1f).scaleY(1f).setDuration(240)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start();
            }).start();
            toast(pinned ? L.t("Пульт закреплён") : L.t("Пульт откреплён"));
        });
        hdr.addView(pin, ui.margins(Ui.lp(ui.dp(hk), ui.dp(hk)), 0, 0, 8, 0));
        View more = ui.key("more", null, hk, false, v -> showTvInfo());
        more.setContentDescription(L.t("О телевизоре"));
        hdr.addView(more, ui.margins(Ui.lp(ui.dp(hk), ui.dp(hk)), 0, 0, 8, 0));
        // power: a gap from the other keys and its own colour, so a thumb after "⋯" doesn't turn the TV off
        FrameLayout power = (FrameLayout) ui.key("power", null, hk, false, v -> tvKey(Atv.POWER));
        ((ImageView) power.getChildAt(0)).setImageDrawable(new Ui.Glyph("power", ui.red, 1.5f));
        power.setBackground(ui.rippleOval(Ui.alpha(ui.red, ui.dark ? 0.16f : 0.1f)));
        power.setContentDescription(L.t("Питание"));
        hdr.addView(ir.hold(power, Atv.POWER, () -> host), ui.margins(Ui.lp(ui.dp(hk), ui.dp(hk)), narrow() ? 4 : 10, 0, 0, 0));
        irHide.add(more);
        adbOnly.add(more);
        ctlBox.addView(hdr);
        // arranging the remote (the pencil or a long press on the header): presets, tiles, key size
        editPanel = ui.col();
        editPanel.setVisibility(View.GONE);
        ctlBox.addView(editPanel, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 6));
        // the blocks below, in the order the person chose (RemoteLayout)
        blocksBox = ui.col();
        ctlBox.addView(blocksBox);

        // app grid, 4 per row: the user's own per TV (long press a tile, "+" adds one)
        appGrid = ui.col();
        appGrid.setPadding(ui.dp(10), 0, ui.dp(10), ui.dp(12));
        buildApps();
        block("apps", L.t("Приложения")).body.addView(appGrid);
        irHide.add(appGrid);

        LinearLayout segRow = ui.row();
        segRow.setGravity(Gravity.CENTER);
        segRow.addView(ui.segmented(new String[]{L.t("Кнопки"), L.t("Тачпад"), L.t("Мышь")}, padMode, idx -> {
            padMode = idx;
            prefs.edit().putInt("padMode", idx).apply();
            if (idx == 2 && host != null && !adbOk() && !noAdbHere()) {
                needAdb(L.t("Мышь работает через отладку по Wi‑Fi."));
            }
            sync();
        }), Ui.lp(ui.dp(Math.min(300, getResources().getConfiguration().screenWidthDp - 92)), -2));
        ImageView pad = new ImageView(this);                           // the remote's other mode: a gamepad for TV games
        pad.setImageResource(R.drawable.ic_live_gamepad);
        pad.setImageTintList(android.content.res.ColorStateList.valueOf(ui.onTonal));
        pad.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        pad.setBackground(ui.rippleOval(ui.tonal));
        pad.setContentDescription(L.t("Геймпад"));
        pad.setOnClickListener(v -> openGamepad());
        segRow.addView(pad, ui.margins(Ui.lp(ui.dp(40), ui.dp(40)), 10, 0, 0, 0));
        adbOnly.add(pad);
        block("modes", L.t("Кнопки · Тачпад · Мышь")).body.addView(segRow, ui.margins(Ui.lp(-1, -2), 0, 4, 0, 8));
        irHide.add(segRow);

        // d-pad: the full size from about 390 dp wide; narrower (a big display size) scales down
        final float kf = padScale();
        Block padB = block("pad", L.t("Стрелки"));
        dpadBox = buildDpad(keyScale());
        padB.body.addView(dpadBox);
        padBox = ui.new Touchpad(code -> tvKey(code));
        padB.body.addView(padBox);
        mouseBox = new MouseView(ui, kf, this::showError);
        padB.body.addView(mouseBox);

        // volume: round keys with just the symbol, like a remote's
        Block vb = block("volume", L.t("Громкость"));
        volKeysRow = buildVolKeys(keyScale());
        vb.body.addView(volKeysRow);
        irPad = new IrUi.Pad(this, ui, ir, kf, () -> host);         // IR TVs: digits, channels, source
        irPad.setVisibility(View.GONE);
        vb.body.addView(irPad);
        // the person's own keys: any TV key, an app, text or a volume level, in their order (CustomKeys)
        customGrid = ui.col();
        customGrid.setPadding(ui.dp(10), ui.dp(14), ui.dp(10), ui.dp(10));
        block("custom", L.t("Свои кнопки")).body.addView(customGrid);
        buildCustom();
        Block sb = block("sliders", L.t("Ползунки громкости"));
        // the volume as sliders (like the PC panel): the device that sets the loudness (AudioChain),
        // and under it the others (the box, the TV under a receiver) a tap away
        tvVolLabel = ui.text("", 13, ui.fgA(0.6f), false);
        tvVolSlider = ui.new Slider();
        tvVolNum = ui.text("", 12, ui.fgA(0.45f), false);
        tvVolRow = volSliderRow(tvVolLabel, tvVolSlider, tvVolNum, true);
        tvVolSlider.listener = (v, user) -> {
            AudioChain.Hop hp = mainHop;
            if (!user || hp == null) return;
            tvVolNum.setText(String.valueOf(Math.round(v * hp.max / 100f)));
            setLevel(hp, v);
        };
        sb.body.addView(tvVolRow, ui.margins(Ui.lp(-1, -2), 0, 10, 0, 0));
        for (int i = 0; i < volRows.length; i++) {
            final int n = i;
            volLabels[i] = ui.text("", 13, ui.fgA(0.6f), false);
            volSliders[i] = ui.new Slider();
            volNums[i] = ui.text("", 12, ui.fgA(0.45f), false);
            volRows[i] = volSliderRow(volLabels[i], volSliders[i], volNums[i], false);
            volSliders[i].listener = (v, user) -> {
                AudioChain.Hop hp = volHops[n];
                if (!user || hp == null) return;
                volNums[n].setText(String.valueOf(Math.round(v * hp.max / 100f)));
                setLevel(hp, v);
            };
            volRows[i].setVisibility(View.GONE);
            sb.body.addView(volRows[i]);
        }
        boxVolLink = ui.text("", 13, ui.accent, false);              // the others' levels, a tap away
        boxVolLink.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        boxVolLink.setOnClickListener(v -> { boxVolOpen = volRows[0].getVisibility() != View.VISIBLE; sync(); });
        boxVolLink.setVisibility(View.GONE);
        sb.body.addView(boxVolLink, Ui.lp(-1, -2));
        TextView hw = ui.text(L.t("Кнопки громкости телефона тоже управляют ТВ"), 12, ui.fgA(0.35f), false);
        hw.setGravity(Gravity.CENTER);
        hwHint = hw;
        sb.body.addView(hwHint, ui.margins(Ui.lp(-1, -2), 0, 2, 0, 6));
        sleepRow = ui.row(L.t("Таймер сна"), "moon", "", false, this::showSleepMenu);
        block("sleep", L.t("Таймер сна")).body.addView(sleepRow);
        irHide.add(sleepRow);

        // type + mic
        LinearLayout ty = ui.row();
        ty.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(4));
        typeEdit = ui.field(L.t("Напечатать на ТВ"), false);
        // typing goes to the TV letter by letter as it happens; the keyboard's action key is the TV's Enter
        typeEdit.setImeOptions(EditorInfo.IME_ACTION_GO);
        typeEdit.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (typeClearing) return;
                main.removeCallbacks(typeFlush);
                main.postDelayed(typeFlush, 90);                      // a burst (Gboard rewriting a word) goes as one change
            }
        });
        typeEdit.setOnEditorActionListener((v, a, e) -> {
            main.removeCallbacks(typeFlush);
            liveType(typeEdit.getText().toString());
            tvKey(Atv.ENTER);
            typeClearing = true;                                     // the TV keeps its text; only the phone's field empties
            typeEdit.setText("");
            typeClearing = false;
            typedSent = "";
            return true;
        });
        ty.addView(typeEdit, Ui.lpW(1));
        micKey = (FrameLayout) ui.key("mic", null, 44, false, null);
        micKey.setOnTouchListener(this::micTouch);
        micKey.setContentDescription(L.t("Голосовой ввод"));
        micIcon = (ImageView) micKey.getChildAt(0);
        ty.addView(micKey, ui.margins(Ui.lp(ui.dp(44), ui.dp(44)), 8, 0, 0, 0));
        Block tb = block("type", L.t("Ввод текста"));
        tb.body.addView(ty);
        irHide.add(ty);
        listening = ui.text(L.t("Говорите — текст уйдёт на ТВ."), 13, ui.red, false);
        tb.body.addView(listening, ui.margins(Ui.lp(-1, -2), 10, 8, 10, 0));
        tvCard.addView(ctlBox);
        // the link card's own bar while arranging: above or below the remote, shown or not
        linkBlock = new Block("link", L.t("Ссылка"));
        linkCard.addView(linkBlock.bar, 0);

        // Samsung (Smart View): mirror the phone's screen, turn the TV on, play/pause/stop over DLNA
        samBox = ui.col();
        samBox.setPadding(0, ui.dp(4), 0, ui.dp(4));
        Ui.Row mirror = ui.row(L.t("Зеркалировать экран"), "tv_play", null, true, v -> {
            if (!Samsung.openMirroring(this)) showError(L.t("На этом телефоне нет экрана трансляции. Откройте Smart View в шторке быстрых настроек."));
            else toast(L.t("Выберите телевизор в списке «Smart View»"));
        });
        samBox.addView(mirror);
        samOnly.add(mirror);
        samBox.addView(ui.row(L.t("Включить ТВ по сети"), "power", null, false, v -> { TvLink k = own(); if (k != null) k.wake(host); }));
        LinearLayout tr = ui.row();
        samOnly.add(tr);
        tr.setGravity(Gravity.CENTER);
        tr.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(8));
        String[][] dl = {{"play", "Play", "Воспроизвести"}, {"pause", "Pause", "Пауза"}, {"stop", "Stop", "Стоп"}};
        for (String[] d : dl) {
            View k = ui.key(d[0], null, 48, false, v -> sam.transport(host, d[1]));
            k.setContentDescription(L.t(d[2]));
            tr.addView(k, ui.margins(Ui.lp(ui.dp(48), ui.dp(48)), 12, 0, 12, 0));
        }
        samBox.addView(tr);
        tvCard.addView(samBox);
        addCard(tvCard);
    }

    private void showSleepMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, sleepRow.trailing);
        int[] mins = {15, 30, 45, 60, 90, 120};
        for (int i = 0; i < mins.length; i++) pm.getMenu().add(0, mins[i], i, sleepLabel(mins[i]));
        if (SleepTimer.endsAt(this) > 0) pm.getMenu().add(0, 0, 99, L.t("Выключить таймер"));
        pm.setOnMenuItemClickListener(it -> {
            int m = it.getItemId();
            if (m == 0) { SleepTimer.cancel(this); toast(L.t("Таймер сна выключен")); }
            else { SleepTimer.set(this, host, m, isSamsung()); toast(L.f("ТВ выключится в %s", hhmm(SleepTimer.endsAt(this)))); }
            sync();
            return true;
        });
        pm.show();
    }

    private static String sleepLabel(int m) {
        if (m < 60) return L.f("Через %d мин", m);
        if (m == 60) return L.t("Через 1 час");
        if (m == 90) return L.t("Через 1,5 часа");
        return L.f("Через %d часа", m / 60);
    }

    private String hhmm(long t) { return android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(t)); }

    /** The pairing code: 0–9 and A–F, upper case; an O is a 0 (they look alike on the TV). */
    static final InputFilter PIN_CHARS = (src, start, end, dst, dStart, dEnd) -> {
        StringBuilder b = new StringBuilder();
        boolean same = true;
        for (int i = start; i < end; i++) {
            char c = Character.toUpperCase(src.charAt(i));
            if (c == 'O') c = '0';
            if (c >= '0' && c <= '9' || c >= 'A' && c <= 'F') b.append(c);
            if (c != src.charAt(i) || !(c >= '0' && c <= '9' || c >= 'A' && c <= 'F')) same = false;
        }
        return same ? null : b.toString();
    };

    private void submitPin() {
        String code = pinEdit.getText().toString().trim().toUpperCase(Locale.ROOT);
        if (code.length() == 6 && pairState.equals("pin")) atv.finishPairing(code);
    }

    // ================================================================ first steps

    private android.app.Dialog setupDlg;
    private boolean welcomeShowing;
    /** The person chose the TV in the list (First steps waits for this, not for auto-discovery). */
    private boolean tvPicked;
    /** First steps, debugging: the last pairing-code result (null: none yet / it worked). */
    private String adbPairMsg;
    private Runnable setupTick;

    /** "First steps": on the first start, and again from Settings. */
    private void maybeSetup() {
        if (ir.handles(host)) return;                                 // IR: nothing to set up on the TV
        if (prefs.getBoolean("setup_shown", false) || setupDlg != null || welcomeShowing) return;
        main.postDelayed(() -> {                                      // re-checked when it fires: the welcome may be up
            if (isFinishing() || isDestroyed() || welcomeShowing || setupDlg != null || prefs.getBoolean("setup_shown", false)) return;
            showSetup(-1);
        }, 900);
    }

    private static final int SETUP_TV = 0, SETUP_PAIR = 1, SETUP_ADB = 2, SETUP_DONE = 3;

    /** Where First steps start: the first step this TV hasn't done; no TV yet, or all done, the TV list. */
    private int firstUnfinished() {
        if (host == null || ir.handles(host)) return SETUP_TV;
        TvLink k = own();
        if (k != null) return k.asks() && !k.allowed(host) ? SETUP_PAIR : SETUP_TV;   // Samsung: its own remote, nothing to set up
        if (!paired()) return SETUP_PAIR;
        if (!adbOk()) return SETUP_ADB;
        return SETUP_TV;
    }

    /** The helper ran on the TV: there are app icons from it. */
    private boolean helperReady() {
        for (String[] a : apps()) if (TvIcons.icon(this, a[2]) != null) return true;
        return false;
    }

    /** The TV's menus on the way to debugging (res/raw/tv_adb_howto.webp), animated on Android 9+. */
    static android.graphics.drawable.Drawable howtoAnim(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                android.graphics.drawable.Drawable dr = android.graphics.ImageDecoder.decodeDrawable(
                        android.graphics.ImageDecoder.createSource(c.getResources(), R.raw.tv_adb_howto));
                if (dr instanceof android.graphics.drawable.AnimatedImageDrawable)
                    ((android.graphics.drawable.AnimatedImageDrawable) dr).start();
                return dr;
            }
            try (InputStream in = c.getResources().openRawResource(R.raw.tv_adb_howto)) {
                Bitmap b = BitmapFactory.decodeStream(in);                   // older: the first picture
                return b == null ? null : new android.graphics.drawable.BitmapDrawable(c.getResources(), b);
            }
        } catch (Exception e) { return null; }
    }

    /** First steps, done: the chosen TV as a card like in the TV list, with what works marked ✓. */
    private View setupTvCard() {
        Discovery.Device dev = null;
        for (Discovery.Device x : devices) if (x.host.equals(host)) { dev = x; break; }
        String name = dev != null ? dev.name : devName != null ? devName : host;
        String model = dev == null || dev.model == null || "manual".equals(dev.model) || "adb".equals(dev.model) ? null : dev.model;
        LinearLayout c = ui.card();
        c.setBackground(ui.round(ui.accA(0.14f), 14));
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        r.addView(ui.icon("tv_play", ui.accent, 24), Ui.lp(ui.dp(26), ui.dp(26)));
        LinearLayout t = ui.col();
        t.setPadding(ui.dp(12), 0, ui.dp(8), 0);
        TextView n = ui.text(name, 16, ui.fg, true);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(n);
        TextView sub = ui.text(model != null && !model.equals(name) ? model + " · " + host : host, 12, ui.fgA(0.55f), false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, ui.dp(2), 0, 0);
        t.addView(sub);
        List<String> tags = new ArrayList<>();
        TvLink ownK = own();
        if (isSamsung()) tags.add("Samsung Remote");
        else if (ownK != null) tags.add(ownK.tag() + (ownK.allowed(host) ? " ✓" : ""));
        else {
            if (model != null) tags.add("Cast");
            tags.add(paired() ? "Android TV Remote ✓" : "Android TV Remote");
            tags.add(adbOk() ? "ADB ✓" : "ADB");
        }
        TextView tg = ui.text(String.join("  ·  ", tags), 12, ui.accent, false);
        tg.setPadding(0, ui.dp(4), 0, 0);
        t.addView(tg);
        r.addView(t, Ui.lpW(1));
        TextView mark = ui.text("✓", 18, ui.accent, true);
        mark.setPadding(ui.dp(6), 0, 0, 0);
        r.addView(mark);
        c.addView(r);
        return c;
    }

    /** The remote step's picture: a TV with a 6-character code on its screen. */
    private static final class CodeTv extends android.graphics.drawable.Drawable {
        private final Ui ui;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        CodeTv(Ui ui) { this.ui = ui; }
        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            float w = b.width(), h = b.height(), sw = ui.dp(3);
            android.graphics.RectF scr = new android.graphics.RectF(b.left + sw, b.top + sw, b.right - sw, b.top + h * 0.82f);
            float r = ui.dp(14);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(ui.accA(0.10f));
            c.drawRoundRect(scr, r, r, p);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setColor(ui.accent);
            c.drawRoundRect(scr, r, r, p);
            float cx = b.exactCenterX(), sy = scr.bottom + h * 0.1f;             // the stand
            c.drawLine(cx - w * 0.16f, sy, cx + w * 0.16f, sy, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD));
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            p.setTextSize(scr.height() * 0.30f);
            p.setLetterSpacing(0.12f);
            p.setColor(ui.fg);
            android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
            c.drawText("A1B2C3", scr.centerX(), scr.centerY() - (fm.ascent + fm.descent) / 2, p);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** "First steps", full screen: the TV → the remote (a code on the TV) → debugging (the TV's
     *  menus shown as a short animation; then the 3 KB helper installs itself) → done. Each step
     *  moves on by itself once done; while waiting, a spinner and one line say for what. */
    /** start: the step to open at (SETUP_*), -1: the first one this TV hasn't done. */
    private void showSetup(int start) {
        final int TV = SETUP_TV, PAIR = SETUP_PAIR, ADB = SETUP_ADB, DONE = SETUP_DONE;
        final int[] step = {start >= 0 ? start : firstUnfinished()};
        if (host == null) step[0] = TV;
        final int[] shown = {-1};                                   // the step the field was last set up for
        final long[] askedAt = {0};                                 // "Check" pressed (elapsedRealtime), 0: not waiting
        final long[] helperAt = {0};                                // debugging works: the helper was asked for then
        adbPairMsg = null;
        if (!"yes".equals(prefs.getString("tv_helper", ""))) prefs.edit().putString("tv_helper", "ask").apply();   // asked in the debugging step
        AdbPair.start(this);                                        // the TV's pairing window, seen over mDNS
        final android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout box = ui.col();
        box.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(20));
        LinearLayout top = ui.row();                                // the steps as dots; close on the right
        LinearLayout dots = ui.row();
        View[] dot = new View[3];
        for (int i = 0; i < 3; i++) {
            dot[i] = new View(this);
            dots.addView(dot[i], ui.margins(Ui.lp(ui.dp(8), ui.dp(8)), 0, 0, 8, 0));
        }
        top.addView(dots, Ui.lpW(1));
        TextView close = ui.text("✕", 20, ui.fgA(0.5f), false);
        close.setPadding(ui.dp(14), ui.dp(10), ui.dp(4), ui.dp(10));
        close.setContentDescription(L.t("Закрыть"));
        close.setBackground(ui.rippleOval(0x00000000));
        close.setDefaultFocusHighlightEnabled(false);
        close.setOnClickListener(v -> d.dismiss());
        top.addView(close);
        box.addView(top);
        box.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));   // the step in the middle

        FrameLayout art = new FrameLayout(this);                    // a picture of the step
        ImageView artIcon = new ImageView(this);
        artIcon.setPadding(ui.dp(28), ui.dp(28), ui.dp(28), ui.dp(28));
        artIcon.setBackground(ui.oval(ui.accA(0.12f)));
        art.addView(artIcon, new FrameLayout.LayoutParams(ui.dp(128), ui.dp(128), Gravity.CENTER));
        ImageView howto = new ImageView(this);
        howto.setAdjustViewBounds(true);
        howto.setScaleType(ImageView.ScaleType.FIT_CENTER);
        howto.setBackground(ui.round(0xFF202430, 18));
        howto.setClipToOutline(true);
        art.addView(howto, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        ImageView codeTv = new ImageView(this);                     // the remote step: a TV showing a code
        codeTv.setImageDrawable(new CodeTv(ui));
        art.addView(codeTv, new FrameLayout.LayoutParams(ui.dp(220), ui.dp(150), Gravity.CENTER));
        art.setMinimumHeight(ui.dp(150));
        box.addView(art, ui.margins(Ui.lp(-1, -2), 0, 20, 0, 24));

        TextView title = ui.text("", 24, ui.fg, true);
        box.addView(title);
        TextView body = ui.text("", 15, ui.fgA(0.7f), false);
        body.setLineSpacing(ui.dp(3), 1f);
        box.addView(body, ui.margins(Ui.lp(-1, -2), 0, 10, 0, 0));
        FrameLayout tvCard = new FrameLayout(this);                 // done: the TV as in the TV list, with its marks
        box.addView(tvCard, ui.margins(Ui.lp(-1, -2), 0, 16, 0, 0));
        EditText code = ui.field("", true);
        code.setTextSize(20);
        code.setGravity(Gravity.CENTER);
        code.setLetterSpacing(0.2f);
        box.addView(code, ui.margins(Ui.lp(-1, -2), 0, 18, 0, 0));

        LinearLayout status = ui.row();                             // what we wait for (spinner) or what went wrong
        android.widget.ProgressBar spin = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        status.addView(spin, ui.margins(Ui.lp(ui.dp(18), ui.dp(18)), 0, 0, 10, 0));
        TextView statusText = ui.text("", 14, ui.fgA(0.75f), false);
        statusText.setLineSpacing(ui.dp(2), 1f);
        status.addView(statusText, Ui.lpW(1));
        box.addView(status, ui.margins(Ui.lp(-1, -2), 0, 16, 0, 0));

        box.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1.4f)); // the buttons at the bottom
        TextView main1 = ui.text("", 16, ui.onAccent, true);
        main1.setGravity(Gravity.CENTER);
        main1.setMinHeight(ui.dp(54));
        main1.setBackground(ui.rippleRound(ui.accent, 16));
        box.addView(main1, ui.margins(Ui.lp(-1, -2), 0, 24, 0, 0));
        TextView skip = ui.text(L.t("Пропустить"), 15, ui.fgA(0.6f), false);
        skip.setGravity(Gravity.CENTER);
        skip.setMinHeight(ui.dp(48));
        box.addView(skip, ui.margins(Ui.lp(-1, -2), 0, 4, 0, 0));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((v, ins) -> {        // edge to edge: keep clear of the bars
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
            } else {
                v.setPadding(ins.getSystemWindowInsetLeft(), ins.getSystemWindowInsetTop(), ins.getSystemWindowInsetRight(), ins.getSystemWindowInsetBottom());
            }
            return ins;
        });
        scroll.addView(box, new FrameLayout.LayoutParams(-1, -2));
        d.setContentView(scroll);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(ui.page));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setStatusBarColor(ui.page);
            w.setNavigationBarColor(ui.page);
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    c.setSystemBarsAppearance(ui.dark ? 0 : light, light);
                }
            }
        }

        final Runnable[] render = new Runnable[1];
        // the code is sent by itself once it is whole
        code.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) {
                String c = s.toString().replaceAll("\\s", "");
                if (step[0] == PAIR && pairState.equals("pin") && !pairMsg.isEmpty()) { pairMsg = ""; render[0].run(); }
                if (c.length() != 6) return;
                if (step[0] == PAIR && pairState.equals("pin")) atv.finishPairing(c);
                else if (step[0] == ADB && adbPairMsg == null) main1.performClick();
            }
        });
        render[0] = () -> {
            int s = step[0];
            if (shown[0] != s) {                                    // a new step: an empty field, its own keyboard
                shown[0] = s;
                askedAt[0] = 0;
                code.setText("");
                code.setInputType(s == ADB ? InputType.TYPE_CLASS_NUMBER
                        : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                code.setFilters(s == ADB ? new InputFilter[]{new InputFilter.LengthFilter(6)}
                        : new InputFilter[]{PIN_CHARS, new InputFilter.LengthFilter(6)});
                if (s == ADB && howto.getDrawable() == null) howto.setImageDrawable(howtoAnim(this));
                scroll.scrollTo(0, 0);
            }
            for (int i = 0; i < 3; i++)
                dot[i].setBackground(ui.oval(i == s ? ui.accent : i < s ? ui.accA(0.45f) : ui.fgA(0.15f)));
            dots.setVisibility(s == DONE ? View.INVISIBLE : View.VISIBLE);
            boolean anim = s == ADB && howto.getDrawable() != null
                    && !(helperAsking());
            howto.setVisibility(anim ? View.VISIBLE : View.GONE);
            codeTv.setVisibility(s == PAIR ? View.VISIBLE : View.GONE);
            artIcon.setVisibility(anim || s == PAIR ? View.GONE : View.VISIBLE);
            tvCard.setVisibility(s == DONE ? View.VISIBLE : View.GONE);
            skip.setVisibility(s == TV || s == DONE ? View.GONE : View.VISIBLE);
            boolean showCode = false, busy = false;
            String wait = null, err = null;                         // the status line
            switch (s) {
                case TV:
                    artIcon.setImageDrawable(new Ui.Glyph("tv_play", ui.accent, 1.6f));
                    title.setText(L.t("Выберите телевизор"));
                    body.setText(L.t("Телефон и ТВ — в одной сети Wi‑Fi."));
                    main1.setText(L.t("Выбрать телевизор"));
                    main1.setOnClickListener(v -> openPicker());
                    if (tvPicked && host != null) wait = L.t("Подключаюсь…");
                    break;
                case PAIR: {
                    TvLink k = own();
                    if (k != null && k.asks()) {                     // a TV that asks on its own screen (LG): no code
                        codeTv.setVisibility(View.GONE);
                        artIcon.setVisibility(View.VISIBLE);
                        artIcon.setImageDrawable(new Ui.Glyph("tv_play", ui.accent, 1.6f));
                        title.setText(L.t("Разрешите на ТВ"));
                        body.setText(L.t("Телевизор спросит разрешение на своём экране."));
                        if (samState.equals("denied") || samState.equals("error") || samState.equals("offline"))
                            err = samState.equals("denied") ? L.t("ТВ не разрешил подключение") : L.t("ТВ не отвечает");
                        else wait = samState.equals("waiting") ? k.askText() : L.t("Подключаюсь…");
                        main1.setText(L.t("Спросить ещё раз"));
                        main1.setOnClickListener(v -> {
                            if (host == null) { step[0] = TV; render[0].run(); return; }
                            samState = "";
                            k.ask(host);
                            render[0].run();
                        });
                        break;
                    }
                    title.setText(L.t("Свяжите пульт"));
                    boolean pin = pairState.equals("pin") || pairState.equals("verifying");
                    body.setText(pin ? L.t("Введите код с экрана ТВ.") : L.t("На ТВ появится код из 6 символов."));
                    showCode = pin;
                    code.setHint("A1B2C3");
                    if (pairState.equals("starting")) { wait = L.t("Жду код на ТВ…"); busy = true; }
                    else if (pairState.equals("verifying")) { wait = L.t("Проверяю код…"); busy = true; }
                    else if (pairState.equals("failed")) err = pairMsg.isEmpty() ? L.t("Не получилось. Попробуйте ещё раз.") : pairMsg;
                    else if (pin && !pairMsg.isEmpty()) {           // a wrong code: the same code on the TV still holds
                        err = pairMsg;
                        if (!pairMsg.equals(code.getTag())) { code.setTag(pairMsg); code.requestFocus(); code.selectAll(); }
                    }
                    if (pin && pairMsg.isEmpty()) code.setTag(null);
                    main1.setText(pin ? L.t("Связать") : pairState.equals("failed") ? L.t("Ещё раз") : L.t("Показать код на ТВ"));
                    main1.setOnClickListener(v -> {
                        if (host == null) { step[0] = TV; render[0].run(); return; }
                        if (pin) atv.finishPairing(code.getText().toString().replaceAll("\\s", ""));
                        else atv.startPairing(host);
                        render[0].run();
                    });
                    break;
                }
                case ADB: {
                    artIcon.setImageDrawable(new Ui.Glyph("gear", ui.accent, 1.6f));
                    title.setText(L.t("Включите отладку на ТВ"));
                    Integer pp = host == null ? null : AdbPair.pairPorts.get(host);
                    String st = Adb.lastState;
                    if (helperAsking()) {   // nothing goes onto the TV unasked
                        title.setText(L.t("Помощник на ТВ"));
                        body.setText(L.t("Показывает названия и иконки приложений ТВ."));
                        main1.setText(L.t("Поставить"));
                        main1.setOnClickListener(v -> {
                            prefs.edit().putString("tv_helper", "yes").apply();
                            fetchTileIcons(apps());
                            render[0].run();
                        });
                    } else if (adbOk()) {
                        body.setText(L.t("Отладка работает."));
                        wait = L.t("Ставлю помощник на ТВ…");
                        busy = true;
                        main1.setText(L.t("Проверить"));
                    } else if (pp != null) {                         // the TV's "pairing code" window is open
                        body.setText(L.t("Введите 6 цифр из окна на ТВ."));
                        showCode = true;
                        code.setHint("123456");
                        if (L.t("Связываю…").equals(adbPairMsg)) { wait = adbPairMsg; busy = true; }
                        else err = adbPairMsg;
                        main1.setText(L.t("Связать"));
                        main1.setOnClickListener(v -> {
                            String c = code.getText().toString().replaceAll("[^0-9]", "");
                            if (c.length() != 6) { adbPairMsg = L.t("Код — 6 цифр с экрана ТВ."); render[0].run(); return; }
                            adbPairMsg = L.t("Связываю…");
                            render[0].run();
                            final String h = host;
                            bg(() -> {
                                String msg = null;
                                try { adb.pair(h, pp, c); }
                                catch (Exception e) { msg = e.getMessage() == null ? L.t("Не получилось.") : e.getMessage(); }
                                final String m = msg;
                                main.post(() -> {
                                    adbPairMsg = m;
                                    if (m == null) { AdbPair.pairPorts.remove(h); adbNext = 0; pollAdb(); }
                                    render[0].run();
                                });
                            });
                        });
                    } else {
                        body.setText(L.t("Как на картинке: 7 раз «Сборка», затем «Отладка по USB» или «Отладка по Wi‑Fi» → «Подключить по коду»."));
                        if ("asking".equals(st)) {                   // the TV shows "Allow debugging?"
                            long left = askedAt[0] == 0 ? 0 : 90 - (SystemClock.elapsedRealtime() - askedAt[0]) / 1000;
                            wait = L.t("На ТВ: «Разрешить отладку?» → «Всегда разрешать» → «Разрешить».")
                                    + (left > 0 ? String.format(Locale.ROOT, "  %d:%02d", left / 60, left % 60) : "");
                        } else if (askedAt[0] != 0) {
                            if ("?".equals(st)) { wait = L.t("Проверяю…"); busy = true; }
                            else if ("unauthorized".equals(st)) err = L.t("Окна на ТВ нет? Выключите и включите «Отладка по USB», затем «Проверить».");
                            else if ("closed".equals(st)) err = L.t("ТВ не ответил: отладка выключена.");
                            else if ("unpaired".equals(st)) err = L.t("На ТВ: «Отладка по Wi‑Fi» → «Подключить устройство с помощью кода».");
                            else err = L.t("Не получилось: ") + st;
                        }
                        main1.setText("asking".equals(st) ? L.t("Спросить ещё раз") : L.t("Проверить"));
                        main1.setOnClickListener(v -> {
                            if (host == null) { step[0] = TV; render[0].run(); return; }
                            main.postDelayed(() -> { adbNext = 0; pollAdb(); }, 600);   // after a dropped ask ends
                            askedAt[0] = SystemClock.elapsedRealtime();
                            adbPairMsg = null;
                            AdbPair.start(this);
                            adb.promptNow(host);
                            Adb.lastState = "?";
                            adbNext = 0; pollAdb();
                            render[0].run();
                        });
                    }
                    break;
                }
                default: {
                    artIcon.setImageResource(R.drawable.ic_fling_logo);
                    title.setText(L.t("Всё готово"));
                    TvLink ownK = own();
                    boolean all = host != null && (isSamsung() || ownK != null && ownK.allowed(host) || paired() && adbOk());
                    body.setText(all ? "" : L.t("Остальное — потом: Настройки → «Первые шаги»."));
                    String key = host + "|" + paired() + "|" + adbOk();
                    if (!key.equals(tvCard.getTag())) {             // the TV card, as in the TV list
                        tvCard.setTag(key);
                        tvCard.removeAllViews();
                        if (host != null) tvCard.addView(setupTvCard());
                    }
                    main1.setText(L.t("Начать"));
                    main1.setOnClickListener(v -> d.dismiss());
                }
            }
            body.setVisibility(body.length() == 0 ? View.GONE : View.VISIBLE);
            if (code.getVisibility() != (showCode ? View.VISIBLE : View.GONE)) {
                code.setVisibility(showCode ? View.VISIBLE : View.GONE);    // only on change: keeps the focus
                if (!showCode) {                                    // the code is in: the keyboard goes too
                    android.view.inputmethod.InputMethodManager im = getSystemService(android.view.inputmethod.InputMethodManager.class);
                    if (im != null) im.hideSoftInputFromWindow(code.getWindowToken(), 0);
                }
            }
            boolean asking = s == ADB && helperAsking();
            main1.setVisibility(s == ADB && adbOk() && !asking ? View.GONE : View.VISIBLE);
            skip.setText(asking ? L.t("Без помощника") : L.t("Пропустить"));
            main1.setEnabled(!busy);
            main1.setAlpha(busy ? 0.45f : 1f);
            String line = err != null ? err : wait;
            status.setVisibility(line == null || line.isEmpty() ? View.INVISIBLE : View.VISIBLE);
            spin.setVisibility(err == null ? View.VISIBLE : View.GONE);
            statusText.setText(line);
            statusText.setTextColor(err != null ? ui.red : ui.fgA(0.75f));
        };
        skip.setOnClickListener(v -> {
            if (step[0] == ADB && helperAsking())
                prefs.edit().putString("tv_helper", "no").apply();   // tiles by name, no icons
            TvLink k = own();
            if (step[0] == PAIR && k != null && k.asks()) step[0] = DONE;   // LG: no ADB steps
            else step[0]++;
            render[0].run();
        });
        setupTick = new Runnable() {
            @Override public void run() {
                int s = step[0];
                long now = SystemClock.elapsedRealtime();
                String helper = prefs.getString("tv_helper", "");
                if (s == ADB && adbOk() && helper.equals("yes") && helperAt[0] == 0) { helperAt[0] = now; fetchTileIcons(apps()); }
                TvLink k = own();
                boolean asks = k != null && k.asks();
                boolean done = s == TV ? tvPicked && host != null
                        : s == PAIR && asks ? k.allowed(host) && samState.equals("ready")
                        : s == PAIR ? paired()
                        : s == ADB && adbOk() && (helper.equals("no")
                            || helper.equals("yes") && (helperReady() || helperAt[0] > 0 && now - helperAt[0] > 15000));
                if (done) step[0] = s == TV && k != null && !asks ? DONE   // Samsung: its own remote
                        : s == PAIR && asks ? DONE : s + 1;                         // LG: allowed on the TV, no ADB
                render[0].run();                                    // every second: the countdown, the TV's answers
                main.postDelayed(this, 1000);
            }
        };
        render[0].run();                                            // the TV list, or straight at the unfinished step
        d.setCancelable(false);                                     // a Back swipe must not lose the steps: ✕ closes
        d.setOnDismissListener(x -> {
            main.removeCallbacks(setupTick);
            setupDlg = null;
            if (!destroyed) prefs.edit().putBoolean("setup_shown", true).apply();   // closed by the person, not by a restart
        });
        setupDlg = d;
        d.show();
        setupTick.run();
        if (step[0] == TV) {
            tvPicked = false;
            openPicker();                                           // the TVs first, on top; then the steps
        }
    }

    // ================================================================ the TV itself (the helper's "info")

    /** Model, Android, screen, memory and storage of the TV, read by the helper; and what can be
     *  done to it: close the app on screen, clear the apps' cache, its settings, restart. */
    /** Fling Agent on the TV in a few words (it answers the shell over ADB): "работает ✓", "мало
     *  места (348 MB)", or "не установлен — ставит Flingport для ПК". Background thread. */
    private String agentStatus(String h) {
        String out;
        try { out = sh(h, "content query --uri content://app.fling.tv.state/health"); }
        catch (Exception e) { return L.t("нет ответа"); }
        if (out == null || !out.contains("Row:")) return L.t("не установлен");
        List<String> probs = new ArrayList<>();
        Matcher m = Pattern.compile("key=problem, value=(\\w+)\\s+([^\\n]*)").matcher(out);
        while (m.find()) {
            String code = m.group(1), d = m.group(2).trim();
            if (code.equals("net_standby_off") || code.equals("vendor_suspend") || code.equals("wifi_sleeps")) continue;
            String w = code.equals("disk_low") ? L.t("мало места") : code.equals("ram_low") ? L.t("мало памяти")
                    : code.equals("hot") ? L.t("перегрев") : code.equals("wifi_weak") ? L.t("слабый Wi‑Fi")
                    : code.equals("adb_off") ? L.t("отладка выключена") : code;
            probs.add(d.isEmpty() ? w : w + " (" + d + ")");
        }
        return probs.isEmpty() ? L.t("работает ✓") : String.join(", ", probs);
    }

    private void showTvInfo() {
        final String h = host;
        if (h == null) { showError(L.t("Устройство не выбрано")); return; }
        if (noAdbHere()) return;
        if (!adbOk()) {
            needAdb(L.t("Сведения о ТВ и действия с ним работают через отладку по Wi‑Fi."));
            return;
        }
        say(L.t("Спрашиваю ТВ…"));
        bg(() -> {
            Map<String, String> m;
            try { m = TvIcons.info(this, adb, h); }
            catch (Exception e) { main.post(() -> { hideNotice.run(); showError(L.t("ТВ не ответил: ") + e.getMessage(), fix(L.t("Повторить"), this::showTvInfo)); }); return; }
            final Map<String, String> info = m;
            final String agent = agentStatus(h);
            int code = TvAgent.VERSION_CODE;
            try { code = TvAgent.installed(adb, h); } catch (Exception ignored) {}
            final int agentCode = code;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                hideNotice.run();
                LinearLayout col = ui.col();
                String[][] rows = {
                        {L.t("Модель"), nz(info.get("manufacturer"), "") + " " + nz(info.get("model"), "")},
                        {"Android", nz(info.get("android"), "?") + (info.get("security") != null ? " · " + L.f("патч %s", info.get("security")) : "")},
                        {L.t("Экран"), nz(info.get("screen"), "?").replace("x", " × ") + (info.get("refresh") != null ? " · " + L.f("%s Гц", info.get("refresh")) : "")},
                        {L.t("Память"), L.f("свободно %s из %s", gb(info.get("ram_free")), gb(info.get("ram_total")))},
                        {L.t("Хранилище"), L.f("свободно %s из %s", gb(info.get("disk_free")), gb(info.get("disk_total")))},
                        {L.t("Работает"), uptime(info.get("uptime"))},
                        {L.t("Приложений"), nz(info.get("apps"), "?")},
                        {"Fling Agent", agent}};
                for (String[] r : rows) {
                    LinearLayout row = ui.row();
                    row.setPadding(0, ui.dp(6), 0, ui.dp(6));
                    row.addView(ui.text(r[0], 14, ui.fgA(0.55f), false), Ui.lpW(1));
                    TextView v = ui.text(r[1].trim(), 14, ui.fg, false);
                    v.setGravity(Gravity.END);
                    row.addView(v, Ui.lpW(1.4f));
                    col.addView(row);
                }
                final String app = tvApp != null && !HIDDEN.contains(tvApp) ? tvApp : null;
                List<String> labels = new ArrayList<>();
                List<Runnable> acts = new ArrayList<>();
                if (app != null) {
                    labels.add(L.f("Закрыть «%s»", appName(app)));
                    acts.add(() -> tvShell(h, "am force-stop " + app, L.f("«%s» закрыто", appName(app))));
                }
                labels.add(L.t("Очистить кэш приложений"));
                acts.add(() -> clearTvCache(h, info.get("disk_free")));
                labels.add(L.t("Настройки"));
                acts.add(() -> tvShell(h, "am start -a android.settings.SETTINGS", null));
                labels.add(L.t("Перезагрузить"));
                acts.add(() -> ui.ask(this, L.t("Перезагрузить ТВ?"), L.t("Телевизор выключится и включится снова — около минуты."), null,
                        new String[]{L.t("Перезагрузить"), L.t("Отмена")},
                        new Runnable[]{() -> tvShell(h, "reboot", L.t("ТВ перезагружается…")), null}));
                if (agentCode < TvAgent.VERSION_CODE) {
                    labels.add(agentCode == 0 ? L.t("Поставить Fling Agent") : L.t("Обновить Fling Agent"));
                    acts.add(() -> installAgent(h));
                }
                labels.add(L.t("Приложения"));
                acts.add(() -> {
                    try { startActivity(new Intent().setClassName(this, "app.fling.AppsActivity").putExtra("host", h).putExtra("port", 5555)); }
                    catch (Exception e) { showError(e.getMessage()); }
                });
                labels.add(L.t("Закрыть"));
                acts.add(null);
                ui.ask(this, nz(devName, L.t("Телевизор")), null, col, labels.toArray(new String[0]), acts.toArray(new Runnable[0]));
            });
        });
    }

    private void installAgent(String h) {
        say(L.t("Ставлю Fling Agent. Если ТВ спросит — подтвердите на его экране."));
        bg(() -> {
            try {
                TvAgent.install(this, adb, h);
                main.post(() -> { hideNotice.run(); toast(L.t("Fling Agent работает на ТВ")); });
            } catch (Exception e) {
                Diag.log("agent", String.valueOf(e));
                main.post(() -> { hideNotice.run(); showError(L.t("Fling Agent не установился: ") + e.getMessage()); });
            }
        });
    }

    private void tvShell(String h, String cmd, String done) {
        bg(() -> {
            try {
                sh(h, cmd);
                if (done != null) main.post(() -> toast(done));
            } catch (Exception e) { main.post(() -> showError(L.t("ТВ не ответил: ") + e.getMessage(), fix(L.t("Повторить"), () -> tvShell(h, cmd, done)))); }
        });
    }

    /** `pm trim-caches` asks Android to free that much from every app's cache; then how much it freed. */
    private void clearTvCache(String h, String freeBefore) {
        say(L.t("Очищаю кэш…"));
        bg(() -> {
            String msg;
            try {
                sh(h, "pm trim-caches 999G");
                Map<String, String> after = TvIcons.info(this, adb, h);
                long freed = parseLong(after.get("disk_free")) - parseLong(freeBefore);
                msg = freed > 1 << 20 ? L.f("Освобождено %s", gb(String.valueOf(freed))) : L.t("Кэш уже был пуст");
            } catch (Exception e) { msg = L.t("ТВ не ответил: ") + e.getMessage(); }
            final String m = msg;
            main.post(() -> { hideNotice.run(); toast(m); });
        });
    }

    private static long parseLong(String s) { try { return Long.parseLong(s); } catch (Exception e) { return 0; } }

    private static String gb(String bytes) {
        long b = parseLong(bytes);
        if (b <= 0) return "?";
        String g = String.format(java.util.Locale.ROOT, "%.1f", b / (double) (1L << 30));
        if (!L.english()) g = g.replace('.', ',');                   // 1,9 ГБ in Russian
        return b >= 1L << 30 ? g + " " + L.t("ГБ")
                : (b >> 20) + " " + L.t("МБ");
    }

    private static String uptime(String secs) {
        long s = parseLong(secs);
        long d = s / 86400, hh = s % 86400 / 3600, mm = s % 3600 / 60;
        return d > 0 ? L.f("%d д %d ч", d, hh) : hh > 0 ? L.f("%d ч %d мин", hh, mm) : L.f("%d мин", mm);
    }

    /** Short tips, one at a time, over the real screen (Tour); the long guide stays one tap away. */
    private void startTour() {
        List<Tour.Step> steps = new ArrayList<>();
        steps.add(new Tour.Step(tvRow, L.t("Ваш телевизор"),
                L.t("Flingport находит ТВ в той же сети Wi‑Fi. «Сменить» — другой ТВ или добавить по IP.")));
        steps.add(new Tour.Step(setupBox, L.t("Связать с ТВ"),
                L.t("Нажмите, и на ТВ появится код из 6 символов. После этого работают пауза, приложения и стрелки.")));
        steps.add(new Tour.Step(blocks.get("apps"), L.t("Приложения"),
                L.t("Плитки приложений ТВ. Удерживайте плитку и тяните, чтобы переставить.")));
        steps.add(new Tour.Step(blocks.get("modes"), L.t("Кнопки · Тачпад · Мышь"),
                L.t("Тачпад: свайп — стрелки, касание — OK. Мышь: курсор на ТВ, нужна отладка.")));
        if (analogBuilt) steps.add(new Tour.Step(blocks.get("pad"), L.t("Аналоговый пульт"),
                L.t("Нажмите у края круга или ведите палец: стрелка в ту сторону, чем дальше — тем чаще. В центре касание — OK, удержание — «Назад». Кнопки возвращаются в Настройках.")));
        steps.add(new Tour.Step(blocks.get("volume"), L.t("Громкость"),
                L.t("Кнопки громкости телефона тоже управляют ТВ.")));
        steps.add(new Tour.Step(blocks.get("type"), L.t("Ввод текста"),
                L.t("Текст уходит в поле, открытое на ТВ. Микрофон: удерживайте и говорите.")));
        steps.add(new Tour.Step(blocks.get("custom"), L.t("Свои кнопки"),
                L.t("Клавиша пульта, приложение, текст или уровень громкости. Добавляются в настройке пульта — карандаш.")));
        steps.add(new Tour.Step(editKey, L.t("Настроить пульт"),
                L.t("Порядок блоков, скрытые блоки, свои кнопки, плиток в ряд, размер кнопок.")));
        steps.add(new Tour.Step(linkCard, L.t("Отправить видео"),
                L.t("В YouTube или браузере: «Поделиться» → «На телевизор». Или скопируйте ссылку и вставьте её здесь.")));
        steps.add(new Tour.Step(nowCard, L.t("Что играет"),
                L.t("Пауза, ±30 секунд и громкость того, что идёт на ТВ.")));
        steps.add(new Tour.Step(liveKey, "LIVE",
                L.t("Экран ТВ на телефоне: смотрите и управляйте — дома и через Tailscale.")));
        steps.add(new Tour.Step(gearView, L.t("Настройки"),
                L.t("Тема, цвет акцента, язык, уведомление с кнопками и кнопки громкости.")));
        steps.add(new Tour.Step(helpView, L.t("Подсказки"),
                L.t("Подсказки повторяет кнопка «?».")));
        Tour.start(this, ui, scroll, steps, () -> Help.show(this, ui));
    }

    // ================================================================ state → views

    static String clock(double t) {
        if (Double.isNaN(t) || t < 0) t = 0;
        long s = Math.round(t);
        long h = s / 3600, m = s % 3600 / 60, x = s % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, x) : String.format(Locale.ROOT, "%d:%02d", m, x);
    }

    private void updateTimes() {
        final Cast.Status st = view();
        if (st == null) return;
        double el = st.elapsedNow(), d = st.duration;
        nowEl.setText(clock(el));
        nowRem.setText(d > 0 && d > el ? "−" + clock(d - el) : "");
        nowProg.set(d > 0 ? (int) Math.round(el * 100 / d) : 0);
    }

    private static String appName(String pkg) {
        if (pkg == null) return null;
        String tile = tileNames.get(pkg);
        if (tile != null) return tile;
        String tv = TvIcons.peek(pkg);                              // as the TV itself calls it
        if (tv != null) return tv;
        for (String[] a : TV_APPS) if (a[2].equals(pkg)) return a[0];
        for (String[] a : KNOWN_APPS) if (a[0].equals(pkg)) return L.t(a[1]);
        String tail = pkg.substring(pkg.lastIndexOf('.') + 1);
        return tail.isEmpty() ? pkg : Character.toUpperCase(tail.charAt(0)) + tail.substring(1);
    }

    private boolean adbWasOk;

    /** "Подключаюсь…" for over 5 s: "Переподключить" beside it. Up again: a link error on the bar goes. */
    private void syncConnecting() {
        int ls = linkState();
        long now = SystemClock.elapsedRealtime();
        boolean remote = host != null && !ir.handles(host) && (atv.paired(host) || own() != null);
        if (ls == LINK_CONNECTING && remote && resumed) {
            if (connectingSince == 0) connectingSince = now;
            long left = connectingSince + 5000 - now;
            if (left > 0) { main.removeCallbacks(syncLater); main.postDelayed(syncLater, left + 50); }
        } else connectingSince = 0;
        reconnKey.setVisibility(connectingSince > 0 && now - connectingSince >= 5000 ? View.VISIBLE : View.GONE);
        if (ls == LINK_UP && linkError(lastNotice) && noticeBar != null && noticeBar.getVisibility() == View.VISIBLE) hideNotice.run();
    }

    private final Runnable syncLater = this::sync;

    private void sync() {
        if (root == null || destroyed) return;
        if (adbOk() != adbWasOk) {                                  // ADB came (or went): the tiles may ask about icons
            adbWasOk = adbOk();
            buildApps();
        }
        final Cast.Status st = view();
        boolean paired = paired();

        if (host == null) {
            pathChip.setText(L.t("Ищу телевизор в сети…"));
            pathChip.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
            pathChip.setContentDescription(null);
        } else {
            pathChip.setText(nz(devName, host));
            int ls = linkState();
            int dot = ls == LINK_UP ? ui.green : ls == LINK_OFFLINE ? ui.red : ui.fgA(0.3f);
            android.graphics.drawable.GradientDrawable d = ui.oval(dot);
            d.setSize(ui.dp(10), ui.dp(10));
            pathChip.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null);
            pathChip.setContentDescription(nz(devName, host) + ". " + pathLabel());
        }
        liveKey.setAlpha(host != null && "ok".equals(Adb.lastState) ? 1f : 0.45f);

        // now playing
        boolean media = st != null && st.hasMedia();
        nowCard.setVisibility(media ? View.VISIBLE : View.GONE);
        if (media) {
            String cid = st.contentId == null ? "" : st.contentId;
            boolean yt = cid.matches("[\\w-]{11}");
            String img = st.imageUrl != null ? st.imageUrl : yt ? "https://img.youtube.com/vi/" + cid + "/hqdefault.jpg" : artFor(st.title, st.subtitle);
            loadImage(img, nowArt);
            String title = st.title;
            String sub = st.subtitle != null ? st.subtitle : st.appName;
            if (title == null && yt) {
                if (ytTitles.containsKey(cid)) {
                    title = ytTitles.get(cid);
                    String a = ytTitles.get(cid + "#author");
                    if (a != null) sub = a + " · YouTube";
                } else fetchYoutubeTitle(cid, t -> sync());
            }
            if (st.stuck()) {
                // frozen Cast session: its cover/title are from long ago — don't show them
                loadImage(null, nowArt);
                String app = tvApp != null ? appName(tvApp) : (st.appName != null ? st.appName : "YouTube");
                title = L.f("%s на ТВ", app);
                sub = L.t("ТВ не сообщает, что сейчас играет — показываю только приложение.");
            }
            nowTitle.setText(title != null ? title : L.t("Воспроизводится"));
            nowSub.setText(sub == null ? "" : sub);
            nowSub.setVisibility(sub == null ? View.GONE : View.VISIBLE);
            updateTimes();
            boolean stuck = st.stuck();
            String icon = stuck ? (paired ? "pause" : "pause") : st.playing() ? "pause" : "play";
            playIcon.setImageDrawable(new Ui.Glyph(icon, ui.accent, 2.0f));
            nowHint.setText(stuck && !paired ? L.t("ТВ не принимает команды по Chromecast для этого видео. Нажмите «Связать с ТВ» ниже — пауза и перемотка будут работать как кнопки пульта.") : "");
            nowHint.setVisibility(stuck && !paired ? View.VISIBLE : View.GONE);
            if (volPending < 0) {
                if (adbOk() && tvVolMax > 0 && tvVol >= 0 && !isSamsung()) {   // the TV's own volume
                    castVol.set(Math.round(tvVol * 100f / tvVolMax));
                    castVolNum.setText(String.valueOf(tvVol));
                } else if (st.volume >= 0) { castVol.set(st.volume); castVolNum.setText(String.valueOf(st.volume)); }
            }
            boolean queue = inQueue();
            boolean tvKeys = !queue && (tvMedia() || st.stuck()) && (paired() || adbOk());
            prevKey.setVisibility(queue || tvKeys ? View.VISIBLE : View.GONE);
            nextKey.setVisibility(queue || tvKeys ? View.VISIBLE : View.GONE);
            boolean ytId = st.contentId != null && st.contentId.matches("[\\w-]{11}");
            boolean ytApp = ytId || (tvApp != null && tvApp.contains("youtube")) || "YouTube".equals(st.appName);
            boolean ours = !tvMedia() && !st.stuck();                          // Flingport's own cast session
            xLink.setVisibility(ytId ? View.VISIBLE : View.GONE);
            boolean ytLinked = ytOnTv(st) && ytExact();
            xSpeed.setVisibility((ours && !ytApp) || ytLinked ? View.VISIBLE : View.GONE);   // a media receiver, or YouTube over Lounge
            nowProg.setEnabled(st.duration > 0 && (!ytOnTv(st) || ytLinked));   // YouTube without its code: ±30 s keys only
            xSpeed.setText(speedLabel(st.rate));
            xRestart.setVisibility(ours && st.duration > 0 ? View.VISIBLE : View.GONE);

            // five keys need 300 dp: on narrower phones a queue shows previous / play / next only
            boolean seekKeys = !(queue || tvKeys) || getResources().getConfiguration().screenWidthDp >= 360;
            seekBack.setVisibility(seekKeys ? View.VISIBLE : View.GONE);
            seekFwd.setVisibility(seekKeys ? View.VISIBLE : View.GONE);
            int gap = ui.dp(queue || tvKeys ? (seekKeys ? 14 : 24) : 28);
            if (gap1.getLayoutParams().width != gap) { gap1.getLayoutParams().width = gap; gap2.getLayoutParams().width = gap; gap1.requestLayout(); gap2.requestLayout(); }
        }
        // media notification + lock-screen controls (CastService) while the TV plays a Cast session
        Cast.Status cs = this.st;
        if (resumed && host != null && cs != null && cs.hasMedia() && !CastService.running && prefs.getBoolean("notify", true)
                && !String.valueOf(cs.contentId).equals(CastService.dismissed)) {
            askNotifications();
            CastService.show(this, host);
        }

        // link
        boolean hasLink = link != null;
        linkArtFrame.setVisibility(hasLink && youtubeId(link) != null ? View.VISIBLE : View.GONE);
        linkTitleView.setVisibility(hasLink ? View.VISIBLE : View.GONE);
        ((View) linkHost.getParent()).setVisibility(hasLink ? View.VISIBLE : View.GONE);
        linkEmpty.setVisibility(hasLink ? View.GONE : View.VISIBLE);
        linkCastRow.setVisibility(hasLink ? View.VISIBLE : View.GONE);
        if (hasLink) {
            linkTitleView.setText(nz(linkTitle, link));
            linkHost.setText(hostOf(link));
            boolean direct = isDirectMedia(link), yt = youtubeId(link) != null;
            if (direct) { linkKind.setText(own() != null ? L.t("видеофайл") : L.t("видеофайл · Chromecast")); linkKind.setTextColor(ui.green); }
            else if (yt) { linkKind.setText(paired ? L.t("откроется в YouTube на ТВ") : L.t("сначала «Связать с ТВ»")); linkKind.setTextColor(paired ? ui.green : ui.fgA(0.55f)); }
            else { linkKind.setText(paired ? L.t("откроется на ТВ") : L.t("сначала «Связать с ТВ»")); linkKind.setTextColor(ui.fgA(0.55f)); }
            linkCastRow.setEnabled(host != null && (direct || paired));
            linkCastRow.title.setText(media ? L.t("Отправить вместо текущего") : L.t("Отправить на ТВ"));
        }
        recentBox.removeAllViews();
        List<String[]> rec = recents();
        if (!rec.isEmpty()) {
            recentBox.addView(ui.separator());
            TextView l = ui.label(L.t("Недавние"));
            recentBox.addView(l, ui.margins(Ui.lp(-1, -2), 10, 4, 10, 4));
            for (String[] x : rec) {
                String t = x[1].isEmpty() ? x[0] : x[1];
                Ui.Row row = ui.row(t, "clock", hostOf(x[0]), false, v -> { setLink(x[0], x[1].isEmpty() ? null : x[1]); castLink(x[0], x[1].isEmpty() ? null : x[1]); });
                row.title.setTextSize(15);
                row.trailing.setTextSize(12);
                recentBox.addView(row);
            }
        }

        // tv
        boolean starting = pairState.equals("starting");
        boolean pin = pairState.equals("pin") || pairState.equals("verifying");
        boolean idleLike = pairState.equals("idle") || pairState.equals("failed");
        startingBox.setVisibility(starting ? View.VISIBLE : View.GONE);
        pinBox.setVisibility(pin ? View.VISIBLE : View.GONE);
        pinEdit.setEnabled(!pairState.equals("verifying"));
        pinOk.setText(pairState.equals("verifying") ? "…" : L.t("Связать"));
        pinOk.setAlpha(pinEdit.getText().length() == 6 ? 1f : 0.4f);
        setupBox.setVisibility(idleLike && !paired ? View.VISIBLE : View.GONE);
        ctlBox.setVisibility(idleLike && (paired || (adbOk() && !isSamsung())) ? View.VISIBLE : View.GONE);
        // one volume control: with the remote's − / + on screen the now-playing card shows no slider
        boolean remoteVol = ctlBox.getVisibility() == View.VISIBLE && (editLayout || !lay.hides("volume"));
        volSpk.setVisibility(remoteVol ? View.GONE : View.VISIBLE);
        castVol.setVisibility(remoteVol ? View.GONE : View.VISIBLE);
        castVolNum.setVisibility(remoteVol ? View.GONE : View.VISIBLE);
        volRow.setVisibility(remoteVol ? View.GONE : View.VISIBLE);
        samBox.setVisibility(own() != null ? View.VISIBLE : View.GONE);
        for (View v : samOnly) v.setVisibility(isSamsung() ? View.VISIBLE : View.GONE);
        pinFail.setText(pairMsg);
        pinFail.setVisibility((pairState.equals("failed") || pin) && !pairMsg.isEmpty() ? View.VISIBLE : View.GONE);
        if (paired || adbOk()) {                                  // ADB alone shows the remote too: same state
            TvLink ownK = own();
            String now = ownK != null
                    ? (samState.equals("ready") ? ownK.label()
                       : samState.equals("waiting") ? ownK.askText()
                       : samState.equals("denied") ? L.t("ТВ не разрешил подключение")
                       : samState.equals("error") || samState.equals("offline") ? L.t("ТВ не отвечает") : L.t("Подключаюсь…"))
                    : tvApp != null && HIDDEN.contains(tvApp) ? L.t("Главный экран")
                    : linkState() == LINK_OFFLINE ? offlineCause()
                    : linkState() == LINK_CONNECTING ? L.t("Подключаюсь…")
                    : tvApp != null ? L.f("Сейчас: %s", appName(tvApp)) : Boolean.FALSE.equals(tvOn) ? L.t("ТВ выключен") : L.t("Главный экран");
            tvNow.setText(now);
            syncConnecting();
            for (TextView c : chips) ui.setChipActive(c, c.getTag().equals(tvApp));
            int pm = lay.hides("modes") && !editLayout ? 0 : padMode;   // no mode switch on screen: the keys
            dpadBox.setVisibility(pm == 0 ? View.VISIBLE : View.GONE);
            volKeysRow.setVisibility(builtSide && pm == 0 ? View.GONE : View.VISIBLE);   // the rocker beside the ring has them
            padBox.setVisibility(pm == 1 ? View.VISIBLE : View.GONE);
            mouseBox.setVisibility(pm == 2 ? View.VISIBLE : View.GONE);
            mouseBox.show(pm == 2 && resumed && !lay.hides("pad") && !demo, host, adbOk());
            micIcon.setImageDrawable(new Ui.Glyph(voice ? "mic_fill" : "mic", voice ? ui.red : ui.onTonal, 1.3f));
            micKey.setBackground(ui.rippleOval(voice ? Ui.alpha(ui.red, 0.15f) : ui.tonal));
            listening.setVisibility(voice ? View.VISIBLE : View.GONE);
            // one main volume: the device that sets the loudness (AudioChain) — a slider when its
            // level is known (it has its own mute), else the − 🔇 + keys
            AudioChain ch = chain();
            AudioChain.Hop m = mainHop = ch.main;
            setIfNew(tvVolLabel, m.name);
            tvVolRow.setVisibility(m.known() ? View.VISIBLE : View.GONE);
            if (m.known() && !moving(m)) { tvVolSlider.set(m.pct()); tvVolNum.setText(String.valueOf(m.level)); }
            // the others a tap away; they open by themselves only when a box below its top holds the
            // sound down, and the person's open / close wins
            List<AudioChain.Hop> more = ch.others();
            boolean open = !more.isEmpty() && (boxVolOpen != null ? boxVolOpen : ch.autoOpen() || volPending >= 0);
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < volRows.length; i++) {
                AudioChain.Hop o = i < more.size() ? more.get(i) : null;
                volHops[i] = o;
                volRows[i].setVisibility(o != null && open ? View.VISIBLE : View.GONE);
                if (o == null) continue;
                setIfNew(volLabels[i], o.name);
                if (!moving(o)) { volSliders[i].set(o.pct()); volNums[i].setText(String.valueOf(o.level)); }
                line.append(line.length() == 0 ? "" : " · ").append(L.f("Громкость %s: %s из %s", o.name, String.valueOf(o.level), String.valueOf(o.max)));
            }
            boxVolLink.setVisibility(more.isEmpty() ? View.GONE : View.VISIBLE);
            if (!more.isEmpty())
                setIfNew(boxVolLink, open ? (more.size() == 1 && more.get(0).kind == AudioChain.BOX ? L.t("Скрыть громкость приставки")
                        : L.t("Скрыть громкость других устройств")) + " ▴" : line + " ▾");
            boolean slid = !lay.hides("sliders") && tvVolRow.getVisibility() == View.VISIBLE;
            if (slid && !editLayout) volKeysRow.setVisibility(View.GONE);
            // what the phone's keys (and − / +) drive, when it isn't the device on screen itself
            boolean itself = m.kind == AudioChain.SELF || own() != null;
            AudioChain.Facts cf = chainFacts;
            boolean avrAway = cf != null && cf.avr && cf.avrActive && m.kind != AudioChain.AVR;   // over HDMI-CEC only, and the box doesn't pass keys on
            String hint;
            if (avrAway) hint = L.f("Звук идёт через «%s». Его громкость Flingport меняет, когда приставка передаёт громкость по HDMI-CEC.", cf.avrName);
            else if (itself) hint = L.t("Кнопки громкости телефона тоже управляют ТВ");
            else hint = (volKeys() ? L.f("Кнопки громкости телефона меняют громкость: %s", m.name) : L.f("Громкость: %s", m.name))
                    + (m.via == AudioChain.VIA_NET && tva.fresh(m.host) && tva.muted(m.host) ? " · " + L.t("без звука") : "");
            ((TextView) hwHint).setText(hint);
            ((TextView) hwHint).setTextColor(itself && !avrAway ? ui.fgA(0.35f) : ui.accent);
            hwHint.setVisibility(volKeys() || !itself || avrAway ? View.VISIBLE : View.GONE);
            long sleepAt = SleepTimer.endsAt(this);
            sleepRow.trailing.setText(sleepAt > 0 ? L.f("в %s", hhmm(sleepAt)) : L.t("выкл."));
            sleepRow.trailing.setTextColor(sleepAt > 0 ? ui.accent : ui.fgA(0.35f));
        }

        // the fast channel: also before the remote shows (it may take a second to start on the TV)
        fast.show(resumed && adbLikely() && prefs.getBoolean("fast_keys", true)
                && host != null && links.of(host) == null && !ir.handles(host), host);

        irSync();
    }

    /** An IR TV: the remote's keys, digits and channels; nothing that needs the network. */
    private void irSync() {
        boolean on = ir.handles(host);
        for (View v : irHide) v.setVisibility(on ? View.GONE : View.VISIBLE);
        boolean linkHidden = lay.hides("link");                      // the person hid it (dimmed while arranging)
        linkCard.setVisibility(on || (linkHidden && !editLayout) ? View.GONE : View.VISIBLE);
        linkCard.setAlpha(editLayout && linkHidden ? 0.5f : 1f);
        final boolean noAdb = on || own() != null;
        for (View v : adbOnly) v.setVisibility(noAdb ? View.GONE : View.VISIBLE);
        irPad.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) return;
        irPad.bind(host);
        for (View v : new View[]{startingBox, pinBox, setupBox, pinFail, samBox, nowCard, padBox, mouseBox, tvVolRow, volRows[0], volRows[1], boxVolLink, listening})
            v.setVisibility(View.GONE);
        ctlBox.setVisibility(View.VISIBLE);
        dpadBox.setVisibility(View.VISIBLE);
        volKeysRow.setVisibility(builtSide ? View.GONE : View.VISIBLE);
        mouseBox.show(false, null, false);
        fast.show(false, null);
        tvNow.setText(L.t("ИК") + " · " + ir.label(host));
        ((TextView) hwHint).setText(L.t("Кнопки громкости телефона тоже управляют ТВ"));
        ((TextView) hwHint).setTextColor(ui.fgA(0.35f));
        hwHint.setVisibility(volKeys() ? View.VISIBLE : View.GONE);
    }

    private static String nz(String a, String b) { return a == null || a.isEmpty() ? b : a; }
}
