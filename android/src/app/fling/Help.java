// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** "How to use" guide: a few short sections, in Russian and English. Setting a TV up is not
 *  repeated here: Settings → "First steps" walks through it. */
final class Help {
    private Help() {}

    /** Russian sections: {title, body}. Body lines start with "• ". */
    private static final String[][] RU = {
            {"Подключение", "• Телефон и ТВ — в одной сети Wi‑Fi.\n• Настройки → «Первые шаги» проведут по подключению.\n• Samsung и LG спросят разрешение на своём экране."},
            {"Телевизоры", "• «Сменить» внизу экрана открывает список.\n• «Искать снова» — поиск ещё раз.\n• «Добавить по адресу» — если ТВ не нашёлся.\n• «Добавить ТВ по ИК» — на телефонах с ИК-портом."},
            {"Пульт", "• «Кнопки», «Тачпад» или «Мышь».\n• Плитки открывают приложения ТВ; долгое нажатие — изменить.\n• Кнопки громкости телефона меняют громкость ТВ.\n• «Таймер сна» выключит ТВ в выбранное время."},
            {"Видео и файлы", "• В YouTube или браузере: «Поделиться» → «На телевизор».\n• «Вставить ссылку из буфера» → «Отправить на ТВ».\n• «Файл с телефона» — фото, видео и музыка."},
            {"LIVE и снимок экрана", "• «● LIVE» — экран ТВ на телефоне.\n• «Сделать снимок» — снимок экрана ТВ.\n• Только для Android TV с включённой отладкой: Настройки → «Первые шаги»."},
            {"Вне дома", "• Установите Tailscale на телефон и на ТВ.\n• Добавьте ТВ по адресу из Tailscale: «Добавить по адресу»."},
            {"Если не работает", "• ТВ не нашёлся — «Искать снова» или «Добавить по адресу».\n• ТВ не слушается — Настройки → «Первые шаги».\n• Samsung или LG не слушается — Настройки → «Забыть разрешения телевизоров».\n• Чёрный снимок — видео защищено от снимков."}
    };

    /** English sections, same order as RU. */
    private static final String[][] EN = {
            {"Connecting", "• The phone and the TV are on the same Wi‑Fi.\n• Settings → “First steps” walks you through it.\n• A Samsung or an LG asks for permission on its own screen."},
            {"TVs", "• “Switch” at the bottom opens the list.\n• “Search again” looks once more.\n• “Add by address” — when the TV wasn't found.\n• “Add a TV by IR” — on phones with an IR emitter."},
            {"Remote", "• “Buttons”, “Touchpad” or “Mouse”.\n• Tiles open the TV's apps; long-press to change them.\n• The phone's volume keys change the TV volume.\n• “Sleep timer” turns the TV off at the chosen time."},
            {"Videos and files", "• In YouTube or a browser: Share → “Cast to TV”.\n• “Paste copied link” → “Cast to TV”.\n• “File from this phone” — photos, videos and music."},
            {"LIVE and screenshots", "• “● LIVE” — the TV screen on the phone.\n• “Take screenshot” — a picture of the TV screen.\n• Android TV only, with debugging on: Settings → “First steps”."},
            {"Away from home", "• Install Tailscale on the phone and on the TV.\n• Add the TV by its Tailscale address: “Add by address”."},
            {"If it doesn't work", "• TV not found — “Search again” or “Add by address”.\n• The TV doesn't respond — Settings → “First steps”.\n• A Samsung or an LG doesn't respond — Settings → “Forget TV permissions”.\n• Black screenshot — the video is protected from screenshots."}
    };

    /** Shows the guide as a scrollable dialog styled like the rest of the app. */
    static void show(Activity a, Ui ui) {
        String[][] secs = L.english() ? EN : RU;               // follows the app language switch
        LinearLayout col = ui.col();
        col.setPadding(0, 0, 0, ui.dp(4));
        for (String[] s : secs) {
            TextView t = ui.text(s[0], 17, ui.fg, true);        // section title
            t.setPadding(0, ui.dp(14), 0, ui.dp(4));
            col.addView(t);
            TextView b = ui.text(s[1], 15, ui.fgA(0.75f), false); // bullet steps
            b.setLineSpacing(ui.dp(3), 1f);
            col.addView(b);
        }
        ScrollView sv = new ScrollView(a) {                     // long text: scrolls, and the button stays on screen
            @Override protected void onMeasure(int w, int h) {
                int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.6f);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        sv.addView(col);
        ui.ask(a, L.t("Как пользоваться"), null, sv, new String[]{L.t("Понятно")}, new Runnable[]{null});
    }
}
