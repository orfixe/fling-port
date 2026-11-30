// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.app.Activity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** "How to use" guide: short sections by task, each with a line on how it works underneath, in
 *  Russian and English. Button names are the ones on screen. Setting a TV up step by step is in
 *  Settings → "First steps"; here only what each step gives. */
final class Help {
    private Help() {}

    /** Russian sections: {title, body}. Body lines start with "• ". */
    private static final String[][] RU = {
            {"Подключение",
             "• Телефон и ТВ — в одной сети Wi‑Fi. Flingport сам находит Android TV, Google TV, Chromecast, Samsung, LG, Roku и другие.\n"
           + "• Настройки → «Первые шаги» проведут по подключению. Samsung и LG спросят разрешение на своём экране, Android TV покажет код.\n"
           + "• Отладка по Wi‑Fi (там же, в «Первых шагах») открывает больше: LIVE, снимки, сведения о ТВ, значки приложений на плитках и Fling Agent."},
            {"Телевизоры",
             "• «Сменить» внизу экрана — список ТВ. «Искать снова» — поиск ещё раз.\n"
           + "• «Добавить по адресу» — если ТВ не нашёлся (адрес — в настройках сети ТВ).\n"
           + "• «Добавить ТВ по ИК» — на телефонах с ИК-портом, для ТВ без сети."},
            {"Пульт",
             "• «Кнопки», «Тачпад» или «Мышь». Кнопки громкости телефона меняют громкость ТВ.\n"
           + "• Плитки открывают приложения ТВ; долгое нажатие — изменить.\n"
           + "• «+» в блоке своих кнопок добавляет кнопку: любую клавишу пульта, приложение с ТВ, свой текст или громкость на нужный уровень. Долгое нажатие на неё — переименовать, сдвинуть, убрать.\n"
           + "• Карандаш вверху — «Настроить пульт»: порядок блоков, что скрыть, плиток в ряд, размер кнопок.\n"
           + "• «Таймер сна» выключит ТВ в выбранное время."},
            {"Видео и файлы",
             "• В YouTube или браузере: «Поделиться» → «На телевизор».\n"
           + "• «Вставить ссылку из буфера» → «Отправить на ТВ».\n"
           + "• «Файл с телефона» — фото, видео и музыка, телефон раздаёт их ТВ по Wi‑Fi.\n"
           + "• Netflix, Кинопоиск и похожие так не отправить — их видео защищено. Откройте приложение плиткой."},
            {"LIVE — экран ТВ на телефоне",
             "• «● LIVE» вверху. Нужна отладка по Wi‑Fi.\n"
           + "• Мышь: касание — щелчок, ведите пальцем — курсор, два пальца — прокрутка.\n"
           + "• Удерживайте значок мыши — скорость курсора и ускорение. По умолчанию быстрый жест уводит курсор дальше, медленный — точнее.\n"
           + "• В углу — пинг до ТВ. Видео YouTube и Netflix может быть чёрным — защита от записи, меню видно.\n"
           + "• «Сделать снимок» — снимок экрана ТВ."},
            {"Fling Agent на телевизоре",
             "• Маленькое приложение Flingport на ТВ. Ставится с компьютера или с телефона: «⋯» → «Поставить Fling Agent».\n"
           + "• Держит ТВ на связи во сне — поэтому включение работает без пульта.\n"
           + "• Следит за местом, памятью, нагревом и Wi‑Fi: проблема — уведомление на ТВ. Состояние видно и в телефоне: кнопка «⋯» вверху → строка «Fling Agent»."},
            {"Вне дома",
             "• Установите Tailscale на телефон.\n"
           + "• Есть дома компьютер с Flingport — включите на нём «Настройки → Удалённый доступ → Через этот компьютер» и добавьте ТВ по адресу, который он покажет. Tailscale на ТВ тогда не нужен.\n"
           + "• Нет компьютера — поставьте Tailscale на сам ТВ и добавьте ТВ по его адресу из Tailscale: «Добавить по адресу»."},
            {"Если не работает",
             "• ТВ не нашёлся — «Искать снова» или «Добавить по адресу».\n"
           + "• ТВ не слушается — Настройки → «Первые шаги».\n"
           + "• Samsung или LG не слушается — Настройки → «Забыть разрешения телевизоров».\n"
           + "• Нет LIVE или снимков — не включена отладка по Wi‑Fi или ТВ её не разрешил.\n"
           + "• Чёрный снимок — видео защищено от снимков, не поломка.\n"
           + "• Настройки → «Отчёт для разработчика» соберёт всё нужное в один файл."}
    };

    /** English sections, same order as RU. */
    private static final String[][] EN = {
            {"Connecting",
             "• The phone and the TV are on the same Wi‑Fi. Flingport finds Android TV, Google TV, Chromecast, Samsung, LG, Roku and others.\n"
           + "• Settings → “First steps” walks you through it. A Samsung or an LG asks for permission on its own screen, an Android TV shows a code.\n"
           + "• Wi‑Fi debugging (also in “First steps”) opens up more: LIVE, screenshots, TV details, app icons on the tiles and Fling Agent."},
            {"TVs",
             "• “Switch” at the bottom opens the list. “Search again” looks once more.\n"
           + "• “Add by address” — when the TV wasn't found (the address is in the TV's network settings).\n"
           + "• “Add a TV by IR” — on phones with an IR emitter, for TVs without a network."},
            {"Remote",
             "• “Buttons”, “Touchpad” or “Mouse”. The phone's volume keys change the TV volume.\n"
           + "• Tiles open the TV's apps; long-press to change them.\n"
           + "• “+” in your own keys block adds a key: any remote key, a TV app, your text or a set volume level. Long-press it to rename, move or remove.\n"
           + "• The pencil at the top is “Arrange the remote”: block order, what to hide, tiles per row, key size.\n"
           + "• “Sleep timer” turns the TV off at the chosen time."},
            {"Videos and files",
             "• In YouTube or a browser: Share → “Cast to TV”.\n"
           + "• “Paste copied link” → “Cast to TV”.\n"
           + "• “File from this phone” — photos, videos and music; the phone serves them to the TV over Wi‑Fi.\n"
           + "• Netflix and the like can't go this way — their video is protected. Open the app with its tile."},
            {"LIVE — the TV's screen on the phone",
             "• “● LIVE” at the top. Needs Wi‑Fi debugging.\n"
           + "• Mouse: tap to click, slide a finger to move the cursor, two fingers to scroll.\n"
           + "• Hold the mouse key for cursor speed and acceleration. By default a quick swipe takes the cursor further, a slow one is more precise.\n"
           + "• The corner shows the ping to the TV. YouTube and Netflix video may be black — copy protection; menus show.\n"
           + "• “Take screenshot” — a picture of the TV screen."},
            {"Fling Agent on the TV",
             "• A small Flingport app on the TV. Installed from the computer or from the phone: “⋯” → “Install Fling Agent”.\n"
           + "• Keeps the TV reachable while it sleeps — that's why turning it on works without the remote.\n"
           + "• Watches storage, memory, heat and Wi‑Fi: a problem means a notification on the TV. The phone shows it too: the “⋯” key at the top → the “Fling Agent” line."},
            {"Away from home",
             "• Install Tailscale on the phone.\n"
           + "• A computer with Flingport at home? Turn on Settings → Remote access → “Through this computer” there and add the TV by the address it shows. No Tailscale on the TV needed then.\n"
           + "• No computer: put Tailscale on the TV itself and add the TV by its Tailscale address: “Add by address”."},
            {"If it doesn't work",
             "• TV not found — “Search again” or “Add by address”.\n"
           + "• The TV doesn't respond — Settings → “First steps”.\n"
           + "• A Samsung or an LG doesn't respond — Settings → “Forget TV permissions”.\n"
           + "• No LIVE or screenshots — Wi‑Fi debugging is off or the TV didn't allow it.\n"
           + "• Black screenshot — the video is protected from screenshots, not a fault.\n"
           + "• Settings → “Report for the developer” puts everything needed in one file."}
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
