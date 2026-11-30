// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Installs apps on the TV from the phone over ADB: a plain .apk, or a split bundle
 *  (.apks / .apkm / .xapk — a zip of several APKs, an .xapk maybe with OBB data).
 *  The file is read on the phone first (name, version, icon), then pushed to the TV and handed
 *  to `pm`. Several files go one after another.
 *  Extras: "host", "port" (5555), or EXTRA_STREAM uris (Share); no uris → the file picker.
 *  The activity is exported for Share: "host" / "port" are taken only from Flingport's own screens
 *  (Guard.fromFling), and only other apps' content:// files are read. */
public class InstallActivity extends Activity {
    private static final int REQ_PICK = 1;
    private static final String TMP = "/data/local/tmp/fling-install.apk";
    private static final String[] MIMES = {"application/vnd.android.package-archive", "application/vnd.apkm",
            "application/vnd.apks", "application/xapk-package-archive", "application/octet-stream",
            "application/zip", "application/x-zip-compressed"};
    /** ABI names as they appear in split file names, longest first (armeabi_v7a before armeabi). */
    private static final String[] ABIS = {"armeabi_v7a", "arm64_v8a", "x86_64", "armeabi", "x86", "mips64", "mips"};

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService prep = daemon("install-read"), work = daemon("install");
    private Ui ui;
    private String host;
    private int port;
    private Adb adb;
    private volatile AdbLink link;
    private File cache;

    private final List<Item> items = new ArrayList<>();
    private boolean auto;                        // "Install" tapped: every ready file goes in turn
    private volatile boolean cancelled;
    private volatile Item current;
    private int seq;

    private LinearLayout list;
    private CheckBox downgrade, grant;
    private TextView installBtn, cancelBtn, note;

    private static ExecutorService daemon(String name) {
        return Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, name); t.setDaemon(true); return t; });
    }

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(base); Ui.applyNight(this, base); }

    @Override protected void onCreate(Bundle b) {
        L.init(this);
        Ui.applyAccent(this);
        super.onCreate(b);
        ui = new Ui(this);
        adb = new Adb(getApplicationContext());
        cache = new File(getCacheDir(), "install");
        wipe(cache);
        cache.mkdirs();
        Intent i = getIntent();
        if (!Guard.genuine(this)) { Guard.showBlocked(this, ui); return; }
        boolean ours = Guard.fromFling(i);                  // another app can't aim Flingport at another address
        host = ours ? i.getStringExtra("host") : null;
        if (host == null) host = getSharedPreferences("fling", MODE_PRIVATE).getString("host", null);
        port = ours ? i.getIntExtra("port", 5555) : 5555;
        if (port <= 0 || port > 65535) port = 5555;
        build();
        ArrayList<Uri> uris = shared(i);
        if (!uris.isEmpty()) add(uris);
        else if (b == null) pick();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (list == null) return;                           // the "modified copy" screen
        ArrayList<Uri> uris = shared(i);
        if (!uris.isEmpty()) add(uris);
    }

    @Override protected void onDestroy() {
        cancelled = true;
        AdbLink l = link;
        link = null;
        if (l != null) l.close();
        prep.shutdownNow();
        work.shutdownNow();
        for (Item it : items) it.release();
        wipe(cache);
        super.onDestroy();
    }

    // ------------------------------------------------------------ screen

    private void build() {
        getWindow().setBackgroundDrawable(new ColorDrawable(ui.page));
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().getDecorView();
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(ui.dark ? 0 : light, light);
            }
        } else {
            int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!ui.dark) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            getWindow().getDecorView().setSystemUiVisibility(f);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.page);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout root = ui.col();
        root.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(24));
        FrameLayout center = new FrameLayout(this);
        center.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {   // tablets: a centred column
            int max = ui.dp(480);
            if (r - l > max && v.getLayoutParams().width != max) { v.getLayoutParams().width = max; v.requestLayout(); }
        });
        setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((v, ins) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(ins.getSystemWindowInsetLeft(), ins.getSystemWindowInsetTop(), ins.getSystemWindowInsetRight(), ins.getSystemWindowInsetBottom());
            }
            return Build.VERSION.SDK_INT >= 30 ? WindowInsets.CONSUMED : ins.consumeSystemWindowInsets();
        });

        LinearLayout header = ui.row();
        header.setPadding(0, ui.dp(6), ui.dp(4), ui.dp(14));
        View back = ui.key("left", null, 36, false, v -> finish());
        back.setContentDescription(L.t("Назад"));
        header.addView(back);
        LinearLayout titles = ui.col();
        titles.setPadding(ui.dp(10), 0, 0, 0);
        titles.addView(ui.text(L.t("Установка на ТВ"), 24, ui.fg, true));
        if (host != null) {
            TextView sub = ui.text(host, 13, ui.fgA(0.5f), false);
            sub.setPadding(0, ui.dp(4), 0, 0);
            titles.addView(sub);
        }
        header.addView(titles, Ui.lpW(1));
        root.addView(header);

        LinearLayout opts = ui.card();
        downgrade = option(L.t("Разрешить откат версии"));
        grant = option(L.t("Выдать разрешения"));
        opts.addView(downgrade);
        opts.addView(grant);
        root.addView(opts, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 14));

        list = ui.col();
        root.addView(list, Ui.lp(-1, -2));

        note = ui.text("", 14, ui.red, false);
        note.setGravity(Gravity.CENTER);
        note.setVisibility(View.GONE);
        root.addView(note, ui.margins(Ui.lp(-1, -2), 8, 4, 8, 10));

        installBtn = button(L.t("Установить"), true, v -> startInstall());
        root.addView(installBtn, ui.margins(Ui.lp(-1, -2), 0, 4, 0, 0));
        cancelBtn = button(L.t("Отмена"), false, v -> cancel());
        root.addView(cancelBtn, ui.margins(Ui.lp(-1, -2), 0, 8, 0, 0));
        TextView pickBtn = button(L.t("Выбрать файлы"), false, v -> pick());
        root.addView(pickBtn, ui.margins(Ui.lp(-1, -2), 0, 8, 0, 0));
        if (host == null) { note.setText(L.t("Нет ТВ — выберите его в Flingport")); note.setVisibility(View.VISIBLE); }
        refresh();
    }

    private CheckBox option(String label) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        c.setTextColor(ui.fg);
        c.setButtonTintList(ColorStateList.valueOf(ui.accent));
        c.setMinHeight(ui.dp(46));
        c.setPadding(ui.dp(6), 0, ui.dp(8), 0);
        c.setBackground(pressable(0x00000000, 12));
        return c;
    }

    /** A button that lights up while pressed (a stronger tone under the ripple). */
    private TextView button(String label, boolean main, View.OnClickListener on) {
        TextView t = ui.text(label, 16, main ? ui.onPrimC : ui.onTonal, main);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(ui.dp(50));
        t.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        t.setBackground(pressable(main ? ui.primC : ui.tonal, 16));
        t.setOnClickListener(on);
        return t;
    }

    private Drawable pressable(int color, float r) {
        StateListDrawable s = new StateListDrawable();
        int lit = color == 0 ? ui.accA(0.18f) : Ui.blend(color, ui.accent, 0.35f);
        s.addState(new int[]{android.R.attr.state_pressed}, ui.round(lit, r));
        s.addState(new int[]{}, ui.round(color, r));
        return ui.ripple(s, ui.round(0xFFFFFFFF, r));
    }

    /** Buttons and the note follow the queue. */
    private void refresh() {
        int ready = 0;
        boolean busy = current != null;
        for (Item it : items) if (it.state == Item.READY) ready++;
        installBtn.setVisibility(host != null && ready > 0 && !auto ? View.VISIBLE : View.GONE);
        installBtn.setText(ready > 1 ? L.f("Установить (%d)", ready) : L.t("Установить"));
        cancelBtn.setVisibility(busy ? View.VISIBLE : View.GONE);
        downgrade.setEnabled(!busy);
        grant.setEnabled(!busy);
        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ------------------------------------------------------------ files in

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, MIMES)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_PICK); }
        catch (Exception e) { say(L.t("На телефоне нет приложения для выбора файлов.")); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) {
            if (req == REQ_PICK && items.isEmpty()) finish();   // nothing chosen: back where we came from
            return;
        }
        ArrayList<Uri> uris = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) for (int k = 0; k < cd.getItemCount(); k++) { Uri u = cd.getItemAt(k).getUri(); if (u != null) uris.add(u); }
        else if (data.getData() != null) uris.add(data.getData());
        add(uris);
    }

    @SuppressWarnings("deprecation")
    private static ArrayList<Uri> shared(Intent i) {
        ArrayList<Uri> out = new ArrayList<>();
        if (i == null) return out;
        String a = i.getAction();
        if (Intent.ACTION_SEND.equals(a)) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) out.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) for (Uri u : l) if (u != null) out.add(u);
        } else if (Guard.fromFling(i)) {
            ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);   // started by Flingport with files
            if (l != null) {
                for (Uri u : l) if (u != null) out.add(u);
            } else {
                Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u != null) out.add(u);
            }
        }
        if (out.isEmpty() && i.getClipData() != null && (Intent.ACTION_SEND.equals(a) || Intent.ACTION_SEND_MULTIPLE.equals(a)))
            for (int k = 0; k < i.getClipData().getItemCount(); k++) {
                Uri u = i.getClipData().getItemAt(k).getUri();
                if (u != null) out.add(u);
            }
        i.removeExtra(Intent.EXTRA_STREAM);   // not again on a new intent
        // other apps' content only: a file:// URI or Flingport's own provider would be read with
        // Flingport's rights (its private files, the reports) and pushed to the TV
        out.removeIf(u -> !"content".equals(u.getScheme()) || u.getAuthority() == null
                || u.getAuthority().equals(BuildConfig.APPLICATION_ID + ".files"));
        return out;
    }

    private void add(List<Uri> uris) {
        for (Uri u : uris) {
            Item it = new Item(u, ++seq);
            items.add(it);
            list.addView(it.view, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));
            it.show(L.t("Читаю файл…"), ui.fgA(0.55f));
            prep.execute(() -> {
                try { read(it); it.state = Item.READY; }
                catch (Exception e) {
                    it.state = Item.FAILED;
                    it.error = e instanceof IOException && e.getMessage() != null && !(e instanceof java.util.zip.ZipException)
                            ? e.getMessage() : L.t("Файл не открылся");
                }
                h.post(() -> {
                    it.showInfo();
                    if (it.state == Item.FAILED) { it.show(it.error, ui.red); it.release(); }
                    else it.show(auto ? L.t("В очереди") : it.summary(), ui.fgA(0.55f));
                    if (auto && it.state == Item.READY) queue(it);
                    refresh();
                });
            });
        }
        refresh();
    }

    // ------------------------------------------------------------ reading on the phone

    /** Opens the file, finds out what it is and reads the app's name, version and icon. */
    private void read(Item it) throws IOException {
        String name = null;
        long size = -1;
        try (Cursor c = getContentResolver().query(it.uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) name = c.getString(0);
                if (!c.isNull(1)) size = c.getLong(1);
            }
        } catch (Exception ignored) {}
        if (name == null) name = it.uri.getLastPathSegment();
        it.fileName = name == null ? "?" : name;
        String ext = ext(it.fileName);
        // a real file is read in place (through its descriptor); anything else is copied to the cache
        try { it.pfd = getContentResolver().openFileDescriptor(it.uri, "r"); } catch (Exception ignored) {}
        if (it.pfd != null && it.pfd.getStatSize() > 0) {
            it.path = "/proc/self/fd/" + it.pfd.getFd();
            it.size = it.pfd.getStatSize();
            if (!new File(it.path).canRead()) it.path = null;
        }
        boolean zipOk = false;
        if (it.path != null) zipOk = probe(it.path);
        if (it.path == null || !zipOk) {
            copy(it, size);
            zipOk = probe(it.path);
        }
        if (!zipOk) throw new IOException(L.t("Не APK-файл"));
        try (ZipFile z = new ZipFile(it.path)) {
            if (z.getEntry("AndroidManifest.xml") != null) {              // a plain APK
                it.bundle = false;
                it.apks.add(new Part(null, it.size, "base.apk"));
                info(it, it.path, ext);
                return;
            }
            it.bundle = true;
            String pkg = null;
            ZipEntry mf = z.getEntry("manifest.json");                     // .xapk
            if (mf != null) try { pkg = new JSONObject(text(z, mf)).optString("package_name", null); } catch (Exception ignored) {}
            boolean splitsDir = false;
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); )
                if (en.nextElement().getName().startsWith("splits/")) { splitsDir = true; break; }
            Part base = null;
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (e.isDirectory() || n.contains("..")) continue;
                String low = n.toLowerCase(Locale.ROOT);
                if (low.startsWith("android/obb/")) { it.obbs.add(new Part(n, e.getSize(), n.substring("android/obb/".length()))); continue; }
                if (!low.endsWith(".apk")) continue;
                if (splitsDir && !n.startsWith("splits/")) continue;          // bundletool's standalone APKs: not with splits
                Part p = new Part(n, e.getSize(), base(n));
                it.apks.add(p);
                String b = p.file.toLowerCase(Locale.ROOT);
                if (b.equals("base.apk") || b.equals("base-master.apk") || (pkg != null && b.equals(pkg.toLowerCase(Locale.ROOT) + ".apk"))) base = p;
            }
            if (it.apks.isEmpty()) throw new IOException(ext.equals("apkm") ? L.t("Зашифрованный .apkm — установить нельзя") : L.t("Не APK-файл"));
            if (base == null) for (Part p : it.apks) if (base == null || p.size > base.size) base = p;
            File bf = new File(cache, it.n + "-base.apk");
            try (InputStream in = z.getInputStream(z.getEntry(base.entry)); OutputStream out = new FileOutputStream(bf)) {
                pipe(in, out);
            }
            it.baseCopy = bf;
            info(it, bf.getPath(), ext);
            if (pkg == null) pkg = it.pkg;
            it.obbPkg = pkg;
        }
    }

    /** Name, version and icon from the APK itself. */
    private void info(Item it, String path, String ext) throws IOException {
        PackageManager pm = getPackageManager();
        PackageInfo pi = null;
        try { pi = pm.getPackageArchiveInfo(path, 0); } catch (Exception ignored) {}
        if (pi == null && path.startsWith("/proc/")) {                     // the parser could not open it in place
            copy(it, it.size);
            path = it.path;
            try { pi = pm.getPackageArchiveInfo(path, 0); } catch (Exception ignored) {}
        }
        if (pi == null) throw new IOException(ext.equals("apkm") ? L.t("Зашифрованный .apkm — установить нельзя") : L.t("Файл повреждён"));
        it.pkg = pi.packageName;
        long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        it.version = (pi.versionName != null ? pi.versionName : "") + " (" + code + ")";
        ApplicationInfo ai = pi.applicationInfo;
        if (ai != null) {
            ai.sourceDir = path;
            ai.publicSourceDir = path;
            try { it.label = ai.loadLabel(pm).toString(); } catch (Exception ignored) {}
            try { it.icon = ai.loadIcon(pm); } catch (Exception ignored) {}
        }
        if (it.label == null || it.label.isEmpty()) it.label = it.pkg;
    }

    private static boolean probe(String path) {
        try (ZipFile z = new ZipFile(path)) { return z.size() > 0; } catch (Exception e) { return false; }
    }

    private void copy(Item it, long size) throws IOException {
        File f = new File(cache, it.n + "." + (ext(it.fileName).isEmpty() ? "bin" : ext(it.fileName)));
        try (InputStream in = getContentResolver().openInputStream(it.uri); OutputStream out = new FileOutputStream(f)) {
            if (in == null) throw new IOException(L.t("Файл не открылся"));
            pipe(in, out);
        } catch (SecurityException | IllegalArgumentException e) {
            throw new IOException(L.t("Файл не открылся"));
        }
        it.copy = f;
        it.path = f.getPath();
        it.size = f.length();
    }

    private static String text(ZipFile z, ZipEntry e) throws IOException {
        try (InputStream in = z.getInputStream(e)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            pipe(in, b);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void pipe(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
    }

    private static String ext(String name) {
        int d = name.lastIndexOf('.');
        return d < 0 ? "" : name.substring(d + 1).toLowerCase(Locale.ROOT);
    }

    private static String base(String entry) {
        int s = entry.lastIndexOf('/');
        return s < 0 ? entry : entry.substring(s + 1);
    }

    // ------------------------------------------------------------ installing on the TV

    private void startInstall() {
        if (host == null) return;
        auto = true;
        cancelled = false;
        note.setVisibility(View.GONE);
        for (Item it : items) if (it.state == Item.READY) { it.show(L.t("В очереди"), ui.fgA(0.55f)); queue(it); }
        refresh();
    }

    private void queue(Item it) {
        it.state = Item.QUEUED;
        final boolean d = downgrade.isChecked(), g = grant.isChecked();
        work.execute(() -> {
            if (cancelled) { h.post(() -> { it.state = Item.READY; it.show(it.summary(), ui.fgA(0.55f)); refresh(); }); return; }
            current = it;
            h.post(this::refresh);
            String result = null;
            boolean ok = false;
            try {
                install(it, d, g);
                ok = true;
            } catch (Exception e) {
                result = cancelled ? L.t("Отменено") : e instanceof PmFailure ? e.getMessage() : why(e);
                if (!cancelled && !(e instanceof PmFailure)) dropLink();
            } finally {
                current = null;
            }
            final boolean fine = ok;
            final String r = result;
            h.post(() -> {
                it.state = fine ? Item.DONE : Item.FAILED;
                it.bar.setVisibility(View.GONE);
                if (fine) it.show(L.t("Установлено"), ui.green); else it.show(r, ui.red);
                it.release();
                if (cancelled) { auto = false; for (Item x : items) if (x.state == Item.QUEUED) { x.state = Item.READY; x.show(x.summary(), ui.fgA(0.55f)); } }
                refresh();
            });
        });
    }

    private void cancel() {
        cancelled = true;
        auto = false;
        dropLink();                                  // a push or pm in flight stops with the connection
        refresh();
    }

    private void dropLink() {
        AdbLink l = link;
        link = null;
        if (l != null) l.close();
    }

    private AdbLink link() throws Exception {
        AdbLink l = link;
        if (l != null && l.isOpen()) return l;
        l = AdbLink.open(adb, host, port);
        link = l;
        return l;
    }

    /** A readable reason from `pm`, already in the user's language. */
    private static final class PmFailure extends IOException { PmFailure(String m) { super(m); } }

    private void install(Item it, boolean downgrade, boolean grant) throws Exception {
        h.post(() -> { it.show(L.t("Подключаюсь к ТВ…"), ui.fgA(0.55f)); it.bar.setVisibility(View.VISIBLE); it.bar.setIndeterminate(true); });
        AdbLink l = link();
        String flags = "-r -t" + (downgrade ? " -d" : "") + (grant ? " -g" : "");
        List<Part> apks = it.apks;
        if (it.bundle) apks = forTv(apks, l.shell("getprop ro.product.cpu.abilist", 5000));
        long total = 0;
        for (Part p : apks) total += p.size;
        for (Part p : it.obbs) total += Math.max(0, p.size);
        Meter m = new Meter(it, total);
        if (!it.bundle) {
            try (InputStream in = new FileInputStream(it.path)) { l.push(in, TMP, 0100644, m); }
            m.done();
            h.post(() -> { it.bar.setIndeterminate(true); it.show(L.t("Устанавливаю…"), ui.fgA(0.55f)); });
            String out = l.shell("pm install " + flags + " " + TMP + "; rm -f " + TMP, 5000);
            check(out);
        } else {
            long apkTotal = 0;
            for (Part p : apks) apkTotal += p.size;
            String out = l.shell("pm install-create " + flags + " -S " + apkTotal, 5000);
            Matcher sm = Pattern.compile("\\[(\\d+)]").matcher(out);
            if (!sm.find()) { check(out); throw new PmFailure(reason(out)); }
            String sid = sm.group(1);
            boolean committed = false;
            try (ZipFile z = new ZipFile(it.path)) {
                int k = 0;
                for (Part p : apks) {
                    try (InputStream in = z.getInputStream(z.getEntry(p.entry))) { l.push(in, TMP, 0100644, m); }
                    m.base += p.size;
                    String w = l.shell("pm install-write -S " + p.size + " " + sid + " " + (k++) + ".apk " + TMP + "; rm -f " + TMP, 5000);
                    if (!w.contains("Success")) check(w);
                }
                m.done();
                h.post(() -> { it.bar.setIndeterminate(true); it.show(L.t("Устанавливаю…"), ui.fgA(0.55f)); });
                committed = true;
                check(l.shell("pm install-commit " + sid, 5000));
            } finally {
                if (!committed) try { l.shell("pm install-abandon " + sid, 5000); } catch (Exception ignored) {}
            }
            if (!it.obbs.isEmpty() && it.obbPkg != null) {
                h.post(() -> it.show(L.t("Копирую OBB…"), ui.fgA(0.55f)));
                try (ZipFile z = new ZipFile(it.path)) {
                    for (Part p : it.obbs) {
                        String rel = p.file;                                // "<pkg>/main.1.<pkg>.obb" or just the file
                        if (!rel.contains("/")) rel = it.obbPkg + "/" + rel;
                        try (InputStream in = z.getInputStream(z.getEntry(p.entry))) {
                            l.push(in, "/sdcard/Android/obb/" + rel, 0100644, m);
                        }
                        m.base += Math.max(0, p.size);
                    }
                }
            }
        }
    }

    /** ABI splits the TV's CPU can't run are left out (when one that fits is there). */
    private static List<Part> forTv(List<Part> apks, String abilist) {
        List<String> tv = new ArrayList<>();
        for (String a : abilist.trim().split(",")) if (!a.trim().isEmpty()) tv.add(a.trim().toLowerCase(Locale.ROOT).replace('-', '_'));
        if (tv.isEmpty()) return apks;
        List<Part> out = new ArrayList<>();
        boolean anyAbi = false, fitting = false;
        for (Part p : apks) {
            String abi = abiOf(p.file);
            if (abi == null) { out.add(p); continue; }
            anyAbi = true;
            if (tv.contains(abi)) { out.add(p); fitting = true; }
        }
        return anyAbi && !fitting ? apks : out;
    }

    private static String abiOf(String file) {
        String n = file.toLowerCase(Locale.ROOT).replace('-', '_');
        if (n.endsWith(".apk")) n = n.substring(0, n.length() - 4);
        for (String a : ABIS) if (n.endsWith("." + a) || n.endsWith("_" + a) || n.equals(a)) return a;
        return null;
    }

    /** "Success" → fine; anything else → a short reason. */
    private static void check(String out) throws PmFailure {
        if (out != null && out.contains("Success") && !out.contains("Failure")) return;
        throw new PmFailure(reason(out));
    }

    static String reason(String out) {
        if (out == null) out = "";
        Matcher m = Pattern.compile("(INSTALL_[A-Z_]+)").matcher(out);
        String code = m.find() ? m.group(1) : "";
        switch (code) {
            case "INSTALL_FAILED_UPDATE_INCOMPATIBLE":
            case "INSTALL_FAILED_SHARED_USER_INCOMPATIBLE": return L.t("Другая подпись — удалите старую версию");
            case "INSTALL_FAILED_VERSION_DOWNGRADE": return L.t("На ТВ версия новее — разрешите откат");
            case "INSTALL_FAILED_OLDER_SDK": return L.t("Нужен более новый Android");
            case "INSTALL_FAILED_DEPRECATED_SDK_VERSION": return L.t("Слишком старое для этого Android");
            case "INSTALL_FAILED_NO_MATCHING_ABIS":
            case "INSTALL_FAILED_CPU_ABI_INCOMPATIBLE": return L.t("Не для процессора этого ТВ");
            case "INSTALL_FAILED_INSUFFICIENT_STORAGE":
            case "INSTALL_FAILED_MEDIA_UNAVAILABLE": return L.t("Мало места на ТВ");
            case "INSTALL_FAILED_MISSING_SPLIT": return L.t("Не хватает частей приложения");
            case "INSTALL_FAILED_DUPLICATE_PERMISSION":
            case "INSTALL_FAILED_CONFLICTING_PROVIDER":
            case "INSTALL_FAILED_DUPLICATE_PACKAGE":
            case "INSTALL_FAILED_ALREADY_EXISTS": return L.t("Конфликт с другим приложением");
            case "INSTALL_FAILED_MISSING_SHARED_LIBRARY": return L.t("Нет нужной библиотеки на ТВ");
            case "INSTALL_FAILED_USER_RESTRICTED":
            case "INSTALL_FAILED_VERIFICATION_FAILURE":
            case "INSTALL_FAILED_VERIFICATION_TIMEOUT": return L.t("ТВ запретил установку");
            case "INSTALL_FAILED_ABORTED": return L.t("Установка прервана");
            default:
                if (code.startsWith("INSTALL_PARSE_FAILED") || code.equals("INSTALL_FAILED_INVALID_APK")) return L.t("Файл повреждён");
        }
        if (!code.isEmpty()) return code;
        if (out.contains("Failed to parse")) return L.t("Файл повреждён");
        for (String line : out.split("\n")) {                              // "Error: …" or an exception's message
            String s = line.trim();
            if (s.startsWith("Error:") || s.startsWith("Failure")) return s;
            int e = s.indexOf("Exception: ");
            if (e >= 0) return s.substring(e + 11);
        }
        String s = out.trim();
        return s.isEmpty() ? L.t("Связь прервалась") : s.length() > 160 ? s.substring(0, 160) : s;
    }

    /** Why the connection failed, in a few words. */
    private static String why(Exception e) {
        String st = Adb.lastState;
        if ("unauthorized".equals(st) || "asking".equals(st)) return L.t("Подтвердите на ТВ «Разрешить отладку» и повторите");
        if ("closed".equals(st)) return L.t("Нужен ADB: «Отладка по сети» на ТВ");
        if ("unpaired".equals(st) && e.getMessage() != null) return e.getMessage();
        if (e instanceof java.io.InterruptedIOException) return L.t("Отменено");
        if (e instanceof IOException && !(e instanceof java.io.FileNotFoundException)) {
            String m = e.getMessage();
            if (m == null || m.startsWith("ADB") || m.contains("closed") || m.contains("timed out") || m.contains("stream")) return L.t("Связь прервалась");
            return m;
        }
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    /** Progress: MB sent and the speed, a few times a second. */
    private final class Meter implements AdbLink.PushProgress {
        final Item it;
        final long total;
        long base;                                   // bytes of the parts already sent
        private final long start = SystemClock.elapsedRealtime();
        private long lastUi;

        Meter(Item it, long total) { this.it = it; this.total = Math.max(1, total); }

        @Override public void sent(long bytes) throws IOException {
            if (cancelled) throw new java.io.InterruptedIOException();
            long now = SystemClock.elapsedRealtime();
            if (now - lastUi < 250) return;
            lastUi = now;
            long done = base + bytes;
            double secs = Math.max(0.001, (now - start) / 1000.0);
            final String s = L.f("%s из %s МБ · %s МБ/с", mb(done), mb(total), String.format(Locale.ROOT, "%.1f", done / secs / 1048576.0));
            final int pr = (int) Math.min(1000, done * 1000 / total);
            h.post(() -> {
                it.bar.setIndeterminate(false);
                it.bar.setProgress(pr);
                it.show(s, ui.fgA(0.55f));
            });
        }

        void done() { lastUi = 0; }
    }

    private static String mb(long b) { return String.format(Locale.ROOT, "%.1f", b / 1048576.0); }

    private void say(String s) {
        note.setText(s);
        note.setVisibility(View.VISIBLE);
    }

    private static void wipe(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) { if (f.isDirectory()) wipe(f); f.delete(); }
    }

    // ------------------------------------------------------------ one file in the queue

    private static final class Part {
        final String entry;                          // zip entry, null for a plain APK
        final long size;
        final String file;                           // its file name (for OBB: the path under Android/obb/)
        Part(String entry, long size, String file) { this.entry = entry; this.size = size; this.file = file; }
    }

    private final class Item {
        static final int READING = 0, READY = 1, QUEUED = 2, DONE = 3, FAILED = 4;
        final Uri uri;
        final int n;
        volatile int state = READING;
        String fileName, path, pkg, obbPkg, label, version, error;
        long size;
        boolean bundle;
        Drawable icon;
        ParcelFileDescriptor pfd;
        File copy, baseCopy;
        final List<Part> apks = new ArrayList<>(), obbs = new ArrayList<>();

        final LinearLayout view;
        final ImageView iconView;
        final TextView title, sub, status;
        final ProgressBar bar;

        Item(Uri uri, int n) {
            this.uri = uri;
            this.n = n;
            view = ui.card();
            view.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
            LinearLayout top = ui.row();
            iconView = new ImageView(InstallActivity.this);
            iconView.setImageDrawable(new Ui.Glyph("tv_plus", ui.onSurfVar, 1.6f));
            LinearLayout.LayoutParams ip = Ui.lp(ui.dp(44), ui.dp(44));
            ip.rightMargin = ui.dp(12);
            top.addView(iconView, ip);
            LinearLayout texts = ui.col();
            title = ui.text("…", 16, ui.fg, true);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            sub = ui.text("", 13, ui.fgA(0.5f), false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            sub.setPadding(0, ui.dp(4), 0, 0);
            texts.addView(title);
            texts.addView(sub);
            top.addView(texts, Ui.lpW(1));
            view.addView(top);
            bar = new ProgressBar(InstallActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgressTintList(ColorStateList.valueOf(ui.accent));
            bar.setIndeterminateTintList(ColorStateList.valueOf(ui.accent));
            bar.setVisibility(View.GONE);
            view.addView(bar, ui.margins(Ui.lp(-1, ui.dp(6)), 0, 10, 0, 0));
            status = ui.text("", 14, ui.fgA(0.55f), false);
            status.setPadding(0, ui.dp(8), 0, 0);
            view.addView(status);
        }

        void showInfo() {
            title.setText(label != null ? label : fileName != null ? fileName : "?");
            String s = version != null ? version : fileName;
            sub.setText(s == null ? "" : s);
            if (icon != null) iconView.setImageDrawable(icon);
        }

        String summary() {
            String parts = bundle ? L.f("частей: %d", apks.size()) + (obbs.isEmpty() ? "" : " + OBB") + " · " : "";
            return parts + mb(size) + " " + L.t("МБ");
        }

        void show(String s, int color) {
            status.setText(s == null ? "" : s);
            status.setTextColor(color);
        }

        void release() {
            if (pfd != null) try { pfd.close(); } catch (IOException ignored) {}
            pfd = null;
            if (copy != null) copy.delete();
            if (baseCopy != null) baseCopy.delete();
        }
    }
}
