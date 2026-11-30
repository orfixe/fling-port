// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
import FlingKit

/// Port: Russian for the TV helper (Fling Agent, the TV's app names and icons, dimming);
/// wording follows desktop/fling_remote.py and fling_tvagent.py.
enum TVHelperRU {
    static let exact: [String: String] = [
        "TV helper": "Помощник на ТВ",
        "Install it": "Поставить",
        "Without it": "Без помощника",
        "Shows the names and icons of the TV's apps. Flingport installs Fling Agent on the TV over ADB; it also opens apps and dims the picture.":
            "Показывает названия и иконки приложений ТВ. Flingport ставит на ТВ Fling Agent по ADB; он же открывает приложения и затемняет картинку.",
        "Add an app from the TV": "Добавить приложение с ТВ",
        "Every app on the TV has a tile already": "Все приложения с ТВ уже на плитках",
        "Dimming": "Затемнение",
        "Dims the picture with a black layer over it. The TV's backlight stays as it is.":
            "Затемняет картинку чёрным слоем поверх неё. Подсветку ТВ это не меняет.",
        TVHelperText.dimNeedsAgent: "Затемнение работает через Fling Agent на ТВ — нужен ADB.",
        TVHelperText.noOverlay: "ТВ не разрешил Fling Agent рисовать поверх приложений.",
    ]

    static let patterns: [(NSRegularExpression, String)] = [
        (#"^(.+) isn't installed on the TV\.$"#, "$1 не установлено на ТВ."),
        (#"^Fling Agent didn't install: (.*)$"#, "Fling Agent не установился: $1"),
    ].map { (try! NSRegularExpression(pattern: $0.0, options: [.dotMatchesLineSeparators]), $0.1) }
}
