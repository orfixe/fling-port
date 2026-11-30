// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

/// Port: Russian for Settings → Panel layout and the pinned remote (PanelLayoutUI.swift);
/// wording of desktop fling_layout.py and fling_pin.py.
enum LayoutRU {
    static let exact: [String: String] = [
        "Panel layout": "Вид панели",
        "Preset": "Шаблон",
        "Classic": "Классический",
        "Compact": "Компактный",
        "Big keys": "Крупные кнопки",
        "Your own": "Свой",
        "Blocks": "Блоки",
        "Now playing and casting": "Что играет и трансляция",
        "On the TV": "На телевизоре",
        "Apps": "Приложения",
        "Arrows and modes": "Стрелки и режимы",
        "Volume": "Громкость",
        "Keyboard": "Клавиатура",
        "Up": "Выше",
        "Down": "Ниже",
        "Tiles per row": "Плиток в ряд",
        "Auto": "Авто",
        "Key size": "Размер кнопок",
        "Small": "Маленькие",
        "Medium": "Средние",
        "Large": "Крупные",
        "Default": "По умолчанию",
        "Tile order: right-click a tile in the panel.": "Порядок плиток — правый клик по плитке в панели.",
        "The ADB and TV-screen blocks, the menu rows and the TV chooser always stay.":
            "Блоки ADB и «Экран ТВ», строки меню и выбор ТВ остаются всегда.",
        "Pin the remote": "Закрепить пульт",
        "Unpin the remote": "Открепить пульт",
        "Always on top": "Поверх окон",
        "Flingport — remote": "Flingport — пульт",
    ]
}
