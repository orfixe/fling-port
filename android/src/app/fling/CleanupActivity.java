// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** "TV cleanup": the maker's ad, promo and telemetry apps found on this TV, by risk; nothing is
 *  ticked for the person; "Disable selected" asks first, "Restore all" undoes what Flingport did. */
public class CleanupActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tv-cleanup");
        t.setDaemon(true);
        return t;
    });
    private Ui ui;
    private Adb adb;
    private String host;
    private int port;

    private TvCleanup.Detection det;
    private boolean busy, expertOpen;
    private final Map<String, CheckBox> boxes = new LinkedHashMap<>();
    private CheckBox animBox;
    private LinearLayout body;
    private TextView status, apply, restore;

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

    // ================================================================ look

    private Drawable press(int base, float r) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, ui.round(Ui.blend(base, ui.accent, ui.dark ? 0.38f : 0.26f), r));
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
        t.setMinHeight(ui.dp(46));
        t.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        t.setBackground(press(base, 14));
        t.setOnClickListener(on);
        return t;
    }

    private CheckBox check() {
        CheckBox c = new CheckBox(this);
        c.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ui.accent, ui.fgA(0.5f)}));
        c.setOnCheckedChangeListener((v, on) -> syncButtons());
        return c;
    }

    private int riskColor(String risk) {
        return risk.equals(TvCleanup.SAFE) ? ui.green : risk.equals(TvCleanup.CAUTION) ? ui.orange : ui.red;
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
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(ins.getSystemWindowInsetLeft(), ins.getSystemWindowInsetTop(), ins.getSystemWindowInsetRight(), ins.getSystemWindowInsetBottom());
            }
            return Build.VERSION.SDK_INT >= 30 ? WindowInsets.CONSUMED : ins.consumeSystemWindowInsets();
        });

        LinearLayout header = ui.row();
        header.setPadding(0, ui.dp(6), 0, ui.dp(8));
        View back = ui.key("left", null, 36, false, v -> finish());
        back.setBackground(pressOval(ui.tonal));
        back.setContentDescription(L.t("Назад"));
        header.addView(back);
        TextView title = ui.text(L.t("Оптимизация ТВ"), 24, ui.fg, true);
        title.setPadding(ui.dp(10), 0, ui.dp(8), 0);
        title.setSingleLine(true);
        header.addView(title, Ui.lpW(1));
        View refresh = ui.key("refresh", null, 36, false, v -> { if (!busy) load(); });
        refresh.setBackground(pressOval(ui.tonal));
        refresh.setContentDescription(L.t("Обновить"));
        header.addView(refresh);
        root.addView(header);

        status = ui.text("", 13, ui.fgA(0.6f), false);
        status.setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(8));
        root.addView(status);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        body = ui.col();
        body.setPadding(0, 0, 0, ui.dp(12));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = ui.row();
        bar.setPadding(0, ui.dp(8), 0, ui.dp(12));
        restore = button("", ui.onTonal, ui.tonal, v -> restoreAll());
        apply = button("", ui.onPrimC, ui.primC, v -> disableSelected());
        bar.addView(restore, ui.margins(Ui.lpW(1), 0, 0, 8, 0));
        bar.addView(apply, Ui.lpW(1.4f));
        root.addView(bar);
        syncButtons();
    }

    private void say(String s, int color) { status.setText(s); status.setTextColor(color); }

    private void syncButtons() {
        int n = 0;
        for (CheckBox c : boxes.values()) if (c.isChecked()) n++;
        if (animBox != null && animBox.isChecked()) n++;
        int mine = det == null ? 0 : TvCleanup.mine(this, det.key).size() + (TvCleanup.anim(this, det.key).isEmpty() ? 0 : 1);
        apply.setText(L.t("Отключить выбранное") + (n > 0 ? " (" + n + ")" : ""));
        restore.setText(L.t("Вернуть всё") + (mine > 0 ? " (" + mine + ")" : ""));
        apply.setEnabled(!busy && n > 0);
        apply.setAlpha(apply.isEnabled() ? 1f : 0.45f);
        restore.setEnabled(!busy && mine > 0);
        restore.setAlpha(restore.isEnabled() ? 1f : 0.45f);
    }

    // ================================================================ the TV

    private void load() {
        busy = true;
        say(L.t("Смотрю, что установлено на ТВ…"), ui.fgA(0.6f));
        syncButtons();
        io.execute(() -> {
            TvCleanup.Detection d;
            try {
                TvCleanup.load(this);
                try (AdbLink link = AdbLink.open(adb, host, port)) { d = TvCleanup.detect(link, host); }
            } catch (Exception e) {
                d = new TvCleanup.Detection();
                d.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final TvCleanup.Detection got = d;
            h.post(() -> { if (!isFinishing() && !isDestroyed()) show(got); });
        });
    }

    private void show(TvCleanup.Detection d) {
        busy = false;
        boxes.clear();
        animBox = null;
        body.removeAllViews();
        if (d.error != null) {
            det = null;
            say(L.t("ТВ не ответил: ") + d.error, ui.red);
            syncButtons();
            return;
        }
        det = d;
        List<String> mine = TvCleanup.mine(this, d.key);

        // the TV, and the warning
        LinearLayout top = ui.card();
        top.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        String tv = d.title().isEmpty() ? L.t("Неизвестный ТВ") : d.title();
        String os = d.props.get("android");
        top.addView(ui.text(tv + (os == null || os.isEmpty() ? "" : " · Android " + os), 16, ui.fg, true));
        StringBuilder vend = new StringBuilder();
        for (String v : d.vendors) vend.append(vend.length() > 0 ? ", " : "").append(TvCleanup.vendorTitle(v));
        top.addView(ui.text(L.t("Профили: ") + vend, 13, ui.fgA(0.6f), false));
        TextView warn = ui.text(L.t("Flingport не проверялся на этом ТВ, возможны сбои. Любое изменение отменяет кнопка «Вернуть всё»."), 13, ui.orange, false);
        warn.setPadding(0, ui.dp(8), 0, 0);
        top.addView(warn);
        TextView liability = ui.text(L.t("Все изменения вы вносите на свой риск. Flingport и его авторы не несут ответственности за последствия любых ваших действий с телевизором, включая сбои в работе и потерю функций."), 13, ui.red, false);
        liability.setPadding(0, ui.dp(6), 0, 0);
        top.addView(liability);
        body.addView(top, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));

        int on = 0;
        for (String risk : TvCleanup.RISKS) {
            List<TvCleanup.Offer> group = new ArrayList<>();
            for (TvCleanup.Offer o : d.offers) if (o.tweak.risk.equals(risk)) group.add(o);
            if (group.isEmpty()) continue;
            for (TvCleanup.Offer o : group) if (!o.disabled) on++;
            int color = riskColor(risk);
            boolean expert = risk.equals(TvCleanup.EXPERT);
            LinearLayout card = ui.card();
            card.setPadding(ui.dp(16), ui.dp(14), ui.dp(12), ui.dp(8));
            LinearLayout head = ui.row();
            String word = risk.equals(TvCleanup.SAFE) ? L.t("Безопасно") : risk.equals(TvCleanup.CAUTION) ? L.t("Осторожно") : L.t("Для опытных");
            head.addView(ui.text(word + " · " + group.size(), 16, color, true), Ui.lpW(1));
            final LinearLayout rows = ui.col();
            if (expert) {                                           // folded and red
                TextView tog = ui.text(expertOpen ? L.t("Скрыть") : L.t("Показать"), 13, ui.onTonal, true);
                tog.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
                tog.setBackground(press(ui.tonal, 10));
                tog.setOnClickListener(v -> {
                    expertOpen = !expertOpen;
                    rows.setVisibility(expertOpen ? View.VISIBLE : View.GONE);
                    tog.setText(expertOpen ? L.t("Скрыть") : L.t("Показать"));
                });
                head.addView(tog);
                rows.setVisibility(expertOpen ? View.VISIBLE : View.GONE);
            }
            card.addView(head);
            String hint = risk.equals(TvCleanup.SAFE) ? L.t("Реклама, промо, телеметрия и демо-режимы: то, чем вы пользуетесь, продолжит работать.")
                    : risk.equals(TvCleanup.CAUTION) ? L.t("Какая функция пропадёт, сказано в описании.")
                    : L.t("Системные части, на которые опираются некоторые ТВ. Только если понимаете, что делаете.");
            TextView hv = ui.text(hint, 13, expert ? color : ui.fgA(0.6f), false);
            hv.setPadding(0, ui.dp(2), ui.dp(4), ui.dp(6));
            card.addView(hv);
            for (TvCleanup.Offer o : group) rows.addView(row(o, mine.contains(o.pkg)));
            card.addView(rows);
            body.addView(card, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));
        }

        // animations
        Map<String, String> saved = TvCleanup.anim(this, d.key);
        LinearLayout ac = ui.card();
        ac.setPadding(ui.dp(8), ui.dp(8), ui.dp(12), ui.dp(10));
        LinearLayout ar = ui.row();
        animBox = check();
        animBox.setEnabled(saved.isEmpty());
        ar.addView(animBox);
        LinearLayout at = ui.col();
        at.addView(ui.text(L.t("Анимации быстрее (×0,5)"), 15, ui.fg, true));
        StringBuilder now = new StringBuilder();
        String[] words = {L.t("окна"), L.t("переходы"), L.t("анимации")};
        int wi = 0;
        for (String k : TvCleanup.ANIM_KEYS) now.append(now.length() > 0 ? ", " : "").append(words[wi++]).append(' ').append("null".equals(d.anim.get(k)) ? "1" : d.anim.get(k));
        at.addView(ui.text(L.t("Окна, переходы и анимации интерфейса в два раза короче. Сейчас: ") + now
                + L.t(". Прежние значения Flingport запомнит и вернёт кнопкой «Вернуть всё».") + (saved.isEmpty() ? "" : " " + L.t("изменено Flingport")), 13, ui.fgA(0.6f), false));

        ar.addView(at, Ui.lpW(1));
        ar.setOnClickListener(v -> { if (animBox.isEnabled()) animBox.toggle(); });
        ac.addView(ar);
        body.addView(ac, ui.margins(Ui.lp(-1, -2), 0, 0, 0, 10));

        TextView note = ui.text(("amazon".equals(d.vendors.isEmpty() ? "" : d.vendors.get(d.vendors.size() - 1))
                ? L.t("Это Fire OS (Amazon), а не Google TV. Часть служб Amazon защищена и не отключится, а обновление Fire OS может включить отключённое обратно.") + "\n" : "")
                + L.t("После обновления прошивки ТВ может включить приложения обратно — отключите их снова."), 12, ui.fgA(0.5f), false);
        note.setPadding(ui.dp(6), 0, ui.dp(6), ui.dp(8));
        body.addView(note);

        say(d.offers.isEmpty() ? L.t("На этом ТВ нет приложений из списков Flingport — чистить нечего.")
                : L.f("Найдено на ТВ: %d, из них включено: %d. Ничего не отмечено — выберите сами.", d.offers.size(), on), ui.fgA(0.6f));
        syncButtons();
    }

    private View row(TvCleanup.Offer o, boolean mine) {
        LinearLayout r = ui.row();
        r.setGravity(Gravity.TOP);
        r.setPadding(0, ui.dp(6), 0, ui.dp(6));
        CheckBox c = check();
        c.setEnabled(!o.disabled);
        r.addView(c, ui.margins(Ui.lp(-2, -2), -8, -4, 0, 0));
        LinearLayout t = ui.col();
        TextView name = ui.text(o.tweak.name, 15, o.disabled ? ui.fgA(0.55f) : ui.fg, true);
        t.addView(name);
        TextView pkg = ui.text(o.pkg, 12, ui.fgA(0.5f), false);
        pkg.setSingleLine(true);
        pkg.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        t.addView(pkg);
        TextView desc = ui.text(o.tweak.desc(), 13, ui.fgA(0.72f), false);
        desc.setPadding(0, ui.dp(2), 0, 0);
        t.addView(desc);
        if (o.disabled) {
            TextView st = ui.text(mine ? L.t("отключено Flingport") : L.t("уже отключено"), 12, mine ? ui.accent : ui.fgA(0.55f), true);
            st.setPadding(0, ui.dp(2), 0, 0);
            t.addView(st);
        }
        r.addView(t, Ui.lpW(1));
        if (!o.disabled) {
            boxes.put(o.pkg, c);
            r.setOnClickListener(v -> c.toggle());
        }
        return r;
    }

    // ================================================================ actions

    private void disableSelected() {
        if (busy || det == null) return;
        final TvCleanup.Detection d = det;
        final List<String> pkgs = new ArrayList<>();
        StringBuilder lines = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, CheckBox> e : boxes.entrySet()) {
            if (!e.getValue().isChecked()) continue;
            pkgs.add(e.getKey());
            if (shown++ < 12) lines.append("\n• ").append(d.offer(e.getKey()).tweak.name);
        }
        final boolean anim = animBox != null && animBox.isChecked();
        if (anim && shown++ < 12) lines.append("\n• ").append(L.t("Анимации быстрее (×0,5)"));
        int total = pkgs.size() + (anim ? 1 : 0);
        if (total == 0) return;
        if (total > 12) lines.append("\n").append(L.f("…и ещё %d", total - 12));
        ui.ask(this, L.f("Отключить на «%s»: %d?", d.title(), total),
                L.t("Flingport не проверялся на этом ТВ, возможны сбои. Любое изменение отменяет кнопка «Вернуть всё».") + "\n" + lines,
                ui.text(L.t("Все изменения вы вносите на свой риск. Flingport и его авторы не несут ответственности за последствия любых ваших действий с телевизором, включая сбои в работе и потерю функций."), 13, ui.red, false),
                new String[]{L.t("Да, отключить"), L.t("Отмена")}, new Runnable[]{() -> {
                    busy = true;
                    syncButtons();
                    TvCleanup.note(this, d.key, pkgs);               // before the first change: a way back whatever happens
                    if (anim) TvCleanup.animNote(this, d);
                    io.execute(() -> {
                        final List<TvCleanup.Result> res = new ArrayList<>();
                        boolean animOk = true;
                        try (AdbLink link = AdbLink.open(adb, host, port)) {
                            int i = 0;
                            for (String p : pkgs) {
                                final String msg = L.f("Отключаю %d из %d: %s…", ++i, pkgs.size(), p);
                                h.post(() -> say(msg, ui.fgA(0.6f)));
                                res.add(TvCleanup.disable(link, d, p));
                            }
                            if (anim) animOk = TvCleanup.animApply(link);
                        } catch (Exception e) {
                            for (String p : pkgs) if (res.size() < pkgs.indexOf(p) + 1) res.add(new TvCleanup.Result(p, false, String.valueOf(e.getMessage())));
                            animOk = false;
                        }
                        final List<String> failed = new ArrayList<>();
                        StringBuilder bad = new StringBuilder();
                        for (TvCleanup.Result r : res) if (!r.ok) { failed.add(r.pkg); bad.append("\n✗ ").append(r.pkg).append(" — ").append(r.msg); }
                        TvCleanup.drop(this, d.key, failed);        // those stayed on: nothing to restore
                        if (anim && !animOk) TvCleanup.animClear(this, d.key);
                        final String text = L.f("Отключено: %d из %d.", res.size() - failed.size(), res.size())
                                + (anim ? " " + (animOk ? L.t("Анимации: 0,5.") : L.t("Анимации: не вышло.")) : "")
                                + (failed.isEmpty() ? "" : "\n" + L.t("Не вышло:") + bad)
                                + "\n" + L.t("Если что-то работает не так — нажмите «Вернуть всё».");
                        h.post(() -> { if (!isFinishing() && !isDestroyed()) done(text, failed.isEmpty()); });
                    });
                }, null});
    }

    private void restoreAll() {
        if (busy || det == null) return;
        final TvCleanup.Detection d = det;
        final List<String> pkgs = TvCleanup.mine(this, d.key);
        final Map<String, String> anim = TvCleanup.anim(this, d.key);
        int n = pkgs.size() + (anim.isEmpty() ? 0 : 1);
        if (n == 0) return;
        ui.ask(this, L.f("Включить обратно всё, что Flingport изменил на «%s» (%d)?", d.title(), n), null, null,
                new String[]{L.t("Вернуть всё"), L.t("Отмена")}, new Runnable[]{() -> {
                    busy = true;
                    syncButtons();
                    io.execute(() -> {
                        final List<String> ok = new ArrayList<>();
                        StringBuilder bad = new StringBuilder();
                        boolean animOk = false;
                        try (AdbLink link = AdbLink.open(adb, host, port)) {
                            int i = 0;
                            for (String p : pkgs) {
                                final String msg = L.f("Включаю %d из %d: %s…", ++i, pkgs.size(), p);
                                h.post(() -> say(msg, ui.fgA(0.6f)));
                                TvCleanup.Result r = TvCleanup.enable(link, p);
                                if (r.ok) ok.add(p); else bad.append("\n✗ ").append(p).append(" — ").append(r.msg);
                            }
                            if (!anim.isEmpty()) animOk = TvCleanup.animRestore(link, anim);
                        } catch (Exception e) { bad.append("\n✗ ").append(e.getMessage()); }
                        TvCleanup.drop(this, d.key, ok);
                        if (animOk) TvCleanup.animClear(this, d.key);
                        final boolean all = ok.size() == pkgs.size() && (anim.isEmpty() || animOk);
                        final String text = L.f("Включено обратно: %d из %d.", ok.size(), pkgs.size())
                                + (anim.isEmpty() ? "" : " " + (animOk ? L.t("Анимации: как было.") : L.t("Анимации: не вышло.")))
                                + (bad.length() == 0 ? "" : "\n" + L.t("Не вышло:") + bad);
                        h.post(() -> { if (!isFinishing() && !isDestroyed()) done(text, all); });
                    });
                }, null});
    }

    /** The result stays in the status line; the list is read from the TV again. */
    private void done(String text, boolean ok) {
        final int color = ok ? ui.fgA(0.75f) : ui.orange;
        io.execute(() -> {
            TvCleanup.Detection d;
            try (AdbLink link = AdbLink.open(adb, host, port)) { d = TvCleanup.detect(link, host); }
            catch (Exception e) { d = null; }
            final TvCleanup.Detection got = d;
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (got != null && got.error == null) show(got); else { busy = false; syncButtons(); }
                say(text, color);
            });
        });
    }
}
