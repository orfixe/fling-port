// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
import FlingKit

/// Port: Russian for the LG / Roku / Philips / Panasonic strings (FlingKit/NetTV/); wording
/// follows desktop/fling_nettv.py and the Android app.
enum NetTVRU {
    static let exact: [String: String] = [
        "LG": "LG",
        "Roku": "Roku",
        "Philips": "Philips",
        "Panasonic": "Panasonic",
        "LG · webOS": "LG · webOS",
        "Philips · JointSpace": "Philips · JointSpace",
        "Panasonic · Viera": "Panasonic · Viera",
        "Apps on this TV": "Приложения на этом ТВ",
        NetTVText.pressAllow: "Подтвердите на экране ТВ",
        NetTVText.denied: "ТВ не разрешил подключение.",
        NetTVText.noAnswer: "ТВ не отвечает — он выключен или в другой сети.",
        NetTVText.refused: "ТВ отклонил команду.",
        NetTVText.noText: "Этот ТВ не принимает текст по сети.",
        NetTVText.noApp: "Этого приложения нет на ТВ.",
        NetTVText.noApps: "У этого ТВ нет списка приложений по сети — откройте приложение его пультом.",
        NetTVText.noLinks: "Этот ТВ не открывает ссылки.",
        NetTVText.noWake: "Этот ТВ не включается по сети.",
        NetTVText.noMAC: "Не знаю MAC-адрес ТВ — включите его один раз пультом, чтобы Flingport его запомнил.",
        NetTVText.notAnIP: "Это не похоже на IP-адрес (пример: 192.168.1.50).",
        "Add TV by IP…": "Добавить ТВ по IP…",
        "Forget a TV": "Забыть ТВ",
        "The TV's IP address (Settings → Network on the TV):": "IP-адрес телевизора (Настройки → Сеть на ТВ):",
    ]

    static let patterns: [(NSRegularExpression, String)] = [
        (#"^(LG|Roku|Philips|Panasonic) · not allowed on the TV$"#, "$1 · ТВ не разрешил подключение"),
        (#"^(LG|Roku|Philips|Panasonic) · the TV doesn't answer$"#, "$1 · ТВ не отвечает"),
        (#"^No Samsung, LG, Roku, Philips or Panasonic answers at (.+)\. Google TV and Chromecast are found on the network by themselves\.$"#,
         "По адресу $1 не отвечает ни Samsung, ни LG, Roku, Philips или Panasonic. Google TV и Chromecast находятся в сети сами."),
    ].map { (try! NSRegularExpression(pattern: $0.0), $0.1) }
}
