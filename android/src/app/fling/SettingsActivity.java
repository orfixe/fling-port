// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Settings: theme and accent colour (with a live preview), remote behaviour, language, updates. */
public class SettingsActivity extends Activity {
    private Ui ui;
    private SharedPreferences prefs;
    private LinearLayout root;
    private Updater updater;

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(base); Ui.applyNight(this, base); }

    @Override protected void onCreate(Bundle b) {
        L.init(this);
        Ui.applyAccent(this);
        super.onCreate(b);
        ui = new Ui(this);
        prefs = getSharedPreferences("fling", MODE_PRIVATE);
        updater = new Updater(this, ui, prefs);
        build();
    }

    /** Theme, accent and language apply at once: the screen is rebuilt in the new look. */
    private void restyle() {
        recreate();
    }

    private void build() {
        getWindow().setBackgroundDrawable(new ColorDrawable(ui.page));
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().getDecorView();                  // creates the decor: no controller before it (Android 17 crashed)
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
        root = ui.col();
        root.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(24));
        FrameLayout center = new FrameLayout(this);
        center.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {   // tablets: a centred column, like the main screen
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

        // header: back + title
        LinearLayout header = ui.row();
        header.setPadding(0, ui.dp(6), ui.dp(4), ui.dp(14));
        View back = ui.key("left", null, 36, false, v -> finish());
        back.setContentDescription(L.t("Назад"));
        header.addView(back);
        TextView title = ui.text(L.t("Настройки"), 26, ui.fg, true);
        title.setPadding(ui.dp(10), 0, 0, 0);
        header.addView(title, Ui.lpW(1));
        root.addView(header);

        buildLook();
        buildAccent();
        buildBehaviour();
        buildYoutube();
        buildKeys();
        buildLanguage();
        buildAbout();
    }

    private void section(String name) {
        root.addView(ui.label(name), ui.margins(Ui.lp(-1, -2), 12, 4, 12, 8));
    }

    private LinearLayout card() {
        LinearLayout c = ui.card();
        root.addView(c, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 18));
        return c;
    }

    // ------------------------------------------------------------ appearance

    private void buildLook() {
        section(L.t("Оформление"));
        LinearLayout c = card();
        c.addView(preview());
        c.addView(ui.separator());
        // Auto | Light | Dark in one control, as the system settings do; pure black is a switch
        // of its own below, for whenever the theme ends up dark (Auto at night too)
        String cur = Ui.theme(this);
        String[] names = {L.t("Авто"), L.t("Светлая"), L.t("Тёмная")};
        LinearLayout seg = ui.segmentedCompact(names, java.util.Arrays.asList(Ui.THEMES).indexOf(cur), idx -> {
            String id = Ui.THEMES[idx];
            if (id.equals(Ui.theme(this))) return;
            prefs.edit().putString("theme", id).apply();
            restyle();
        });
        c.addView(ui.iconRow("moon", L.t("Тема"), seg));
        {
            View amoled = toggle("AMOLED", ui.dark ? null : L.t("Только в тёмной теме."), "amoled", false, this::restyle);
            if (ui.dark) c.addView(amoled);
            else {
                android.widget.FrameLayout off = new android.widget.FrameLayout(this) {
                    @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) { return true; }
                };
                off.setAlpha(0.45f);
                off.addView(amoled);
                c.addView(off);
            }
        }
    }

    /** A small "now playing" card in the chosen colours. */
    private View preview() {
        LinearLayout p = ui.row();
        p.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10));
        View art = new View(this) {
            final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas cv) {
                pt.setColor(Ui.alpha(ui.accent, 0.22f));
                float r = ui.dp(10);
                cv.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, pt);
                Ui.Glyph g = new Ui.Glyph("tv_play", ui.accent, 1.8f);
                int s = getWidth() / 2;
                g.setBounds(s / 2, s / 2, s / 2 + s, s / 2 + s);
                g.draw(cv);
            }
        };
        p.addView(art, Ui.lp(ui.dp(56), ui.dp(56)));
        LinearLayout t = ui.col();
        t.setPadding(ui.dp(12), 0, ui.dp(10), 0);
        TextView a = ui.text(L.t("Пример видео"), 16, ui.fg, true);
        a.setSingleLine(true);
        t.addView(a);
        TextView b = ui.text(L.t("Так будет выглядеть Flingport"), 13, ui.fgA(0.5f), false);
        b.setPadding(0, ui.dp(4), 0, ui.dp(8));
        t.addView(b);
        Ui.Progress pr = ui.new Progress();
        pr.set(0.4f);
        t.addView(pr, Ui.lp(-1, ui.dp(4)));
        p.addView(t, Ui.lpW(1));
        p.addView(ui.key("pause", null, 44, true, v -> {}));
        return p;
    }

    private void buildAccent() {
        section(L.t("Цвет акцента"));
        LinearLayout c = card();
        c.setPadding(ui.dp(8), ui.dp(14), ui.dp(8), ui.dp(12));
        String cur = Ui.accentId(this);
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (String id : Ui.ACCENTS) if (!id.equals("you") || Ui.dynamicAvailable()) ids.add(id);
        LinearLayout row = null;
        for (int i = 0; i < ids.size(); i++) {
            if (i % 4 == 0) { row = ui.row(); c.addView(row, ui.margins(Ui.lp(-1, -2), 0, i == 0 ? 0 : 10, 0, 0)); }
            final String id = ids.get(i);
            row.addView(swatch(id, id.equals(cur)), Ui.lpW(1));
        }
        for (int i = ids.size(); i % 4 != 0; i++) row.addView(new View(this), Ui.lpW(1));   // keep the last row on the grid
        TextView name = ui.text(accentName(cur), 14, ui.fgA(0.6f), false);
        name.setGravity(Gravity.CENTER);
        c.addView(name, ui.margins(Ui.lp(-1, -2), 8, 12, 8, 0));
        if (!Ui.dynamicAvailable()) {
            TextView n = ui.text(L.t("Monet (цвета обоев) доступен с Android 12."), 12, ui.fgA(0.4f), false);
            n.setGravity(Gravity.CENTER);
            c.addView(n, ui.margins(Ui.lp(-1, -2), 8, 6, 8, 0));
        }
    }

    private View swatch(String id, boolean on) {
        final int[] tones = Ui.tones(this, id, ui.dark);                  // the scheme's primary, secondary, tertiary
        final int color = tones[0];
        View v = new View(this) {
            final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas cv) {
                float cx = getWidth() / 2f, cy = getHeight() / 2f, r = ui.dp(15);
                pt.setStyle(Paint.Style.FILL);
                pt.setColor(color);
                cv.drawCircle(cx, cy, r, pt);
                // as Android's own colour picker: top half the main tone, bottom quarters the other two
                pt.setColor(tones[1]);
                cv.drawArc(cx - r, cy - r, cx + r, cy + r, 90, 90, true, pt);
                pt.setColor(tones[2]);
                cv.drawArc(cx - r, cy - r, cx + r, cy + r, 0, 90, true, pt);
                if (on) {
                    pt.setStyle(Paint.Style.STROKE);
                    pt.setStrokeWidth(ui.dp(2));
                    pt.setColor(color);
                    cv.drawCircle(cx, cy, r + ui.dp(5), pt);
                }
            }
        };
        v.setMinimumHeight(ui.dp(46));
        v.setContentDescription(accentName(id));
        v.setBackground(ui.rippleOval(0));
        v.setOnClickListener(x -> {
            if (id.equals(Ui.accentId(this))) return;
            prefs.edit().putString("accent", id).apply();
            restyle();
        });
        return v;
    }

    private static String accentName(String id) {
        switch (id) {
            case "you": return L.t("Monet — цвета обоев");
            case "indigo": return L.t("Индиго");
            case "purple": return L.t("Фиолетовый");
            case "pink": return L.t("Розовый");
            case "teal": return L.t("Бирюзовый");
            case "amber": return L.t("Янтарный");
            case "green": return L.t("Зелёный");
            case "graphite": return L.t("Графит");
            case "custom": return L.t("Свой цвет");
            default: return L.t("Синий");
        }
    }

    // ------------------------------------------------------------ behaviour

    private void buildBehaviour() {
        section(L.t("Пульт и трансляция"));
        LinearLayout c = card();
        c.addView(toggle(L.t("Уведомление с кнопками"), L.t("Пауза, перемотка и громкость на экране блокировки."), "notify", true));
        c.addView(ui.separator());
        if (TvAudio.seenBox(this)) {                                    // only where a box sits on a TV Flingport can drive
            c.addView(toggle(L.t("Громкость — на ТВ за приставкой"), L.t("Громкость меняет сам телевизор."), "tv_behind", true));
            c.addView(ui.separator());
        }
        {
            final boolean on = TvIcons.allowed(this);
            prefs.edit().putBoolean("tv_helper_on", on).apply();
            c.addView(toggle(L.t("Помощник на ТВ"), L.t("Названия и иконки приложений ТВ."), "tv_helper_on", on,
                    () -> prefs.edit().putString("tv_helper", prefs.getBoolean("tv_helper_on", true) ? "yes" : "no").apply()));
            c.addView(ui.separator());
        }
        c.addView(toggle(L.t("Чёткий LIVE"), L.t("1280 точек вместо 800: чётче, но менее плавно."), "live_sharp", false));
        c.addView(ui.separator());
        {   // one speed for the touchpad and the mouse: 0.5x to 2x, the middle is 1x
            LinearLayout r = ui.col();
            r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(8));
            LinearLayout top = ui.row();
            top.addView(ui.text(L.t("Скорость стика, тачпада и мыши"), 16, ui.fg, false), Ui.lpW(1));
            TextView num = ui.text("", 14, ui.fgA(0.55f), false);
            top.addView(num);
            r.addView(top);
            Ui.Slider s = ui.new Slider();
            int v0 = prefs.getInt("pointer_sens", MainActivity.SENS_DEFAULT);
            num.setText(String.format(java.util.Locale.ROOT, "%.1f×", MainActivity.sensOf(v0)));
            s.format = v -> String.format(java.util.Locale.ROOT, "%.1f×", MainActivity.sensOf(v));
            s.set(v0);
            s.listener = (v, user) -> {
                num.setText(String.format(java.util.Locale.ROOT, "%.1f×", MainActivity.sensOf(v)));
                if (user) prefs.edit().putInt("pointer_sens", v).apply();
            };
            r.addView(s, ui.margins(Ui.lp(-1, ui.dp(36)), 0, 4, 0, 0));
            c.addView(r);
            c.addView(ui.separator());
        }
        c.addView(toggle(L.t("Аналоговый пульт"), L.t("Круг вместо кнопок-стрелок."), "analog_pad", false));
        c.addView(ui.separator());
        c.addView(toggle(L.t("Быстрые кнопки"), L.t("Через отладку: кнопки без задержки."), "fast_keys", true));
        c.addView(ui.separator());
        c.addView(toggle(L.t("Вибрация"), L.t("Отклик кнопок пульта и геймпада."), "haptics", true));
        c.addView(ui.separator());
        c.addView(toggle(L.t("Кнопки громкости управляют ТВ"), L.t("Пока Flingport открыт."), "volKeys", true));
        c.addView(ui.separator());
        c.addView(toggle(L.t("Не отключать экран, пока открыт Flingport"), L.t("Телефон не уйдёт в спящий режим, пока вы пользуетесь пультом."), "keepOn", false));
    }

    private View toggle(String title, String hint, String key, boolean def) { return toggle(title, hint, key, def, null); }

    private View toggle(String title, String hint, String key, boolean def, Runnable after) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(12), ui.dp(10), ui.dp(8), ui.dp(10));
        LinearLayout t = ui.col();
        t.addView(ui.text(title, 16, ui.fg, false));
        if (hint != null && !hint.isEmpty()) {
            TextView h = ui.text(hint, 13, ui.fgA(0.5f), false);
            h.setLineSpacing(0, 1.15f);
            h.setPadding(0, ui.dp(4), 0, 0);
            t.addView(h);
        }
        r.addView(t, Ui.lpW(1));
        Ui.M3Switch sw = ui.new M3Switch(prefs.getBoolean(key, def));   // Material Design 3
        sw.onChange = () -> {
            prefs.edit().putBoolean(key, sw.on).apply();
            if (after != null) after.run();
        };
        sw.setContentDescription(title);
        r.addView(sw, ui.margins(Ui.lp(-2, -2), 12, 0, 0, 0));
        r.setOnClickListener(v -> sw.toggle());
        r.setBackground(ui.rippleRound(0, 12));
        return r;
    }

    // ------------------------------------------------------------ YouTube on the TV

    /** Seeking YouTube on the TV: with keys (nothing to set up), or exactly — Flingport linked to the
     *  TV's YouTube with its code (the Lounge API: seek to a second, speed, next / previous). */
    private void buildYoutube() {
        section("YouTube");
        LinearLayout c = card();
        YtLounge yt = new YtLounge(this);
        boolean exact = "lounge".equals(prefs.getString("yt_seek", "keys")) && yt.paired();
        LinearLayout box = ui.col();
        box.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(6));
        box.addView(ui.segmented(new String[]{L.t("Кнопками ±30 с"), L.t("Точно, по коду с ТВ")}, exact ? 1 : 0, idx -> {
            if (idx == 0) { prefs.edit().putString("yt_seek", "keys").apply(); restyle(); return; }
            if (yt.paired()) { prefs.edit().putString("yt_seek", "lounge").apply(); restyle(); return; }
            EditText code = ui.field("1234 5678 9012", true);
            code.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            ui.ask(this, L.t("Подключить YouTube на ТВ"),
                    L.t("На телевизоре откройте YouTube → Настройки → «Подключить телевизор по коду» и введите код с экрана."),
                    code, new String[]{L.t("Подключить"), L.t("Отмена")},
                    new Runnable[]{() -> new Thread(() -> {
                        try {
                            yt.pair(code.getText().toString());
                            prefs.edit().putString("yt_seek", "lounge").apply();
                            runOnUiThread(this::restyle);
                        } catch (Exception e) {
                            runOnUiThread(() -> android.widget.Toast.makeText(this, L.t("Не получилось: ") + e.getMessage(), android.widget.Toast.LENGTH_LONG).show());
                        }
                    }).start(), this::restyle});
        }), Ui.lp(-1, -2));
        c.addView(box);
        TextView hint = ui.text(exact
                ? L.f("Подключено: %s. Перемотка на секунду, скорость, следующее и предыдущее видео.", yt.screenName() == null ? "YouTube" : yt.screenName())
                : L.t("Точно — перемотка до секунды и скорость."), 13, ui.fgA(0.5f), false);
        hint.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(10));
        c.addView(hint);
        if (yt.paired()) {
            c.addView(ui.separator());
            c.addView(ui.row(L.t("Отключить YouTube на ТВ"), "close", null, false, v -> {
                yt.forget();
                prefs.edit().putString("yt_seek", "keys").apply();
                restyle();
            }));
        }
    }

    // ------------------------------------------------------------ keys and permissions

    /** Pairing keys, each reset on its own: the rest of Flingport (TVs, tiles, settings) stays. */
    private void buildKeys() {
        section(L.t("Ключи и разрешения"));
        LinearLayout c = card();
        c.addView(ui.row(L.t("Сбросить связь пульта"), "tv_plus", null, false, v -> confirmReset(
                L.t("Сбросить связь пульта?"),
                L.t("Flingport сделает новый ключ пульта и забудет связанные ТВ. Чтобы снова управлять телевизором, нажмите «Связать с ТВ» и введите код с его экрана."),
                L.t("Сбросить"), () -> { Tls.resetIdentity(this); Atv.forgetAll(this); })));
        c.addView(ui.separator());
        c.addView(ui.row(L.t("Новый ключ ADB"), "refresh", null, false, v -> confirmReset(
                L.t("Сделать новый ключ ADB?"),
                L.t("Старый ключ будет удалён. При следующем подключении ТВ снова спросит «Разрешить отладку?», а для беспроводной отладки понадобится новый код."),
                L.t("Сделать"), () -> Adb.resetKey(this))));
        if (Samsung.hasTokens(this) || WebOs.anyKnown(this)) {   // only once a TV has given its "Allow"
            c.addView(ui.separator());
            c.addView(ui.row(L.t("Забыть разрешения телевизоров"), "tv_play", null, false, v -> confirmReset(
                    L.t("Забыть разрешения телевизоров?"),
                    L.t("При следующем подключении телевизор снова спросит разрешение на своём экране."),
                    L.t("Забыть"), () -> { Samsung.forgetTokens(this); WebOs.forgetKeys(this); })));
        }
        TextView hint = ui.text(L.t("Если ТВ перестал принимать команды. Список ТВ, плитки и настройки сохранятся."), 13, ui.fgA(0.5f), false);
        hint.setLineSpacing(0, 1.15f);
        hint.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(10));
        c.addView(hint);
    }

    private void confirmReset(String title, String message, String action, Runnable reset) {
        ui.ask(this, title, message, null, new String[]{action, L.t("Отмена")}, new Runnable[]{() -> {
            reset.run();
            // the main screen sees a new epoch and rebuilds: its sessions reconnect with the new keys
            prefs.edit().putInt("keys_epoch", prefs.getInt("keys_epoch", 0) + 1).apply();
            android.widget.Toast.makeText(this, L.t("Готово"), android.widget.Toast.LENGTH_SHORT).show();
        }, null});
    }

    // ------------------------------------------------------------ language, about

    private void buildLanguage() {
        section(L.t("Язык"));
        LinearLayout c = card();
        LinearLayout seg = ui.segmentedCompact(new String[]{"RU", "EN"}, L.english() ? 1 : 0, idx -> {
            boolean en = idx == 1, was = L.english();
            L.setLang(this, en ? "en" : "ru");
            if (en != was) restyle();
        });
        c.addView(ui.iconRow("globe", L.english() ? "Language" : "Язык", seg));
    }

    @Override protected void onResume() {
        super.onResume();
        if (updater != null) updater.resumed();          // back from "Install unknown apps": offer the update again
    }

    static final String REPO_URL = "https://github.com/orfixe/flingport";
    static final String ORIGINAL_URL = "https://github.com/tatianathevisionary/fling";

    private void open(String url) {
        try { startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))); }
        catch (Exception ignored) {}
    }

    /** About the project: the version and updates, GitHub, help; who made it and the build, only here. */
    private void buildAbout() {
        section(L.t("О проекте"));
        LinearLayout c = card();
        if (BuildConfig.SELF_UPDATE) {                   // the GitHub build; Play updates the app itself
            c.addView(ui.row(L.t("Проверить обновления"), "refresh", Updater.installedVersion(this), false, v -> updater.check(true)));
            c.addView(toggle(L.t("Сообщать о новых версиях"), L.t("Проверка раз в сутки, в том числе когда приложение закрыто."),
                    "upd_notify", true, () -> Updater.background(this)));
            c.addView(toggle(L.t("Устанавливать обновления автоматически"), L.t("Скачивает и ставит новую версию, когда приложение закрыто. Android может один раз попросить подтверждение."),
                    "upd_auto", true));
        } else {
            c.addView(ui.row(L.t("Версия"), "refresh", Updater.installedVersion(this), false, null));
        }
        c.addView(ui.row("GitHub", "github", "orfixe/flingport", false, v -> open(REPO_URL)));
        c.addView(ui.row(L.t("Как пользоваться"), "help", null, false, v -> Help.show(this, ui)));
        c.addView(ui.row(L.t("Первые шаги"), "gear", null, false, v -> {   // shows on the main screen
            prefs.edit().putBoolean("setup_shown", false).apply();
            finish();
        }));
        c.addView(ui.row(L.t("Отчёт для разработчика"), "send", null, false, v -> Diag.report(this)));
        c.addView(ui.row(L.t("Показать подсказки снова"), "refresh", null, false, v -> {
            getSharedPreferences("fling", MODE_PRIVATE).edit().putBoolean("help_seen", false).apply();
            finish();                                    // the main screen runs the tips when it comes back
        }));
        String build = L.t("Сборка") + " " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ") · "
                + BuildConfig.GIT_COMMIT + " · " + BuildConfig.BUILD_DATE;
        TextView bi = ui.text(build, 12, ui.fgA(0.45f), false);
        bi.setGravity(Gravity.CENTER);
        bi.setTextIsSelectable(true);
        root.addView(bi, ui.margins(Ui.lp(-1, -2), 12, 10, 12, 0));
        TextView credit = ui.text(L.t("Flingport — порт Fling (Damion Rashford, Tatiana). Разработка: orfixe. Лицензия MIT."), 12, ui.fgA(0.45f), false);
        credit.setGravity(Gravity.CENTER);
        credit.setLineSpacing(0, 1.2f);
        credit.setOnClickListener(v -> open(ORIGINAL_URL));
        root.addView(credit, ui.margins(Ui.lp(-1, -2), 12, 0, 12, 12));
    }
}
