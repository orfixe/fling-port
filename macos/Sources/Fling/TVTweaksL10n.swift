// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

/// Port: Russian for Optimise TV (TVTweaksWindow.swift); the same wording as desktop
/// fling_tvtweaks.py (its English is fling_app.py's table).
enum TVTweaksRU {
    static let exact: [String: String] = [
        "Optimise TV…": "Оптимизация ТВ…",
        "Optimise TV": "Оптимизация ТВ",
        "Flingport — optimise TV": "Flingport — оптимизация ТВ",
        "Warning": "Внимание",
        TweakWords.disclaimer: "Все изменения вы вносите на свой риск. Flingport и его авторы не несут ответственности за последствия любых ваших действий с телевизором, включая сбои в работе и потерю функций.",
        TweakWords.warning: "Flingport не проверялся на этом ТВ, возможны сбои. Любое изменение отменяет кнопка «Вернуть всё».",
        TweakWords.onlyDisables: "Flingport только отключает приложения (pm disable-user): ничего не удаляет и не стирает данные. Отключается только то, что вы выберете.",
        TweakWords.fireOS: "Это Fire OS (Amazon), а не Google TV. Часть служб Amazon защищена и не отключится, а обновление Fire OS может включить отключённое обратно.",
        "Check TV": "Проверить ТВ",
        "Restore all": "Вернуть всё",
        "Disable selected": "Отключить выбранное",
        "Yes, disable": "Да, отключить",
        "Show": "Показать",
        "Safe": "Безопасно",
        "Caution": "Осторожно",
        "Expert": "Для опытных",
        "Ads, promos, telemetry and demo modes: what you use keeps working.":
            "Реклама, промо, телеметрия и демо-режимы: то, чем вы пользуетесь, продолжит работать.",
        "Some feature goes away — the description says which.": "Какая функция пропадёт, сказано в описании.",
        "System parts some TVs rely on. Only if you know what you are doing.":
            "Системные части, на которые опираются некоторые ТВ. Только если понимаете, что делаете.",
        "disabled by Flingport": "отключено Flingport",
        "already off": "уже отключено",
        "changed by Flingport": "изменено Flingport",
        "already 0.5": "уже 0,5",
        "Faster animations (×0.5)": "Анимации быстрее (×0,5)",
        "Window, transition and UI animations take half as long. Now: ":
            "Окна, переходы и анимации интерфейса в два раза короче. Сейчас: ",
        ". Flingport keeps the old values and puts them back with “Restore all”.":
            ". Прежние значения Flingport запомнит и вернёт кнопкой «Вернуть всё».",
        "windows": "окна",
        "transitions": "переходы",
        "animator": "анимации",
        "No TV chosen — choose one in Flingport's panel.": "Телевизор не выбран — выберите его в панели Flingport.",
        "ADB to this TV isn't connected. Connect it in the panel's ADB block, then press “Check TV”.":
            "ADB к этому ТВ не подключён. Подключите его в блоке ADB в панели и нажмите «Проверить ТВ».",
        "Looking at what's installed on the TV…": "Смотрю, что установлено на ТВ…",
        "The TV didn't answer: ": "ТВ не ответил: ",
        "Unknown TV": "Неизвестный ТВ",
        "Profiles: ": "Профили: ",
        "After a firmware update the TV may turn apps back on — disable them again.":
            "После обновления прошивки ТВ может включить приложения обратно — отключите их снова.",
        "Found on the TV: {n}, still on: {on}. Nothing is ticked — choose what to disable.":
            "Найдено на ТВ: {n}, из них включено: {on}. Ничего не отмечено — выберите сами.",
        "This TV has none of the apps on Flingport's lists — nothing to clean up.":
            "На этом ТВ нет приложений из списков Flingport — чистить нечего.",
        "Faster interface": "Ускорение интерфейса",
        "Another TV is chosen — press “Check TV”.": "Выбран другой телевизор — нажмите «Проверить ТВ».",
        "Nothing selected.": "Ничего не выбрано.",
        "…and {n} more": "…и ещё {n}",
        "Disable on “{tv}”: {n}?": "Отключить на «{tv}»: {n}?",
        "waiting…": "ждёт…",
        "Disabling {i} of {n}: {pkg}…": "Отключаю {i} из {n}: {pkg}…",
        "✓ disabled": "✓ отключено",
        "✓ enabled": "✓ включено",
        "✗ failed": "✗ не вышло",
        "Disabled: {ok} of {n}.": "Отключено: {ok} из {n}.",
        "Animations: 0.5.": "Анимации: 0,5.",
        "Animations: failed.": "Анимации: не вышло.",
        "Animations: as before.": "Анимации: как было.",
        "If something misbehaves, press “Restore all”.": "Если что-то работает не так — нажмите «Вернуть всё».",
        "Not everything worked — see below.": "Выполнено не всё — подробности ниже.",
        "Done.": "Готово.",
        "Failed:": "Не вышло:",
        "Flingport hasn't changed anything on this TV.": "Flingport ничего не менял на этом ТВ.",
        "Turn back on everything Flingport changed on “{tv}” ({n})?":
            "Включить обратно всё, что Flingport изменил на «{tv}» ({n})?",
        "Enabling {i} of {n}: {pkg}…": "Включаю {i} из {n}: {pkg}…",
        "Turned back on: {ok} of {n}.": "Включено обратно: {ok} из {n}.",
        "tv-cleanup.json is missing from this Flingport": "В этой сборке Flingport нет tv-cleanup.json",
    ]
}
