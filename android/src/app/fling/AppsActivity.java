// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** The TV's apps over ADB: every installed package with its name, icon, version, size and dates
 *  (read on the TV by the helper's "list", see tvtool/Icons.java), and what can be done to each:
 *  open, stop, clear data, disable / enable, uninstall (system apps: for the user only, and
 *  restorable), runtime permissions, and the APK files pulled to the phone's Downloads. */
public class AppsActivity extends Activity {
    private static final Pattern PKG = Pattern.compile("[A-Za-z][\\w]*(\\.[\\w]+)+");
    private static final Pattern PERM = Pattern.compile("[A-Za-z][\\w.]*");
    private static final Pattern COMP = Pattern.compile("[\\w.]+/[\\w.$]+");
    /** Without these ADB itself or the TV stops working: never cleared, disabled or removed here. */
    private static final Set<String> VITAL = new HashSet<>(java.util.Arrays.asList("android", "com.android.shell", "com.android.systemui",
            "com.android.providers.settings", "com.android.packageinstaller", "com.google.android.packageinstaller"));

    static final class App {
        String pkg, label, ver, launch;
        long code, first, last, size;
        boolean system, updated, disabled, removed;
        int apks;
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tv-apps");
        t.setDaemon(true);
        return t;
    });
    private Ui ui;
    private Adb adb;
    private String host;
    private int port;

    private final List<App> all = new ArrayList<>();
    private final List<App> shown = new ArrayList<>();
    private final Set<String> picked = new LinkedHashSet<>();
    private int filter, sort;
    private String query = "";
    private boolean iconsRunning;

    private TextView status;
    private ListView list;
    private Adapter adapter;
    private LinearLayout pickBar;
    private TextView pickCount;
    private final List<TextView> filterChips = new ArrayList<>(), sortChips = new ArrayList<>();

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(base); Ui.applyNight(this, base); }

    @Override protected void onCreate(Bundle b) {
        L.init(this);
        Ui.applyAccent(this);
        super.onCreate(b);
        ui = new Ui(this);
        adb = new Adb(this);
        host = getIntent().getStringExtra("host");
        port = getIntent().getIntExtra("port", 5555);
        build();
        load();
    }

    @Override protected void onDestroy() { io.shutdownNow(); super.onDestroy(); }

    @Override public void onBackPressed() {
        if (!picked.isEmpty()) { picked.clear(); refreshPicks(); return; }
        super.onBackPressed();
    }

    // ================================================================ look

    /** A background that lights up in the accent while pressed (and ripples). */
    private Drawable press(int base, float r) {
        StateListDrawable s = new StateListDrawable();
        int on = (base >>> 24) == 0 ? ui.accA(ui.dark ? 0.3f : 0.2f) : Ui.blend(base, ui.accent, ui.dark ? 0.38f : 0.26f);
        s.addState(new int[]{android.R.attr.state_pressed}, ui.round(on, r));
        s.addState(new int[]{}, ui.round(base, r));
        s.setExitFadeDuration(160);
        return new RippleDrawable(ColorStateList.valueOf(ui.accA(0.22f)), s, ui.round(0xFFFFFFFF, r));
    }

    private Drawable pressOval(int base) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, ui.oval(Ui.blend(base, ui.accent, ui.dark ? 0.38f : 0.26f)));
        s.addState(new int[]{}, ui.oval(base));
        s.setExitFadeDuration(160);
        return new RippleDrawable(ColorStateList.valueOf(ui.accA(0.22f)), s, ui.oval(0xFFFFFFFF));
    }

    private TextView button(String label, int textColor, int base, View.OnClickListener on) {
        TextView t = ui.text(label, 14, textColor, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMinHeight(ui.dp(44));
        t.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        t.setBackground(press(base, 14));
        t.setOnClickListener(on);
        return t;
    }

    private TextView chip(String label, View.OnClickListener on) {
        TextView t = ui.text(label, 13, ui.onTonal, false);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
        t.setOnClickListener(on);
        return t;
    }

    private void styleChip(TextView t, boolean on) {
        t.setBackground(press(on ? ui.primC : ui.tonal, 10));
        t.setTextColor(on ? ui.onPrimC : ui.onTonal);
        t.setTypeface(Typeface.create(on ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    }

    private void build() {
        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(ui.page));
        w.setStatusBarColor(0);
        w.setNavigationBarColor(0);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            w.getDecorView();
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(ui.dark ? 0 : light, light);
            }
        } else {
            int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!ui.dark) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            w.getDecorView().setSystemUiVisibility(f);
        }
        FrameLayout outer = new FrameLayout(this);
        outer.setBackgroundColor(ui.page);
        LinearLayout root = ui.col();
        root.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), 0);
        outer.addView(root, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {   // tablets: a centred column
            int max = ui.dp(560);
            if (r - l > max && v.getLayoutParams().width != max) { v.getLayoutParams().width = max; v.requestLayout(); }
        });
        setContentView(outer);
        outer.setOnApplyWindowInsetsListener((v, ins) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(ins.getSystemWindowInsetLeft(), ins.getSystemWindowInsetTop(), ins.getSystemWindowInsetRight(), ins.getSystemWindowInsetBottom());
            }
            return Build.VERSION.SDK_INT >= 30 ? WindowInsets.CONSUMED : ins.consumeSystemWindowInsets();
        });

        // header: back, title, refresh
        LinearLayout header = ui.row();
        header.setPadding(0, ui.dp(6), 0, ui.dp(12));
        View back = ui.key("left", null, 36, false, v -> finish());
        back.setBackground(pressOval(ui.tonal));
        back.setContentDescription(L.t("Назад"));
        header.addView(back);
        TextView title = ui.text(L.t("Приложения ТВ"), 24, ui.fg, true);
        title.setPadding(ui.dp(10), 0, ui.dp(8), 0);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, Ui.lpW(1));
        View refresh = ui.key("refresh", null, 36, false, v -> load());
        refresh.setBackground(pressOval(ui.tonal));
        refresh.setContentDescription(L.t("Обновить"));
        header.addView(refresh);
        root.addView(header);

        // another screen installs APKs; started by name, it may not be in this build
        TextView install = button(L.t("Установить APK"), ui.onPrimC, ui.primC, v -> {
            try {
                startActivity(Guard.ours(new Intent().setClassName(this, "app.fling.InstallActivity").putExtra("host", host).putExtra("port", port)));
            } catch (Exception e) { toast(L.t("Недоступно в этой версии")); }
        });
        TextView tidy = button(L.t("Оптимизация ТВ"), ui.onTonal, ui.tonal, v ->
                startActivity(new Intent(this, CleanupActivity.class).putExtra("host", host).putExtra("port", port)));
        LinearLayout tools = ui.row();
        tools.addView(install, ui.margins(Ui.lpW(1), 0, 0, 8, 0));
        tools.addView(tidy, Ui.lpW(1));
        root.addView(tools, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));

        EditText search = ui.field(L.t("Поиск"), false);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { query = s.toString().trim().toLowerCase(Locale.ROOT); apply(); }
        });
        root.addView(search, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));

        // filters and sorting: one scrollable row of chips each
        String[] filters = {L.t("Пользовательские"), L.t("Системные"), L.t("Отключённые")};
        root.addView(chipRow(filters, filterChips, i -> { filter = i; apply(); }, filter), ui.margins(Ui.lp(-1, -2), 0, 0, 0, 8));
        String[] sorts = {L.t("Имя"), L.t("Дата"), L.t("Размер")};
        root.addView(chipRow(sorts, sortChips, i -> { sort = i; apply(); }, sort), ui.margins(Ui.lp(-1, -2), 0, 0, 0, 8));

        status = ui.text("", 13, ui.fgA(0.55f), false);
        status.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(6));
        root.addView(status);

        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(0));
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, ui.dp(16));
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            App a = shown.get(pos);
            if (!picked.isEmpty()) toggle(a);
            else sheet(a);
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> { toggle(shown.get(pos)); return true; });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        // several apps at once (long press picks): the actions for all of them
        pickBar = ui.col();
        pickBar.setBackground(ui.round(ui.card, 18));
        pickBar.setElevation(ui.dp(4));
        pickBar.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10));
        LinearLayout top = ui.row();
        pickCount = ui.text("", 15, ui.fg, true);
        pickCount.setPadding(ui.dp(4), 0, 0, 0);
        top.addView(pickCount, Ui.lpW(1));
        TextView allBtn = button(L.t("Все"), ui.onTonal, ui.tonal, v -> { for (App a : shown) picked.add(a.pkg); refreshPicks(); });
        top.addView(allBtn, ui.margins(Ui.lp(-2, -2), 0, 0, 6, 0));
        TextView none = button("✕", ui.onTonal, ui.tonal, v -> { picked.clear(); refreshPicks(); });
        none.setContentDescription(L.t("Отмена"));
        top.addView(none);
        pickBar.addView(top, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 8));
        LinearLayout acts = ui.row();
        acts.addView(button(L.t("Остановить"), ui.onTonal, ui.tonal, v -> bulk(0)), ui.margins(Ui.lpW(1), 0, 0, 4, 0));
        acts.addView(button(L.t("Очистить"), ui.onTonal, ui.tonal, v -> bulk(1)), ui.margins(Ui.lpW(1), 2, 0, 2, 0));
        acts.addView(button(L.t("Отключить"), ui.onTonal, ui.tonal, v -> bulk(2)), ui.margins(Ui.lpW(1), 2, 0, 2, 0));
        acts.addView(button(L.t("Удалить"), ui.red, ui.tonal, v -> bulk(3)), ui.margins(Ui.lpW(1), 4, 0, 0, 0));
        pickBar.addView(acts);
        pickBar.setVisibility(View.GONE);
        root.addView(pickBar, ui.margins(Ui.lp(-1, -2), 0, 4, 0, 10));
    }

    private View chipRow(String[] items, List<TextView> into, java.util.function.IntConsumer on, int selected) {
        HorizontalScrollView sc = new HorizontalScrollView(this);
        sc.setHorizontalScrollBarEnabled(false);
        LinearLayout r = ui.row();
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView t = chip(items[i], v -> {
                for (int j = 0; j < into.size(); j++) styleChip(into.get(j), j == idx);
                on.accept(idx);
            });
            styleChip(t, i == selected);
            into.add(t);
            r.addView(t, ui.margins(Ui.lp(-2, -2), 0, 0, 6, 0));
        }
        sc.addView(r);
        return sc;
    }

    // ================================================================ the list

    /** The last list read from this TV: shown at once next time while the TV makes a fresh one
     *  (the TV takes 2–4 s for it). */
    private File cached() { return new File(getCacheDir(), "tv-apps-" + host.replaceAll("[^\\w.-]", "_") + ".txt"); }

    private void load() {
        if (host == null) { status.setText(L.t("Устройство не выбрано")); return; }
        status.setText(L.t("Загружаю список…"));
        final boolean first = all.isEmpty();
        io.execute(() -> {
            if (first) {
                try {
                    List<App> old = parseAll(new String(java.nio.file.Files.readAllBytes(cached().toPath()), java.nio.charset.StandardCharsets.UTF_8));
                    if (!old.isEmpty()) h.post(() -> { if (all.isEmpty() && !isDestroyed()) show(old, true); });
                } catch (Exception ignored) {}                           // none yet
            }
            List<App> got = new ArrayList<>();
            String err = null, raw = null;
            for (int attempt = 0; attempt < 3 && got.isEmpty(); attempt++) {   // the first link after a wake can fail
                err = null;
                try {
                    if (attempt > 0) Thread.sleep(700L * attempt);
                    raw = TvIcons.list(this, adb, host);
                    got.addAll(parseAll(raw));
                } catch (Exception e) { err = e.getMessage(); }
            }
            if (!got.isEmpty()) {
                try (FileOutputStream o = new FileOutputStream(cached())) { o.write(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
                catch (Exception ignored) {}
            }
            final String why = err;
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (why != null && got.isEmpty()) { status.setText(L.t("ТВ не ответил: ") + why); return; }
                show(got, false);
            });
        });
    }

    private static List<App> parseAll(String raw) {
        List<App> out = new ArrayList<>();
        for (String line : raw.split("\n")) {
            App a = parse(line);
            if (a != null) out.add(a);
        }
        return out;
    }

    /** old: the list kept from last time (the fresh one replaces it in a moment). */
    private void show(List<App> got, boolean old) {
        all.clear();
        all.addAll(got);
        Set<String> have = new HashSet<>();
        for (App a : all) have.add(a.pkg);
        if (!old) picked.retainAll(have);
        apply();
        refreshPicks();
        if (old) status.setText(L.t("Загружаю список…"));
        else icons();
    }

    private static App parse(String line) {
        String[] f = line.trim().split("\t", -1);
        if (f.length < 10 || !PKG.matcher(f[0]).matches()) return null;
        App a = new App();
        a.pkg = f[0];
        a.label = f[1].trim().isEmpty() ? f[0] : f[1].trim();
        a.ver = f[2];
        a.code = num(f[3]);
        a.system = f[4].contains("s");
        a.updated = f[4].contains("u");
        a.disabled = f[4].contains("d");
        a.removed = f[4].contains("r");
        a.first = num(f[5]);
        a.last = num(f[6]);
        a.size = f[7].isEmpty() ? -1 : num(f[7]);
        a.launch = COMP.matcher(f[8]).matches() ? f[8] : null;
        a.apks = (int) Math.max(1, num(f[9]));
        return a;
    }

    private static long num(String s) { try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0; } }

    /** Filter, search and sort the list as chosen. */
    private void apply() {
        shown.clear();
        for (App a : all) {
            boolean off = a.disabled || a.removed;
            if (filter == 0 && a.system) continue;
            if (filter == 1 && !a.system) continue;
            if (filter == 2 && !off) continue;
            if (!query.isEmpty() && !a.label.toLowerCase(Locale.ROOT).contains(query) && !a.pkg.toLowerCase(Locale.ROOT).contains(query)) continue;
            shown.add(a);
        }
        Comparator<App> byName = (x, y) -> x.label.compareToIgnoreCase(y.label);
        if (sort == 1) Collections.sort(shown, (x, y) -> { int c = Long.compare(y.last, x.last); return c != 0 ? c : byName.compare(x, y); });
        else if (sort == 2) Collections.sort(shown, (x, y) -> { int c = Long.compare(y.size, x.size); return c != 0 ? c : byName.compare(x, y); });
        else Collections.sort(shown, byName);
        adapter.notifyDataSetChanged();
        status.setText(all.isEmpty() ? "" : shown.isEmpty() ? L.t("Нет приложений") : L.f("Приложений: %d", shown.size()));
    }

    /** Icons the phone hasn't kept yet, read from the TV a few at a time (kept for next time). */
    private void icons() {
        if (iconsRunning) return;
        List<String> want = new ArrayList<>();
        for (App a : all) if (!a.removed) want.add(a.pkg);
        final List<String> miss = TvIcons.missing(this, want);
        if (miss.isEmpty()) return;
        iconsRunning = true;
        Thread t = new Thread(() -> {
            try {
                for (int i = 0; i < miss.size(); i += 24) {
                    if (isDestroyed()) break;
                    TvIcons.fetch(this, adb, host, miss.subList(i, Math.min(miss.size(), i + 24)));
                    h.post(() -> adapter.notifyDataSetChanged());
                }
            } catch (Exception e) {
                Diag.log("apps", "icons: " + e.getMessage());
            } finally { h.post(() -> iconsRunning = false); }
        }, "tv-apps-icons");
        t.setDaemon(true);
        t.start();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int pos, View v, ViewGroup parent) {
            Holder hd = v != null ? (Holder) v.getTag() : null;
            if (hd == null) { hd = new Holder(); v = hd.root; }
            hd.bind(shown.get(pos));
            return v;
        }
    }

    private final class Holder {
        final LinearLayout root = ui.row();
        final ImageView icon = new ImageView(AppsActivity.this);
        final TextView name = ui.text("", 15, ui.fg, true), sub = ui.text("", 12, ui.fgA(0.55f), false), tag = ui.text("", 11, ui.fgA(0.6f), true);
        final View check = new View(AppsActivity.this);

        Holder() {
            root.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
            root.setMinimumHeight(ui.dp(60));
            root.setBackground(press(0, 14));
            root.setTag(this);
            root.setLayoutParams(new ListView.LayoutParams(-1, -2));
            root.addView(check, ui.margins(Ui.lp(ui.dp(20), ui.dp(20)), 0, 0, 10, 0));
            root.addView(icon, ui.margins(Ui.lp(ui.dp(40), ui.dp(40)), 0, 0, 12, 0));
            LinearLayout c = ui.col();
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(name);
            c.addView(sub, ui.margins(Ui.lp(-1, -2), 0, 4, 0, 0));
            root.addView(c, Ui.lpW(1));
            tag.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
            root.addView(tag, ui.margins(Ui.lp(-2, -2), 8, 0, 0, 0));
        }

        void bind(App a) {
            Bitmap b = TvIcons.icon(AppsActivity.this, a.pkg);
            if (b != null) icon.setImageBitmap(b);
            else icon.setImageDrawable(ui.round(ui.surfVar, 10));
            icon.setAlpha(a.disabled || a.removed ? 0.45f : 1f);
            name.setText(a.label);
            sub.setText(subtitle(a));
            String t = tagOf(a);
            tag.setText(t);
            tag.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE);
            tag.setBackground(ui.round(a.removed || a.disabled ? Ui.alpha(ui.orange, 0.18f) : ui.surfVar, 8));
            tag.setTextColor(a.removed || a.disabled ? ui.orange : ui.onSurfVar);
            boolean picking = !picked.isEmpty();
            check.setVisibility(picking ? View.VISIBLE : View.GONE);
            if (picking) {
                boolean on = picked.contains(a.pkg);
                GradientDrawable g = ui.oval(on ? ui.accent : 0);
                if (!on) g.setStroke(ui.dp(2), ui.fgA(0.35f));
                check.setBackground(g);
            }
        }
    }

    private String tagOf(App a) {
        if (a.removed) return L.t("Удалено");
        if (a.disabled) return L.t("Отключено");
        return filter != 1 && a.system ? L.t("Системное") : "";
    }

    private String subtitle(App a) {
        StringBuilder s = new StringBuilder();
        if (!a.ver.isEmpty()) s.append(a.ver);
        if (a.size > 0) { if (s.length() > 0) s.append(" · "); s.append(size(a.size)); }
        String d = date(a.last);
        if (!d.isEmpty()) { if (s.length() > 0) s.append(" · "); s.append(d); }
        return s.length() > 0 ? s.toString() : a.pkg;
    }

    private static String size(long b) {
        if (b < 1 << 20) return Math.max(1, b >> 10) + " " + L.t("КБ");
        if (b < 1L << 30) return (b >> 20) + " " + L.t("МБ");
        String g = String.format(Locale.ROOT, "%.1f", b / (double) (1L << 30));
        if (!L.english()) g = g.replace('.', ',');
        return g + " " + L.t("ГБ");
    }

    /** A real date only: the system image's own apps all say 2009. */
    private static String date(long ms) {
        if (ms < 1262304000000L) return "";
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT).format(new java.util.Date(ms));
    }

    private void toggle(App a) {
        if (!picked.remove(a.pkg)) picked.add(a.pkg);
        refreshPicks();
    }

    private Object backCb;                                        // Android 13+: Back while apps are picked

    /** Back clears the picks first. Since Android 16 a back gesture no longer calls onBackPressed,
     *  so the same is registered with the system while something is picked. */
    private void backClearsPicks(boolean on) {
        if (android.os.Build.VERSION.SDK_INT < 33 || on == (backCb != null)) return;
        android.window.OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        if (on) {
            android.window.OnBackInvokedCallback cb = () -> { picked.clear(); refreshPicks(); };
            backCb = cb;
            d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        } else {
            d.unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) backCb);
            backCb = null;
        }
    }

    private void refreshPicks() {
        backClearsPicks(!picked.isEmpty());
        pickBar.setVisibility(picked.isEmpty() ? View.GONE : View.VISIBLE);
        pickCount.setText(L.f("Выбрано: %d", picked.size()));
        adapter.notifyDataSetChanged();
    }

    private App find(String pkg) {
        for (App a : all) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    // ================================================================ one app

    /** A sheet from the bottom: the app's details and what can be done to it. */
    private void sheet(App a) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = ui.col();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.card);
        float r = ui.dp(28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        if (ui.card == ui.page) bg.setStroke(Math.max(1, ui.dp(1)), ui.fgA(0.16f));
        box.setBackground(bg);
        box.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(16));

        LinearLayout head = ui.row();
        ImageView ic = new ImageView(this);
        Bitmap b = TvIcons.icon(this, a.pkg);
        if (b != null) ic.setImageBitmap(b); else ic.setImageDrawable(ui.round(ui.surfVar, 12));
        head.addView(ic, ui.margins(Ui.lp(ui.dp(48), ui.dp(48)), 0, 0, 14, 0));
        LinearLayout names = ui.col();
        TextView nm = ui.text(a.label, 19, ui.fg, true);
        names.addView(nm);
        TextView pk = ui.text(a.pkg, 12, ui.fgA(0.5f), false);
        pk.setTextIsSelectable(true);
        names.addView(pk, ui.margins(Ui.lp(-1, -2), 0, 4, 0, 0));
        head.addView(names, Ui.lpW(1));
        box.addView(head);

        LinearLayout info = ui.col();
        addInfo(info, L.t("Версия"), a.ver.isEmpty() ? String.valueOf(a.code) : a.ver + " (" + a.code + ")");
        if (a.size > 0) addInfo(info, L.t("Размер"), size(a.size));
        if (!date(a.first).isEmpty()) addInfo(info, L.t("Установлено"), date(a.first));
        if (!date(a.last).isEmpty() && a.last != a.first) addInfo(info, L.t("Обновлено"), date(a.last));
        String state = a.removed ? L.t("Удалено") : a.disabled ? L.t("Отключено") : "";
        String kind = a.system ? L.t("Системное") : L.t("Пользовательское");
        addInfo(info, L.t("Тип"), state.isEmpty() ? kind : kind + " · " + state);
        box.addView(info, ui.margins(Ui.lp(-1, -2), 0, 12, 0, 8));

        boolean vital = VITAL.contains(a.pkg);
        List<TextView> btns = new ArrayList<>();
        if (a.removed) {
            btns.add(button(L.t("Вернуть"), ui.onPrimC, ui.primC, v -> { d.dismiss(); run(a, L.t("Вернуть"), "cmd package install-existing " + a.pkg); }));
        } else {
            if (a.launch != null && !a.disabled)
                btns.add(button(L.t("Открыть"), ui.onPrimC, ui.primC, v -> { d.dismiss(); run(a, L.t("Открыть"), "am start -n " + a.launch); }));
            btns.add(button(L.t("Остановить"), ui.onTonal, ui.tonal, v -> { d.dismiss(); run(a, L.t("Остановить"), "am force-stop " + a.pkg); }));
            btns.add(button(L.t("Разрешения"), ui.onTonal, ui.tonal, v -> { d.dismiss(); permissions(a); }));
            btns.add(button(L.t("Скачать APK"), ui.onTonal, ui.tonal, v -> { d.dismiss(); download(a); }));
            if (!vital) {
                btns.add(button(L.t("Очистить данные"), ui.onTonal, ui.tonal, v -> {
                    d.dismiss();
                    confirm(L.f("Очистить данные «%s»?", a.label), L.t("Настройки и файлы приложения удалятся."), L.t("Очистить"),
                            () -> run(a, L.t("Очистить данные"), "pm clear " + a.pkg));
                }));
                if (a.disabled) btns.add(button(L.t("Включить"), ui.onTonal, ui.tonal, v -> { d.dismiss(); run(a, L.t("Включить"), "pm enable " + a.pkg); }));
                else btns.add(button(L.t("Отключить"), ui.onTonal, ui.tonal, v -> {
                    d.dismiss();
                    confirm(L.f("Отключить «%s»?", a.label), L.t("Приложение скроется с ТВ, пока его не включат."), L.t("Отключить"),
                            () -> run(a, L.t("Отключить"), "pm disable-user --user 0 " + a.pkg));
                }));
                btns.add(button(L.t("Удалить"), ui.red, Ui.alpha(ui.red, ui.dark ? 0.16f : 0.1f), v -> {
                    d.dismiss();
                    confirm(L.f("Удалить «%s»?", a.label), a.system ? L.t("Системное приложение: ТВ может работать хуже. Вернуть можно здесь же.") : null,
                            L.t("Удалить"), () -> run(a, L.t("Удалить"), uninstall(a)));
                }));
            }
        }
        // two columns of buttons
        LinearLayout grid = ui.col();
        for (int i = 0; i < btns.size(); i += 2) {
            LinearLayout rw = ui.row();
            rw.addView(btns.get(i), ui.margins(Ui.lpW(1), 0, 0, i + 1 < btns.size() ? 4 : 0, 0));
            if (i + 1 < btns.size()) rw.addView(btns.get(i + 1), ui.margins(Ui.lpW(1), 4, 0, 0, 0));
            grid.addView(rw, ui.margins(Ui.lp(-1, -2), 0, 8, 0, 0));
        }
        box.addView(grid);

        ScrollView sc = new ScrollView(this);
        sc.addView(box);
        sc.setOnApplyWindowInsetsListener((v, ins) -> {
            int bottom = Build.VERSION.SDK_INT >= 30 ? ins.getInsets(WindowInsets.Type.navigationBars()).bottom : ins.getSystemWindowInsetBottom();
            box.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(16) + bottom);
            return ins;
        });
        d.setContentView(sc);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            int screen = getResources().getDisplayMetrics().widthPixels;
            w.setLayout(Math.min(screen, ui.dp(560)), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        }
        d.show();
    }

    private void addInfo(LinearLayout into, String k, String v) {
        LinearLayout row = ui.row();
        row.setPadding(0, ui.dp(4), 0, ui.dp(4));
        row.addView(ui.text(k, 14, ui.fgA(0.55f), false), Ui.lpW(1));
        TextView t = ui.text(v, 14, ui.fg, false);
        t.setGravity(Gravity.END);
        row.addView(t, Ui.lpW(1.6f));
        into.addView(row);
    }

    private static String uninstall(App a) {
        return a.system ? "pm uninstall --user 0 " + a.pkg : "pm uninstall " + a.pkg;
    }

    private void confirm(String title, String message, String yes, Runnable go) {
        ui.ask(this, title, message, null, new String[]{yes, L.t("Отмена")}, new Runnable[]{go, null});
    }

    /** One shell command for one app; the result as a message, then the list again. */
    private void run(App a, String what, String cmd) {
        if (!PKG.matcher(a.pkg).matches()) return;
        status.setText(what + " · " + a.label + "…");
        io.execute(() -> {
            String err;
            try (AdbLink link = AdbLink.open(adb, host, port)) {
                err = failure(link.shell(cmd, 30000));
            } catch (Exception e) { err = e.getMessage(); }
            final String why = err;
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                toast(why == null ? what + " · " + a.label + " — " + L.t("готово") : L.f("Не удалось: %s", why));
                if (!cmd.startsWith("am start")) load(); else apply();
            });
        });
    }

    /** pm and am say "Success", nothing, or a line with the reason. */
    private static String failure(String out) {
        String o = out == null ? "" : out.trim();
        if (o.isEmpty() || o.contains("Success") || o.contains("new state:") || o.startsWith("Starting:") && !o.contains("Error")) return null;
        String bad = null;
        for (String line : o.split("\n")) {
            String l = line.trim();
            int x = l.indexOf("Exception: ");
            if (x >= 0) { bad = l.substring(x + 11); break; }          // the reason, not "Exception occurred while…"
            if (bad == null && (l.startsWith("Failure") || l.startsWith("Failed") || l.startsWith("Error") || l.startsWith("Exception"))) bad = l;
        }
        return bad == null ? null : bad.length() > 160 ? bad.substring(0, 160) : bad;
    }

    // ================================================================ several apps

    private void bulk(int op) {
        final List<App> apps = new ArrayList<>();
        boolean anySystem = false;
        for (String p : picked) {
            App a = find(p);
            if (a == null || VITAL.contains(p) || (op != 0 && a.removed)) continue;
            if (op == 0 && (a.removed || a.disabled)) continue;
            apps.add(a);
            anySystem |= a.system;
        }
        if (apps.isEmpty()) { toast(L.t("Нет приложений")); return; }
        String[] names = {L.t("Остановить"), L.t("Очистить данные"), L.t("Отключить"), L.t("Удалить")};
        String msg = L.f("Выбрано: %d", apps.size());
        if (op == 1) msg += "\n" + L.t("Настройки и файлы приложений удалятся.");
        if (op == 3 && anySystem) msg += "\n" + L.t("Среди них системные: ТВ может работать хуже. Вернуть можно здесь же.");
        confirm(names[op] + "?", msg, names[op], () -> {
            final String title = names[op];
            io.execute(() -> {
                int ok = 0;
                String lastErr = null;
                try (AdbLink link = AdbLink.open(adb, host, port)) {
                    for (int i = 0; i < apps.size(); i++) {
                        App a = apps.get(i);
                        final int n = i + 1;
                        h.post(() -> status.setText(L.f("%s: %d из %d…", title, n, apps.size())));
                        String cmd = op == 0 ? "am force-stop " + a.pkg : op == 1 ? "pm clear " + a.pkg
                                : op == 2 ? "pm disable-user --user 0 " + a.pkg : uninstall(a);
                        String e = failure(link.shell(cmd, 30000));
                        if (e == null) ok++; else lastErr = a.label + ": " + e;
                    }
                } catch (Exception e) { lastErr = e.getMessage(); }
                final int done = ok;
                final String why = lastErr;
                h.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    toast(L.f("%s: %d из %d", title, done, apps.size()) + (why != null ? "\n" + why : ""));
                    picked.clear();
                    refreshPicks();
                    load();
                });
            });
        });
    }

    // ================================================================ permissions

    private void permissions(App a) {
        status.setText(L.t("Разрешения") + " · " + a.label + "…");
        io.execute(() -> {
            List<String[]> perms = new ArrayList<>();
            String err = null;
            try {
                for (String line : TvIcons.perms(this, adb, host, a.pkg).split("\n")) {
                    String[] f = line.trim().split("\t", -1);
                    if (f.length >= 3 && PERM.matcher(f[0]).matches()) perms.add(f);
                }
            } catch (Exception e) { err = e.getMessage(); }
            final String why = err;
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                apply();
                if (why != null) { toast(L.t("ТВ не ответил: ") + why); return; }
                showPermissions(a, perms);
            });
        });
    }

    private void showPermissions(App a, List<String[]> perms) {
        LinearLayout col = ui.col();
        if (perms.isEmpty()) col.addView(ui.text(L.t("Нет разрешений"), 14, ui.fgA(0.6f), false));
        for (String[] p : perms) {
            LinearLayout row = ui.row();
            row.setPadding(0, ui.dp(6), 0, ui.dp(6));
            LinearLayout names = ui.col();
            String label = p[2].trim().isEmpty() ? p[0] : p[2].trim();
            TextView t = ui.text(label.substring(0, 1).toUpperCase(Locale.getDefault()) + label.substring(1), 15, ui.fg, false);
            names.addView(t);
            String shortName = p[0].substring(p[0].lastIndexOf('.') + 1);
            names.addView(ui.text(shortName, 11, ui.fgA(0.45f), false), ui.margins(Ui.lp(-1, -2), 0, 3, 0, 0));
            row.addView(names, Ui.lpW(1));
            Ui.M3Switch sw = ui.new M3Switch("1".equals(p[1]));
            sw.onChange = () -> {
                final boolean want = sw.on;
                String cmd = (want ? "pm grant " : "pm revoke ") + a.pkg + " " + p[0];
                io.execute(() -> {
                    String err;
                    try (AdbLink link = AdbLink.open(adb, host, port)) { err = failure(link.shell(cmd, 15000)); }
                    catch (Exception e) { err = e.getMessage(); }
                    final String why = err;
                    h.post(() -> {
                        if (why != null) { sw.set(!want, false); toast(L.f("Не удалось: %s", why)); }
                    });
                });
            };
            row.addView(sw, ui.margins(Ui.lp(-2, -2), 10, 0, 0, 0));
            col.addView(row);
        }
        ScrollView sc = new ScrollView(this) {
            @Override protected void onMeasure(int w, int hh) {
                int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        sc.addView(col);
        ui.ask(this, L.t("Разрешения") + " · " + a.label, null, sc, new String[]{L.t("Готово")}, new Runnable[]{null});
    }

    // ================================================================ APK download

    private static final int REQ_STORAGE = 41;
    private App pendingDownload;

    private void download(App a) {
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingDownload = a;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        status.setText(L.t("Скачать APK") + " · " + a.label + "…");
        io.execute(() -> {
            List<String> saved = new ArrayList<>();
            String err = null;
            try (AdbLink link = AdbLink.open(adb, host, port)) {
                List<String> paths = new ArrayList<>();
                for (String line : link.shell("pm path " + a.pkg, 15000).split("\n")) {
                    String p = line.trim();
                    if (p.startsWith("package:") && p.endsWith(".apk")) paths.add(p.substring(8));
                }
                if (paths.isEmpty()) throw new Exception(L.t("APK не найден"));
                String base = safe(a.label) + (a.ver.isEmpty() ? "" : "-" + safe(a.ver));
                for (int i = 0; i < paths.size(); i++) {
                    String remote = paths.get(i);
                    String file = remote.substring(remote.lastIndexOf('/') + 1);
                    String name = paths.size() == 1 || file.equals("base.apk") ? base + ".apk" : base + "-" + safe(file);
                    final int n = i + 1;
                    pull(link, remote, name, (done, total) -> {
                        int pct = total > 0 ? (int) (done * 100 / total) : 0;
                        h.post(() -> status.setText(paths.size() > 1
                                ? L.f("Скачиваю %d из %d · %d%%", n, paths.size(), pct)
                                : L.f("Скачиваю · %d%%", pct)));
                    });
                    saved.add(name);
                }
            } catch (Exception e) { err = e.getMessage(); }
            final String why = err;
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                apply();
                if (why != null) toast(L.f("Не удалось: %s", why));
                else toast(L.t("Сохранено в «Загрузки/Fling»") + "\n" + TextUtils.join("\n", saved));
            });
        });
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_STORAGE || pendingDownload == null) return;
        App a = pendingDownload;
        pendingDownload = null;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) download(a);
        else toast(L.t("Нет доступа к памяти"));
    }

    /** Pulls one file into Downloads/Fling (MediaStore on Android 10+, the folder itself before). */
    private void pull(AdbLink link, String remote, String name, AdbLink.Progress p) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Fling");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new Exception(L.t("Нет доступа к памяти"));
            boolean ok = false;
            try (OutputStream o = cr.openOutputStream(uri)) {
                if (o == null) throw new Exception(L.t("Нет доступа к памяти"));
                java.io.BufferedOutputStream bo = new java.io.BufferedOutputStream(o, 1 << 16);
                link.pull(remote, bo, p);
                bo.flush();
                ok = true;
            } finally {
                if (ok) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    cr.update(uri, done, null, null);
                } else cr.delete(uri, null, null);
            }
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Fling");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File f = new File(dir, name);
            boolean ok = false;
            try (OutputStream o = new java.io.BufferedOutputStream(new FileOutputStream(f), 1 << 16)) {
                link.pull(remote, o, p);
                ok = true;
            } finally {
                //noinspection ResultOfMethodCallIgnored
                if (!ok) f.delete();
            }
        }
    }

    private static String safe(String s) {
        String r = s.replaceAll("[^\\p{L}\\p{N}._ -]+", "_").trim();
        return r.isEmpty() ? "app" : r.length() > 60 ? r.substring(0, 60) : r;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
