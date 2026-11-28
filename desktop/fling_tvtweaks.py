# SPDX-License-Identifier: MIT
"""TV cleanup: switch off the maker's ad, promo and telemetry preinstalls on an Android TV /
Google TV, reversibly, only when the user asks.

What Fling does here, and nothing else:
  - looks (read-only): `getprop`, `settings get`, `pm list packages`, `pm list packages -d` and
    which apps answer the Home button, then offers only the packages from the lists below that
    are actually installed on this TV — never a launcher that is Home, the keyboard in use, or
    anything in PROTECTED;
  - switches off: `pm disable-user --user 0 <pkg>`, one package per command, the name checked
    against PKG_RE and against these lists. Never uninstall, never `pm clear`;
  - remembers every change in fling.json under the TV ("tv_tweaks" → TV key), so "Restore all"
    turns exactly those back on with `pm enable --user 0 <pkg>` (`cmd package install-existing`
    when the package went missing for the user);
  - optional: window / transition / animator animation scales 0.5, the old values kept and put back.

The lists are curated from public sources (each entry names its own): Universal Android
Debloater Next Generation's package list and removal levels, CleanYourTV's per-TV lists
(Gathin23/cleanyourtv, MIT, tested on real sets), the Android TV Debloat Toolkit and
owners' write-ups. Risk here: safe (ads, promos, telemetry, demo modes — nothing a person
uses stops working), caution (a feature goes away: it says which), expert (system pieces
some TVs lean on; collapsed and red in the window). See docs/tv-cleanup.md.

Everything that talks to the TV runs on State.bg (off the UI thread) through fling_app's
adb_cmd; tests swap ADB / ADB_READY for fakes.
"""
from __future__ import annotations

import re
import time
from dataclasses import dataclass, field
from typing import Callable

# ================================================================ sources

CYT_COMMIT = "8672e68e8a24c1258e4662cd11daa4ed13795dad"


def _cyt(profile: str) -> str:
    return f"https://github.com/Gathin23/cleanyourtv/blob/{CYT_COMMIT}/examples/{profile}/debloat.txt"


SOURCES: dict[str, tuple[str, str]] = {   # key → (short name, URL)
    "uad": ("UAD-ng", "https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation"
                      "/blob/main/resources/assets/uad_lists.json"),
    "cyt": ("CleanYourTV", f"https://github.com/Gathin23/cleanyourtv/tree/{CYT_COMMIT}/examples"),
    "cyt-mibox2": ("CleanYourTV: Mi Box S 2", _cyt("xiaomi-mi-box-s-2nd-gen")),
    "cyt-mibox": ("CleanYourTV: Mi Box S", _cyt("xiaomi-mi-box-s")),
    "cyt-mitv": ("CleanYourTV: Mi TV", _cyt("xiaomi-mitv-axfr0")),
    "cyt-ccgtv": ("CleanYourTV: Chromecast GTV", _cyt("google-chromecast-gtv-4k")),
    "cyt-streamer": ("CleanYourTV: Google TV Streamer", _cyt("google-tv-streamer-4k-kirkwood")),
    "cyt-sony": ("CleanYourTV: BRAVIA XR A80J", _cyt("sony-xr-65a80j")),
    "cyt-sony2": ("CleanYourTV: BRAVIA VH21", _cyt("sony-bravia-4k-vh21")),
    "cyt-tcl": ("CleanYourTV: TCL C7K", _cyt("tcl-65c7k-google-tv")),
    "cyt-tcl2": ("CleanYourTV: TCL C725", _cyt("tcl-55c725")),
    "cyt-philips": ("CleanYourTV: Philips OLED807", _cyt("philips-65oled807")),
    "cyt-philips2": ("CleanYourTV: Philips Google TV", _cyt("philips-google-tv-ta1")),
    "cyt-sharp": ("CleanYourTV: SHARP AQUOS", _cyt("sharp-aquos-tve23a")),
    "cyt-shield": ("CleanYourTV: SHIELD TV 2019", _cyt("nvidia-shield-tv-2019")),
    "cyt-fire": ("CleanYourTV: Fire TV Stick 4K Max", _cyt("amazon-fire-tv-stick-4k-max-2023")),
    "atvdt": ("Android TV Debloat Toolkit", "https://github.com/seun-novodev/android-tv-debloat-toolkit"),
    "mitv-blog": ("Minimal Mi TV launcher", "https://bhupixb.github.io/blog/11-minimal-mitv-launcher/"),
    "aosp-ads": ("source.android.com", "https://source.android.com/docs/core/ota/modular-system/adservices"),
    "aosp-odp": ("source.android.com",
                 "https://source.android.com/docs/core/ota/modular-system/ondevicepersonalization"),
    "devopts": ("developer.android.com", "https://developer.android.com/studio/debug/dev-options"),
}

# ================================================================ the lists

RISKS = ("safe", "caution", "expert")


@dataclass(frozen=True)
class Tweak:
    pkg: str            # exact package, or "prefix.*" for a family (android.autoinstalls.config.*)
    vendor: str         # VENDORS key
    risk: str           # safe | caution | expert
    name: str           # what people call it
    ru: str             # what it does and what stops working without it
    en: str
    src: tuple[str, ...]

    def desc(self, en: bool) -> str:
        return self.en if en else self.ru

    def matches(self, pkg: str) -> bool:
        if self.pkg.endswith(".*"):
            return pkg.startswith(self.pkg[:-1]) and len(pkg) > len(self.pkg) - 1
        return pkg == self.pkg


def _t(vendor: str, risk: str, pkg: str, name: str, ru: str, en: str, *src: str) -> Tweak:
    return Tweak(pkg, vendor, risk, name, ru, en, tuple(src))


# What Fling never offers and never switches off, whatever a list says: the system itself,
# Home, setup, the keyboard, the remote, Play, network / Bluetooth / HDMI / tuner, DRM, Cast
# (Fling itself casts through it), Fire OS's own core, and Fling's own TV apps.
PROTECTED = frozenset({
    "android", "com.android.systemui", "com.android.settings", "com.android.tv.settings",
    "com.android.shell", "com.android.phone", "com.android.bluetooth", "com.android.se",
    "com.android.vending", "com.google.android.gms", "com.google.android.gsf",
    "com.google.android.packageinstaller", "com.android.packageinstaller",
    "com.google.android.permissioncontroller", "com.android.permissioncontroller",
    "com.google.android.ext.services", "com.android.ext.services", "com.android.location.fused",
    "com.android.keychain", "com.android.externalstorage", "com.android.mtp", "com.android.wifi.dialog",
    "com.android.tv.frameworkpackagestubs", "com.google.android.tv.frameworkpackagestubs",
    "com.google.android.webview", "com.android.webview", "com.google.android.modulemetadata",
    "com.google.android.tv.remote.service", "com.google.android.tv.remote",
    "com.google.android.apps.mediashell", "com.google.android.gms.cast.receiver",
    "com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher",
    "com.google.android.leanbacklauncher", "com.google.android.tungsten.setupwraith",
    "com.google.android.tv.axel", "com.google.android.tv.dfuservice", "com.google.android.speech.pumpkin",
    "com.google.android.tv.setupwraith", "com.android.tv", "com.android.tv.settings.overlay",
    "com.google.android.youtube.tv",
    # vendors: launchers, inputs, remotes, setup, framework
    "com.mitv.tvhome", "mitv.service", "com.mi.bluetooth", "com.xiaomi.bluetooth", "com.xiaomi.mitv.res",
    "com.xiaomi.gtv.settings", "com.xiaomi.mitv.settings",
    "com.tcl.tv", "com.tcl.tvinput", "com.tcl.suspension", "com.tcl.autopair", "com.tcl.tcl_bt_rcu_service",
    "com.tcl.initsetup", "com.tcl.framework.custom", "com.tcl.android.launcher", "com.tcl.cyberui",
    "com.tcl.inputmethod.international", "com.tcl.keycustomfunctionservice",
    "com.sony.dtv.tvx", "com.sony.dtv.systemupdate", "com.sony.dtv.tvlauncher",
    "com.nvidia.shield.remote.server", "com.nvidia.shield.ask", "com.nvidia.benchmarkblocker",
    "com.amazon.tv.launcher", "com.amazon.tv.oobe", "com.amazon.device.software.ota",
    "com.amazon.device.software.ota.override", "com.amazon.tcomm", "com.amazon.tcomm.client",
    "com.amazon.whisperlink.core.android", "com.amazon.tv.settings", "com.amazon.tv.settings.v2",
    "com.amazon.vizzini", "com.amazon.tv.inputpreference.service", "com.amazon.device.crashmanager",
    "com.amazon.device.logmanager", "com.amazon.device.metrics", "com.fireos.usagestats.proxy",
    "org.droidtv.playtv", "org.droidtv.settings", "org.droidtv.nettv_launcherapp",
})
PROTECTED_PREFIXES = (
    "com.android.providers.", "com.google.android.inputmethod", "com.android.inputmethod",
    "com.android.networkstack", "com.google.android.networkstack", "com.android.server.",
    "com.droidlogic", "com.mediatek.tv", "com.mediatek.wwtv", "com.mediatek.dtv",
    "com.android.tv.overlay", "com.google.android.overlay", "com.nvidia.shieldtech",
    "app.fling.", "com.android.cts.",
)

_A, _X, _TC, _S, _P, _SH, _N, _F_ = "android", "xiaomi", "tcl", "sony", "philips", "sharp", "nvidia", "amazon"
SAFE, CAUTION, EXPERT = RISKS

TWEAKS: list[Tweak] = [
    # ---------------------------------------------------------------- Android TV / Google TV (any maker)
    _t(_A, SAFE, "com.google.android.feedback", "Google Feedback",
       "Отправляет в Google отзывы и отчёты о сбоях приложений. Без него пропадёт только форма «Отправить отзыв».",
       "Sends feedback and app crash reports to Google. Only the “Send feedback” form goes away.",
       "uad", "cyt-ccgtv"),
    _t(_A, SAFE, "com.android.tv.feedbackconsent", "Feedback consent",
       "Окно согласия на отправку отзывов и диагностики. Ничего видимого не ломает.",
       "The consent dialog for sending feedback and diagnostics. Nothing visible breaks.",
       "cyt-ccgtv", "cyt-sharp"),
    _t(_A, SAFE, "com.google.android.tv.bugreportsender", "Bug report sender",
       "Отправляет отчёты об ошибках системы. Нужен только если об этом попросит поддержка.",
       "Uploads system bug reports. Only needed if support asks for one.",
       "uad", "cyt-mibox"),
    _t(_A, SAFE, "com.google.android.apps.tv.netoscope", "Connectivity diagnostics",
       "Диагностика сети с отчётами в Google. Сеть работает и без него.",
       "Network diagnostics that report to Google. The network works without it.",
       "uad", "cyt-ccgtv"),
    _t(_A, SAFE, "com.android.adservices.api", "Android AdServices",
       "Рекламные службы Privacy Sandbox (рекламные темы и измерение рекламы). Android может не дать "
       "отключить системный модуль — тогда Fling покажет ошибку, это не страшно.",
       "Privacy Sandbox ad services (ad topics, ad measurement). Android may refuse to disable this "
       "system module; Fling then shows the error, which is harmless.",
       "uad", "aosp-ads", "cyt-sharp"),
    _t(_A, SAFE, "com.android.ext.adservices.api", "Android AdServices (ext)",
       "Вторая часть рекламных служб Privacy Sandbox (Android 14).",
       "The second part of the Privacy Sandbox ad services (Android 14).", "uad", "aosp-ads"),
    _t(_A, SAFE, "com.google.android.adservices.api", "Google AdServices",
       "Рекламные службы Privacy Sandbox в сборке Google.",
       "Privacy Sandbox ad services, Google's build.", "uad", "aosp-ads", "cyt-ccgtv"),
    _t(_A, SAFE, "com.google.android.ext.adservices.api", "Google AdServices (ext)",
       "Вторая часть рекламных служб Privacy Sandbox в сборке Google.",
       "The second part of Google's Privacy Sandbox ad services.", "cyt-ccgtv", "cyt-streamer"),
    _t(_A, SAFE, "com.android.ondevicepersonalization.services", "On-device personalization",
       "Персонализация рекламы на самом устройстве (часть Privacy Sandbox).",
       "On-device ad personalization (part of the Privacy Sandbox).", "uad", "aosp-odp", "cyt-sharp"),
    _t(_A, SAFE, "com.google.android.ondevicepersonalization.services", "On-device personalization (Google)",
       "Персонализация рекламы на устройстве, сборка Google.",
       "On-device ad personalization, Google's build.", "uad", "aosp-odp", "cyt-ccgtv"),
    _t(_A, SAFE, "com.android.federatedcompute.services", "Federated compute",
       "Обучение моделей на данных об использовании устройства (для персонализации).",
       "Trains models on how the device is used (for personalization).", "uad", "aosp-odp", "cyt-sharp"),
    _t(_A, SAFE, "com.google.android.federatedcompute", "Federated compute (Google)",
       "То же, сборка Google.", "The same, Google's build.", "uad", "cyt-ccgtv"),
    _t(_A, SAFE, "android.autoinstalls.config.*", "Partner auto-installs",
       "Список приложений партнёров, которые Google Play сам доустанавливает на этот ТВ. После отключения "
       "Play перестанет ставить их сам; уже установленные останутся.",
       "The list of partner apps Google Play installs on this TV by itself. Once off, Play stops "
       "installing them; apps already installed stay.", "cyt-mibox2", "cyt-tcl", "cyt-sony"),
    _t(_A, SAFE, "com.google.android.play.games", "Google Play Games",
       "Предустановленное приложение Play Игры. Игры работают без него.",
       "The preinstalled Play Games app. Games run without it.", "uad", "cyt-ccgtv"),
    _t(_A, SAFE, "com.google.android.syncadapters.calendar", "Calendar sync",
       "Синхронизация Google Календаря — на ТВ нет приложения календаря.",
       "Google Calendar sync — a TV has no calendar app.", "cyt-sony", "cyt-philips"),
    _t(_A, SAFE, "com.google.android.onetimeinitializer", "One-time initializer",
       "Срабатывает один раз при первой настройке, потом не нужен.",
       "Runs once at first setup, not needed afterwards.", "cyt-shield", "cyt-philips"),
    _t(_A, SAFE, "com.android.printspooler", "Print spooler",
       "Служба печати. С ТВ никто не печатает.", "The print service. Nobody prints from a TV.",
       "uad", "cyt-ccgtv"),
    _t(_A, SAFE, "com.google.android.apps.nbu.smartconnect.tv", "Google data saver VPN",
       "Экономия трафика через VPN Google. Без неё интернет работает как обычно.",
       "Google's data-saver VPN. The internet works as usual without it.", "cyt-shield", "atvdt"),
    _t(_A, SAFE, "tv.samba.ssm", "Samba TV",
       "Samba TV: распознаёт, что идёт на экране (ACR), и продаёт эти данные рекламодателям.",
       "Samba TV: recognises what is on screen (ACR) and sells that data to advertisers.",
       "cyt-sony", "cyt-philips2"),
    _t(_A, SAFE, "tv.samba.ssm.ui", "Samba TV (UI)",
       "Экран настроек Samba TV.", "Samba TV's settings screen.", "cyt-sony"),
    _t(_A, SAFE, "tv.anoki.acr.anokiacroptin", "Anoki ACR",
       "Anoki: распознавание того, что на экране, для рекламы.",
       "Anoki: recognises what is on screen, for ads.", "cyt-sharp"),
    _t(_A, SAFE, "tv.anoki.acr.controller", "Anoki ACR controller",
       "Служба распознавания контента Anoki.", "Anoki's content recognition service.", "cyt"),
    _t(_A, SAFE, "tv.alphonso.alphonso_eula", "Alphonso",
       "Рекламный трекер Alphonso: читает статистику использования приложений.",
       "Alphonso ad tracking: reads app usage stats.", "cyt-mibox"),
    _t(_A, SAFE, "tv.inscape.tvclient.inscapeacr", "Inscape ACR",
       "Inscape: распознавание того, что на экране, для рекламы.",
       "Inscape: recognises what is on screen, for ads.", "cyt"),
    _t(_A, SAFE, "fusion.android.tv.demo", "Store demo mode",
       "Демо-режим для витрины магазина.", "The shop-window demo mode.", "cyt-sharp"),
    _t(_A, SAFE, "com.amazon.amazonvideo.livingroom", "Prime Video",
       "Предустановленный Prime Video. Отключайте, если не пользуетесь; некоторые прошивки включают его обратно.",
       "The preinstalled Prime Video. Disable it if unused; some firmware turns it back on.",
       "uad", "cyt-mibox2"),
    _t(_A, CAUTION, "com.google.android.videos", "Google TV (movies)",
       "Магазин фильмов Google TV / Play Фильмы. Пропадёт доступ к купленным в нём фильмам и вкладка магазина.",
       "Google TV / Play Movies store. Films bought there and the store tab go away.",
       "uad", "cyt-sony2", "cyt-ccgtv"),
    _t(_A, CAUTION, "com.google.android.youtube.tvmusic", "YouTube Music",
       "Предустановленный YouTube Music. Отключайте, если не слушаете музыку на ТВ.",
       "The preinstalled YouTube Music. Disable it if you don't play music on the TV.", "uad", "mitv-blog"),
    _t(_A, CAUTION, "com.netflix.ninja", "Netflix",
       "Предустановленный Netflix. Кнопка Netflix на пульте перестанет работать.",
       "The preinstalled Netflix. The remote's Netflix button stops working.", "atvdt", "cyt-philips"),
    _t(_A, CAUTION, "com.google.android.partnersetup", "Google Partner Setup",
       "Партнёрские настройки и учёт установок (RLZ). Иногда работает в фоне.",
       "Partner customisations and install attribution (RLZ). Sometimes runs in the background.",
       "uad", "cyt-mibox2", "cyt-sony"),
    _t(_A, CAUTION, "com.google.android.apps.tv.dreamx", "Ambient mode",
       "Заставка Google TV с фото и подсказками (~190 МБ памяти). Без неё ТВ покажет простую заставку.",
       "Google TV's screensaver with photos and tips (~190 MB). The TV falls back to a basic screensaver.",
       "uad", "cyt-ccgtv", "cyt-philips2"),
    _t(_A, CAUTION, "com.google.android.backdrop", "Backdrop screensaver",
       "Заставка Android TV с фотографиями. Без неё заставка станет простой.",
       "Android TV's photo screensaver. The screensaver becomes a basic one.", "uad", "cyt-ccgtv"),
    _t(_A, CAUTION, "com.google.android.marvin.talkback", "TalkBack",
       "Экранный диктор для незрячих. Не отключайте, если им кто-то пользуется.",
       "The screen reader for blind users. Keep it if anyone relies on it.", "uad", "cyt-ccgtv"),
    _t(_A, CAUTION, "com.google.android.tts", "Google text-to-speech",
       "Синтез речи Google: без него TalkBack и чтение вслух замолчат.",
       "Google's speech engine: TalkBack and read-aloud go silent without it.", "cyt-sony2", "cyt-sharp"),
    _t(_A, CAUTION, "com.google.android.tv.remotecontrol.logging", "Remote usage logging",
       "Журнал использования пульта (Chromecast, Google TV Streamer). Пульт работает и без него.",
       "Logs how the remote is used (Chromecast, Google TV Streamer). The remote works without it.",
       "cyt-ccgtv", "cyt-streamer", "uad"),
    _t(_A, CAUTION, "com.google.android.leanbacklauncher.recommendations", "Launcher recommendations",
       "Рекомендации для строк старого главного экрана Android TV.",
       "Recommendations for the old Android TV home screen rows.", "atvdt", "mitv-blog"),
    _t(_A, CAUTION, "com.google.android.sss.authbridge", "Set up from phone",
       "Помощник «настроить ТВ с телефона». После первой настройки не нужен.",
       "The “set up with your phone” helper. Not needed after first setup.", "cyt-philips"),
    _t(_A, EXPERT, "com.google.android.tvrecommendations", "Android TV Core Services",
       "Рекомендации главного экрана. На некоторых ТВ от этой службы зависят строки и уведомления "
       "главного экрана — после отключения главный экран может вести себя странно.",
       "Home screen recommendations. On some TVs the home screen rows and notifications depend on it — "
       "the home screen may misbehave without it.", "uad", "atvdt", "cyt-mibox"),
    _t(_A, EXPERT, "com.google.android.katniss", "Google Assistant / voice search",
       "Голосовой Ассистент и поиск (~230 МБ памяти). Кнопка микрофона и поиск на главном экране перестанут работать.",
       "Voice Assistant and search (~230 MB). The mic button and home-screen search stop working.",
       "uad", "cyt-philips2", "cyt-tcl"),
    _t(_A, EXPERT, "com.google.android.tv", "Live Channels",
       "Приложение «Live Channels». На ТВ с антенной или кабелем не трогайте — может пропасть эфирное ТВ.",
       "The Live Channels app. Leave it on a TV with antenna or cable — broadcast TV may go away.",
       "uad", "cyt-shield", "cyt-mibox"),

    # ---------------------------------------------------------------- Xiaomi (Mi Box, Mi TV Stick, Mi TV / PatchWall)
    _t(_X, SAFE, "com.miui.tv.analytics", "Mi Analytics",
       "Аналитика Xiaomi: читает журналы и статистику приложений и отправляет их.",
       "Xiaomi analytics: reads logs and app usage and sends them.", "uad", "cyt-mibox", "cyt-mibox2"),
    _t(_X, SAFE, "com.xiaomi.statistic", "Xiaomi statistics",
       "Отправка статистики использования в Xiaomi.", "Uploads usage statistics to Xiaomi.",
       "cyt-mibox2", "cyt-mitv"),
    _t(_X, SAFE, "com.miui.analytics", "MIUI Analytics",
       "Аналитика MIUI.", "MIUI analytics.", "cyt"),
    _t(_X, SAFE, "com.mitv.tvhome.oemtab", "Xiaomi ad row",
       "Рекламная строка Xiaomi на главном экране.", "Xiaomi's ad row on the home screen.", "cyt-mibox2"),
    _t(_X, SAFE, "com.mitv.tvhome.michannel", "Mi Channel",
       "Строки рекомендаций Mi Channel на главном экране.", "Mi Channel recommendation rows on the home screen.",
       "uad", "cyt-mibox"),
    _t(_X, SAFE, "com.mitv.tvhome.mitvplus", "Xiaomi TV+",
       "Бесплатные каналы Xiaomi TV+ с рекламой. Кнопка Xiaomi TV+ на пульте перестанет работать.",
       "Xiaomi TV+ ad-funded channels. The remote's Xiaomi TV+ button stops working.",
       "cyt-mibox2", "mitv-blog"),
    _t(_X, SAFE, "com.xiaomi.mitv.handbook", "Mi TV handbook",
       "Встроенное руководство пользователя.", "The built-in user manual.", "cyt"),
    _t(_X, SAFE, "com.xiaomi.mitv.manualhelp", "Mi TV manual",
       "Справка по ТВ.", "TV help pages.", "cyt"),
    _t(_X, SAFE, "com.mitv.shoplugin", "Mi shop plugin",
       "Магазин Xiaomi на главном экране.", "Xiaomi's shop on the home screen.", "cyt"),
    _t(_X, SAFE, "com.xiaomi.mitv.shop", "Mi shop",
       "Магазин Xiaomi.", "Xiaomi's shop.", "cyt"),
    _t(_X, CAUTION, "com.mitv.tvhome.atv", "PatchWall",
       "Оболочка PatchWall с рекомендациями Xiaomi. Если PatchWall у вас главный экран, Fling её не предложит.",
       "Xiaomi's PatchWall with its recommendations. If PatchWall is your home screen, Fling won't offer it.",
       "uad", "cyt-mibox2", "mitv-blog"),
    _t(_X, CAUTION, "com.xm.webcontent", "Xiaomi web content",
       "Веб-промо Xiaomi. По данным UAD-ng через него же идут некоторые сообщения вроде «Устанавливается приложение».",
       "Xiaomi web promos. UAD-ng says some messages like “App installing” go through it too.",
       "uad", "cyt-mibox2", "mitv-blog"),
    _t(_X, CAUTION, "com.xiaomo.tv.milegal", "Xiaomi legal",
       "Юридические тексты и согласия Xiaomi.", "Xiaomi's legal texts and consents.", "cyt-mitv"),
    _t(_X, CAUTION, "com.xiaomi.mitv.tvmanager", "Mi TV Manager",
       "«Менеджер» Xiaomi: очистка и ускорение. Свой — после отключения его плитка пропадёт.",
       "Xiaomi's cleaner / booster. Its tile goes away.", "cyt-mitv", "mitv-blog"),
    _t(_X, CAUTION, "com.xiaomi.mitv.tvpush.tvpushservice", "Mi push service",
       "Push-уведомления и промо от Xiaomi.", "Push messages and promos from Xiaomi.", "cyt"),
    _t(_X, CAUTION, "com.xiaomi.gamecenter.sdk.service.mibox", "Mi game center",
       "Игровой центр Xiaomi.", "Xiaomi's game centre.", "cyt"),
    _t(_X, CAUTION, "com.duokan.videodaily", "Duokan video daily",
       "Видео-рекомендации Duokan.", "Duokan video recommendations.", "cyt"),
    _t(_X, CAUTION, "com.mitv.dream", "Mi screensaver",
       "Заставка Xiaomi. ТВ перейдёт на другую заставку.", "Xiaomi's screensaver. The TV uses another one.",
       "cyt"),
    _t(_X, CAUTION, "com.mitv.download.service", "Mi download service",
       "Помощник загрузок службы обновлений Xiaomi.", "The download helper of Xiaomi's update service.",
       "uad", "cyt-mibox"),
    _t(_X, CAUTION, "com.xiaomi.android.tvsetup.partnercustomizer", "Remote shortcut buttons",
       "Кнопки Netflix / YouTube / Prime Video на пульте перестанут работать. При первой настройке "
       "доустанавливает партнёрские приложения.",
       "The remote's Netflix / YouTube / Prime Video buttons stop working. At first setup it installs "
       "partner apps.", "cyt-mibox2", "uad"),
    _t(_X, CAUTION, "com.mitv.milinkservice", "MiLink",
       "Трансляция с телефонов Xiaomi (MiLink). Chromecast работает отдельно.",
       "Casting from Xiaomi phones (MiLink). Chromecast is separate.", "uad", "cyt-mibox"),
    _t(_X, CAUTION, "com.xiaomi.mitv.smartshare", "Miracast (Smart Share)",
       "Повтор экрана по Miracast. Перестанет работать «Трансляция экрана» с телефонов и ноутбуков по Miracast.",
       "Miracast screen mirroring from phones and laptops stops working.", "cyt-mitv"),
    _t(_X, CAUTION, "com.xiaomi.wfdsinkhelperservice", "Miracast helper",
       "Помощник Miracast (Wi-Fi Display). Отключайте вместе со Smart Share.",
       "Miracast (Wi-Fi Display) helper. Goes with Smart Share.", "cyt-mitv"),
    _t(_X, CAUTION, "com.xiaomi.mimusic2", "Mi Music",
       "Музыкальный плеер Xiaomi для USB-накопителей.", "Xiaomi's music player for USB drives.",
       "cyt-mitv", "mitv-blog"),
    _t(_X, CAUTION, "com.mitv.gallery", "Mi Gallery",
       "Просмотр фото с USB-накопителей.", "Photo viewer for USB drives.", "mitv-blog"),
    _t(_X, CAUTION, "com.xiaomi.mitv.mediaexplorer", "Mi Media Explorer",
       "Проводник медиафайлов на USB. Без него встроенный просмотр флешек пропадёт.",
       "The USB media browser. Built-in USB playback goes away.", "mitv-blog"),
    _t(_X, CAUTION, "com.mitv.videoplayer", "Mi Video Player",
       "Видеоплеер Xiaomi (с рекламой Google). Им пользуются MiLink и просмотр флешек.",
       "Xiaomi's video player (with Google ads). MiLink and USB playback use it.", "uad", "cyt-mibox"),
    _t(_X, CAUTION, "com.xiaomi.amazon.alexa", "Alexa (Xiaomi)",
       "Управление ТВ через Alexa.", "TV control through Alexa.", "cyt"),
    _t(_X, EXPERT, "com.xiaomi.mitv.updateservice", "Xiaomi update service",
       "Обновления прошивки и PatchWall. Пока отключено — обновлений не будет; включите перед проверкой обновлений.",
       "Firmware and PatchWall updates. No updates while it's off; turn it on to check for one.",
       "cyt-mibox2", "cyt-mibox"),
    _t(_X, EXPERT, "com.xiaomi.tvqs.overseas", "Xiaomi log uploader",
       "По разбору CleanYourTV — загрузчик журналов и отчётов о сбоях, но отключённым не проверялся.",
       "Per CleanYourTV's look inside, a log and crash uploader — but not tested disabled.", "cyt-mibox2"),
    _t(_X, EXPERT, "com.mitv.cloudcontrol", "Xiaomi cloud control",
       "Удалённое управление настройками ТВ со стороны Xiaomi. Что именно от него зависит — не изучено.",
       "Xiaomi's remote control of TV settings. What depends on it is not well known.", "cyt"),

    # ---------------------------------------------------------------- TCL
    _t(_TC, SAFE, "com.tcl.esticker", "TCL store sticker",
       "Демо-наклейка для витрины магазина.", "The shop-window demo sticker.", "cyt-tcl", "cyt-tcl2"),
    _t(_TC, SAFE, "com.tcl.exhibit", "TCL demo mode",
       "Переключатель демо-режима для магазина.", "The shop demo-mode switcher.", "cyt-tcl"),
    _t(_TC, SAFE, "com.tcl.messagebox", "TCL MessageBox",
       "Push-сообщения и промо TCL.", "TCL's push messages and promos.", "cyt-tcl", "atvdt"),
    _t(_TC, SAFE, "com.tcl.bi", "TCL analytics",
       "Аналитика TCL.", "TCL analytics.", "cyt-tcl2"),
    _t(_TC, SAFE, "com.tcl.logkit", "TCL log kit",
       "Сбор и отправка журналов.", "Collects and uploads logs.", "cyt-tcl"),
    _t(_TC, SAFE, "com.tcl.tv.tclhome_passive", "TCL home push",
       "Подкладывает контент TCL на главный экран при загрузке.", "Pushes TCL content to the home screen at boot.",
       "cyt-tcl", "cyt-tcl2"),
    _t(_TC, SAFE, "com.tcl.overseasappshow", "TCL app ads",
       "Реклама приложений от TCL.", "TCL's app ads.", "atvdt", "cyt-tcl2"),
    _t(_TC, SAFE, "com.tcl.bootadservice", "TCL boot ads",
       "Реклама при включении ТВ.", "Ads at power-on.", "atvdt"),
    _t(_TC, SAFE, "com.tcl.screenadservice", "TCL screen ads",
       "Рекламная служба экрана TCL.", "TCL's screen ad service.", "atvdt"),
    _t(_TC, SAFE, "com.tcl.ocean.instructions", "TCL e-manual",
       "Электронное руководство.", "The e-manual.", "cyt-tcl", "cyt-tcl2"),
    _t(_TC, SAFE, "com.tcl.repairguide", "TCL repair guide",
       "Справка по ремонту.", "Repair guide.", "cyt-tcl"),
    _t(_TC, CAUTION, "com.tcl.waterfall.overseas", "TCL Channel",
       "Браузер фильмов и сериалов TCL с рекомендациями.", "TCL's movie and show recommendation browser.",
       "cyt-tcl", "cyt-tcl2"),
    _t(_TC, CAUTION, "com.tcl.channelplus", "TCL Live (FAST)",
       "Бесплатные каналы TCL Live с рекламой.", "TCL Live ad-funded channels.", "cyt-tcl", "cyt-tcl2"),
    _t(_TC, CAUTION, "com.tcl.partnercustomizer", "TCL home rows",
       "Настройки TCL для строк главного экрана Google TV.", "TCL's tweaks to the Google TV home rows.",
       "cyt-tcl", "cyt-tcl2"),
    _t(_TC, CAUTION, "com.tcl.usercenter", "TCL account",
       "Вход в аккаунт TCL и напоминания о нём.", "TCL account sign-in and its nags.", "cyt-tcl", "atvdt"),
    _t(_TC, CAUTION, "com.tcl.useragreement", "TCL user agreement",
       "Пользовательское соглашение TCL.", "TCL's user agreement.", "cyt-tcl2"),
    _t(_TC, CAUTION, "com.tcl.guard", "TCL Guard",
       "«Очистка» и менеджер приложений TCL.", "TCL's cleaner and app manager.", "cyt-tcl", "atvdt"),
    _t(_TC, CAUTION, "com.tcl.tvweishi", "TCL antivirus",
       "Антивирус TCL.", "TCL's antivirus.", "atvdt"),
    _t(_TC, CAUTION, "com.tcl.smartalexa", "TCL Alexa",
       "Управление через Alexa.", "Alexa control.", "cyt-tcl"),
    _t(_TC, CAUTION, "com.tcl.interactive", "TCL TIAS",
       "Фоновая служба TCL TIAS.", "TCL's TIAS background service.", "cyt-tcl"),
    _t(_TC, CAUTION, "com.tcl.hotelmenu", "TCL hotel menu",
       "Гостиничный режим.", "Hotel mode.", "cyt-tcl"),
    _t(_TC, CAUTION, "com.tcl.ui_mediaCenter", "TCL Media Center",
       "Плеер для USB-накопителей. Без него флешки встроенным плеером не открыть.",
       "The USB media player. USB drives won't open in the built-in player.", "cyt-tcl", "cyt-tcl2"),
    _t(_TC, CAUTION, "com.tcl.gallery", "TCL Gallery",
       "Фото с USB и заставка TCL.", "USB photos and TCL's screensaver.", "cyt-tcl", "atvdt"),
    _t(_TC, CAUTION, "com.tcl.MultiScreenInteraction_TV", "TCL T-Cast",
       "Трансляция и пульт с телефона через T-Cast. Chromecast работает отдельно.",
       "Casting and phone remote through T-Cast. Chromecast is separate.", "cyt-tcl2", "atvdt"),
    _t(_TC, CAUTION, "com.tcl.appmarket2", "TCL App Market",
       "Магазин приложений TCL.", "TCL's app store.", "atvdt"),
    _t(_TC, CAUTION, "com.tcl.browser", "TCL Browser",
       "Браузер TCL.", "TCL's browser.", "atvdt"),
    _t(_TC, CAUTION, "com.tcl.notereminder", "TCL Notes",
       "Заметки и напоминания.", "Notes and reminders.", "atvdt"),
    _t(_TC, EXPERT, "com.tcl.ttvs", "TCL TCSCore",
       "Сразу и слежка Samba TV, и аналитика, и основа Alexa и T-Cast. Многие оставляют включённым.",
       "Samba TV tracking, analytics, the Alexa core and T-Cast in one. Many keep it on.", "cyt-tcl", "uad"),
    _t(_TC, EXPERT, "com.tcl.dashboard", "TCL quick settings",
       "Панель быстрых настроек (кнопка с шестерёнкой на пульте). Без неё кнопка перестанет открывать панель.",
       "The quick-settings panel (the remote's gear key). The key stops opening it.", "cyt-tcl2", "atvdt"),
    _t(_TC, EXPERT, "com.tcl.versionUpdateApp", "TCL firmware updater",
       "Обновления прошивки TCL. Пока отключено — обновлений не будет.",
       "TCL firmware updates. No updates while it's off.", "cyt-tcl2"),

    # ---------------------------------------------------------------- Sony BRAVIA
    _t(_S, SAFE, "com.sony.dtv.promos", "Sony promos",
       "Промо-предложения Sony.", "Sony's promotional offers.", "uad", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.sonyselect", "Sony Select",
       "Плитка с рекомендуемыми подписками и приложениями.", "The tile pushing subscriptions and apps.",
       "uad", "cyt-sony"),
    _t(_S, SAFE, "com.sony.dtv.smarthelp", "Sony help",
       "Справка по Smart TV.", "Smart TV help.", "uad", "cyt-sony"),
    _t(_S, SAFE, "com.sony.dtv.helpguidecontents", "Help guide contents",
       "Содержимое справки.", "Help guide contents.", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.customersupport", "Customer support tile",
       "Плитка поддержки Sony.", "Sony's support tile.", "cyt-sony", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.notificationcenter", "BRAVIA notifications",
       "Напоминания пользоваться приложениями Sony. Обычные уведомления остаются.",
       "Reminders to use Sony's apps. Other notifications stay.", "uad", "cyt-sony"),
    _t(_S, SAFE, "com.sony.dtv.demosupport", "Demo support",
       "Демо-режим для магазина.", "Shop demo mode.", "cyt-sony", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.demosystemsupport", "Demo system support",
       "Демо-режим для магазина.", "Shop demo mode.", "cyt-sony", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.multiscreendemo", "Multi-screen demo",
       "Демо для магазина.", "Shop demo.", "cyt-sony", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.demomode", "Demo mode",
       "Демо-режим для магазина.", "Shop demo mode.", "cyt"),
    _t(_S, SAFE, "com.sony.dtv.imanual", "i-Manual",
       "Встроенное руководство.", "The built-in manual.", "cyt"),
    _t(_S, SAFE, "com.sonyericsson.idd.agent", "Sony IDD agent",
       "Сбор данных об использовании для Sony.", "Usage-data agent for Sony.", "cyt-sony", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.sonybugreportsys", "Sony bug reports",
       "Отправка отчётов об ошибках в Sony.", "Sends bug reports to Sony.", "cyt-sony", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.livingfit", "Living Fit",
       "Режим «ТВ как картина». На обычную заставку не влияет.",
       "The “TV as a picture” mode. The usual screensaver is not affected.", "uad", "cyt-sony2"),
    _t(_S, SAFE, "com.sony.dtv.recapp", "Reminders viewer",
       "Просмотр напоминаний и таймеров.", "Shows reminders and timers.", "uad"),
    _t(_S, CAUTION, "com.sony.dtv.sonytab", "Sony tab",
       "Вкладка Sony на главном экране Google TV.", "Sony's tab on the Google TV home screen.",
       "cyt-sony", "cyt-sony2"),
    _t(_S, CAUTION, "com.qterics.da.product", "Qterics device agent",
       "Агент удалённой поддержки.", "Remote-support device agent.", "cyt-sony", "cyt-sony2"),
    _t(_S, CAUTION, "com.sony.dtv.da.service", "Sony remote support",
       "Сеансы удалённой поддержки Sony.", "Sony's remote-support sessions.", "cyt-sony", "cyt-sony2"),
    _t(_S, CAUTION, "com.sony.dtv.usercontext", "User context",
       "Сбор контекста пользователя, работает при загрузке.", "User-context providers, run at boot.",
       "cyt-sony2"),
    _t(_S, CAUTION, "com.sony.dtv.seeds.iot", "BRAVIA Connect / smart speakers",
       "Управление ТВ с умных колонок и из приложения Sony (включение по сети).",
       "TV control from smart speakers and Sony's phone app (remote start).", "uad", "cyt-sony2"),
    _t(_S, CAUTION, "com.sony.dtv.osat.music", "Sony Music player",
       "Музыкальный плеер для файлов.", "Music player for files.", "uad"),
    _t(_S, CAUTION, "com.sony.dtv.timers", "Sony timers",
       "Часы и таймеры Sony. На некоторых главных экранах перестанет работать кнопка таймера.",
       "Sony's clock and timers. On some home screens the timer button stops working.", "uad"),
    _t(_S, CAUTION, "com.sony.dtv.b2b.hotelmode", "Hotel mode",
       "Гостиничный режим, служба работает всегда.", "Hotel mode, an always-running service.", "cyt-sony"),
    _t(_S, CAUTION, "com.sony.dtv.b2b.noderuntime.normal", "Hotel apps runtime",
       "Node.js для гостиничных приложений.", "Node.js runtime for hotel apps.", "cyt-sony"),
    _t(_S, CAUTION, "com.sony.dtv.b2b.noderuntime.privilege", "Hotel apps runtime (privileged)",
       "Node.js для гостиничных приложений.", "Node.js runtime for hotel apps.", "cyt-sony"),
    _t(_S, CAUTION, "com.sony.dtv.gestureapp", "BRAVIA CAM gestures",
       "Жесты BRAVIA CAM. Без камеры не нужен.", "BRAVIA CAM gestures. Useless without the camera.",
       "cyt-sony", "cyt-sony2"),
    _t(_S, CAUTION, "com.sony.dtv.distancealert", "BRAVIA CAM distance alert",
       "Предупреждение «слишком близко» от BRAVIA CAM.", "BRAVIA CAM's “too close” alert.", "cyt-sony2"),
    _t(_S, CAUTION, "com.sony.dtv.sensingcamera.fwupdate", "BRAVIA CAM updater",
       "Обновления камеры BRAVIA CAM. Обновления самого ТВ — отдельно.",
       "BRAVIA CAM firmware updates. The TV's own updates are separate.", "cyt-sony2"),
    _t(_S, CAUTION, "com.uei.quicksetsdk.sony", "UEI QuickSet",
       "ИК-управление приставками и саундбарами. HDMI-CEC работает отдельно.",
       "IR control of set-top boxes and soundbars. HDMI-CEC is separate.", "cyt-sony2"),
    _t(_S, EXPERT, "com.sony.dtv.launcherxcustomizer", "Sony home config",
       "Настройки Sony для главного экрана Google TV — главный экран может измениться.",
       "Sony's config for the Google TV home — the home screen may change.", "cyt-sony"),
    _t(_S, EXPERT, "com.sony.dtv.ecodashboard", "Eco dashboard",
       "Эко-настройки. По UAD-ng без него ломаются некоторые пункты настроек.",
       "Eco settings. UAD-ng: some settings break without it.", "uad", "cyt-sony2"),
    _t(_S, EXPERT, "com.sony.dtv.hbbtvplayer", "HbbTV",
       "Красная кнопка (HbbTV) на эфирных каналах.", "The red button (HbbTV) on broadcast channels.",
       "cyt-sony"),

    # ---------------------------------------------------------------- Philips (TP Vision)
    _t(_P, SAFE, "org.droidtv.candeebug", "Philips DAC analytics",
       "Отправка аналитики TP Vision.", "TP Vision's analytics uploader.", "cyt-philips", "cyt-philips2"),
    _t(_P, SAFE, "org.droidtv.gel", "Philips metrics",
       "Сбор метрик для аналитики.", "Metrics collector for the analytics.", "cyt-philips", "cyt-philips2"),
    _t(_P, SAFE, "org.droidtv.usagelogger", "Philips usage logger",
       "Статистика загрузок и нажатий пульта.", "Boot stats and remote keypress counts.", "cyt-philips"),
    _t(_P, SAFE, "org.droidtv.customautologservice", "Philips log collector",
       "Сбор журналов TP Vision.", "TP Vision's log collector.", "cyt-philips2"),
    _t(_P, SAFE, "org.droidtv.demome", "Philips demo",
       "Демо-режим для магазина.", "Shop demo mode.", "cyt-philips2"),
    _t(_P, SAFE, "org.droidtv.android.fitness", "Fitness Buddy",
       "Предустановленное фитнес-приложение.", "The preinstalled fitness app.", "cyt-philips"),
    _t(_P, SAFE, "com.tpv.nftgallery", "NFT gallery",
       "Предустановленная NFT-галерея.", "The preinstalled NFT gallery.", "cyt-philips2"),
    _t(_P, SAFE, "com.boosteroidtv.streaming", "Boosteroid",
       "Предустановленный облачный гейминг.", "Preinstalled cloud gaming.", "cyt-philips"),
    _t(_P, CAUTION, "org.droidtv.nettvrecommender", "Top Picks row",
       "Строка «Top Picks» на главном экране.", "The “Top Picks” home row.", "cyt-philips"),
    _t(_P, CAUTION, "org.droidtv.recommendation", "Top Picks backend",
       "Основа строки «Top Picks» — отключайте после неё.", "Backend of the Top Picks row — disable it after the row.",
       "cyt-philips"),
    _t(_P, CAUTION, "org.droidtv.nettv.market", "Smart TV Collection",
       "Витрина приложений Philips.", "Philips' app storefront.", "cyt-philips"),
    _t(_P, CAUTION, "org.droidtv.nettvapps", "Gallery preload installer",
       "Доустанавливает веб-приложения витрины.", "Installs the storefront's preloaded web apps.", "cyt-philips"),
    _t(_P, CAUTION, "org.droidtv.tv.frameworklogger", "Framework logger",
       "Передаёт причины перезагрузок и записи об обновлениях в журнал Philips.",
       "Hands reboot reasons and firmware records to the Philips logger.", "cyt-philips"),
    _t(_P, CAUTION, "org.droidtv.amazonalexa", "Alexa bridge",
       "Управление ТВ через Alexa.", "TV control through Alexa.", "cyt-philips2"),
    _t(_P, CAUTION, "io.mimi.tvapp", "Mimi sound",
       "Персонализация звука Mimi.", "Mimi sound personalisation.", "cyt-philips"),
    _t(_P, CAUTION, "io.mimi.sdk.service", "Mimi service",
       "Служба Mimi.", "Mimi's service.", "cyt-philips", "cyt-philips2"),
    _t(_P, CAUTION, "com.phorus.playfi.softap", "Play-Fi helper",
       "Точка доступа для Play-Fi. Без неё не будет настройки Play-Fi колонок.",
       "Play-Fi soft access point. Play-Fi speaker setup goes away.", "cyt-philips"),

    # ---------------------------------------------------------------- SHARP
    _t(_SH, SAFE, "jp.co.sharp.av.android.storedemoapplication", "SHARP store demo",
       "Демо для магазина.", "Shop demo.", "cyt"),
    _t(_SH, SAFE, "umc.com.emanual", "E-manual",
       "Электронное руководство.", "The e-manual.", "cyt-sharp"),
    _t(_SH, SAFE, "com.sharplabs.dmt.aas.analyticsservice", "SHARP analytics",
       "Аналитика SHARP.", "SHARP analytics.", "cyt"),
    _t(_SH, SAFE, "jp.co.sharp.av.android.analyticsservice", "SHARP analytics (JP)",
       "Аналитика SHARP.", "SHARP analytics.", "cyt"),
    _t(_SH, CAUTION, "com.mediatek.android.leanbacklauncher.partnercustomizer", "SHARP partner rows",
       "Партнёрские строки SHARP на главном экране.", "SHARP partner rows for the home screen.", "cyt-sharp"),

    # ---------------------------------------------------------------- NVIDIA SHIELD
    _t(_N, SAFE, "com.nvidia.stats", "NVIDIA stats",
       "Анонимная статистика использования.", "Anonymous usage statistics.", "cyt-shield"),
    _t(_N, SAFE, "com.nvidia.feedback", "NVIDIA feedback",
       "Отчёты о сбоях и форма отзыва.", "Crash reports and the feedback form.", "cyt-shield"),
    _t(_N, SAFE, "com.nvidia.shield.registration", "Product registration",
       "Регистрация устройства.", "Product registration.", "cyt-shield"),
    _t(_N, SAFE, "com.nvidia.shield.welcome", "SHIELD welcome",
       "Промо при первом запуске.", "First-run promo.", "cyt-shield"),
    _t(_N, SAFE, "com.nvidia.factorybundling", "Bundle offers",
       "Предложения аксессуаров и бонусов.", "Accessory bundle offers.", "cyt-shield"),
    _t(_N, CAUTION, "com.nvidia.diagtools", "NVIDIA diag tools",
       "Сборщик журналов — включите обратно, если попросит поддержка NVIDIA.",
       "Log collector — turn it back on if NVIDIA support asks for logs.", "cyt-shield"),
    _t(_N, CAUTION, "com.nvidia.tegrazone3", "NVIDIA Games",
       "Приложение и строка «NVIDIA Games». GeForce NOW — отдельное приложение.",
       "The “NVIDIA Games” app and row. GeForce NOW is a separate app.", "cyt-shield"),
    _t(_N, CAUTION, "com.nvidia.shield.beta", "SHIELD beta",
       "Программа бета-тестирования.", "The beta programme.", "cyt-shield"),
    _t(_N, CAUTION, "com.nvidia.shieldbeta", "SHIELD beta (old)",
       "Программа бета-тестирования.", "The beta programme.", "cyt-shield"),
    _t(_N, EXPERT, "com.nvidia.ota", "SHIELD updates",
       "Обновления прошивки SHIELD. Пока отключено — обновлений не будет.",
       "SHIELD firmware updates. No updates while it's off.", "cyt-shield"),

    # ---------------------------------------------------------------- Amazon Fire TV (Fire OS)
    _t(_F_, SAFE, "com.amazon.sneakpeek", "Sneak Peek",
       "Спонсорские превью на главном экране.", "Sponsored “Sneak Peek” previews.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.kso.blackbird", "Launcher ad sync",
       "Синхронизация и торги рекламы для главного экрана.", "Launcher ad sync and bidding.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.hybridadidservice", "Advertising ID",
       "Служба рекламного идентификатора.", "Advertising ID service.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.tv.acr", "Fire TV ACR",
       "Распознавание того, что на экране.", "Automatic content recognition.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.ftvspatial", "Presence sensing",
       "Определение присутствия и положения в комнате.", "Presence and indoor-location sensing.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.tv.easyupgrade", "Upgrade promos",
       "Реклама «обновите свой Fire TV».", "“Upgrade your Fire TV” promos.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.tv.releasenotes", "Release notes",
       "Экран «что нового».", "The “what's new” screen.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.tmm.tutorial", "Remote tutorial",
       "Обучение работе с пультом.", "Remote tutorial.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.storm.lightning.tutorial", "Remote app tutorial",
       "Обучение приложению-пульту.", "Remote app tutorial.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.dp.logger", "DP logger",
       "Журналирование для Amazon.", "Logging for Amazon.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.wirelessmetrics.service", "Wireless metrics",
       "Метрики Wi-Fi для Amazon.", "Wi-Fi metrics for Amazon.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.perfcollection", "Performance collection",
       "Сбор данных о производительности.", "Performance data collection.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.ceviche", "Data pipelines",
       "Конвейеры сбора данных.", "Data collection pipelines.", "cyt-fire"),
    _t(_F_, SAFE, "com.amazon.device.telemetry.emitter", "Telemetry emitter",
       "Телеметрия Fire OS 8.", "Fire OS 8 telemetry.", "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.wifilocker", "Wi-Fi locker",
       "Сохраняет пароли Wi-Fi в аккаунте Amazon. Новые устройства Amazon не получат их сами.",
       "Saves Wi-Fi passwords to the Amazon account. New Amazon devices won't get them automatically.",
       "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.client.metrics.api", "Client metrics",
       "Метрики приложений Amazon.", "Amazon apps' metrics.", "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.tv.developer.dataservice", "Personalization data",
       "Данные персонализации для сторонних приложений.", "Personalization data for third-party apps.",
       "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.media.recommendations", "Recommendations",
       "Рекомендации на главном экране.", "Home screen recommendations.", "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.shoptv.client", "Amazon Shopping",
       "Покупки на Amazon с ТВ.", "Amazon Shopping on the TV.", "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.gamehub", "Luna / Game Hub",
       "Игровой хаб Amazon Luna.", "Amazon Luna game hub.", "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.hedwig", "Fire TV Channels",
       "Каналы Fire TV.", "Fire TV Channels.", "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.systemnotices", "System notices",
       "Системные объявления Amazon.", "Amazon's system notices.", "cyt-fire"),
    _t(_F_, CAUTION, "com.amazon.uxnotification", "UX notifications",
       "Всплывающие подсказки интерфейса.", "UX notification pop-ups.", "cyt-fire"),
]

# Who made the TV: props (maker, brand, model, device) and marker packages. "android" is everyone.
VENDORS: dict[str, dict] = {
    "android": {"title": "Android TV / Google TV", "props": None, "markers": ()},
    "xiaomi": {"title": "Xiaomi", "props": r"xiaomi|redmi|\bmitv|\bmibox",
               "markers": ("com.mitv.", "com.xiaomi.mitv", "com.miui.tv.")},
    "tcl": {"title": "TCL", "props": r"\btcl\b", "markers": ("com.tcl.tv", "com.tcl.esticker")},
    "sony": {"title": "Sony BRAVIA", "props": r"\bsony\b|bravia", "markers": ("com.sony.dtv.",)},
    "philips": {"title": "Philips (TP Vision)", "props": r"philips|tp ?vision|tpvision", "markers": ("org.droidtv.",)},
    "sharp": {"title": "SHARP", "props": r"\bsharp\b|aquos", "markers": ("jp.co.sharp.av.",)},
    "nvidia": {"title": "NVIDIA SHIELD", "props": r"nvidia|shield", "markers": ("com.nvidia.shield",)},
    "amazon": {"title": "Amazon Fire TV (Fire OS)", "props": r"\bamazon\b|\baft[a-z0-9]",
               "markers": ("com.amazon.tv.launcher",)},
}

# ================================================================ checks

PKG_RE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+")
ANIM_KEYS = ("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
ANIM_FAST = "0.5"
_ANIM_VAL = re.compile(r"\d{1,2}(?:\.\d{1,3})?")


def valid_pkg(pkg) -> bool:
    return isinstance(pkg, str) and len(pkg) <= 255 and bool(PKG_RE.fullmatch(pkg))


def is_protected(pkg: str, extra: set | frozenset = frozenset()) -> bool:
    return pkg in PROTECTED or pkg in extra or pkg.startswith(PROTECTED_PREFIXES)


def tweak_for(pkg: str, vendors: list[str] | None = None) -> Tweak | None:
    """The list entry that covers this package (exact names win over a family)."""
    best = None
    for t in TWEAKS:
        if (vendors is None or t.vendor in vendors) and t.matches(pkg):
            if not t.pkg.endswith(".*"):
                return t
            best = best or t
    return best


# ================================================================ reading the TV (read-only)

Run = Callable[[list, int], object]     # (adb args after `-s serial`, timeout) → CompletedProcess-like

# one fixed command line for the TV's sh (nothing from outside goes into it): key=value lines
_PROBE = "; ".join(
    [f"echo {k}=$(getprop {p})" for k, p in (
        ("maker", "ro.product.manufacturer"), ("brand", "ro.product.brand"), ("model", "ro.product.model"),
        ("device", "ro.product.device"), ("chars", "ro.build.characteristics"),
        ("android", "ro.build.version.release"), ("serial", "ro.serialno"),
        ("osname", "ro.build.version.name"))]
    + ["echo ime=$(settings get secure default_input_method)"]
    + [f"echo {k}=$(settings get global {k})" for k in ANIM_KEYS])
_HOME = "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME"


@dataclass
class Offer:
    pkg: str
    tweak: Tweak
    disabled: bool          # already off on the TV (by anyone)


@dataclass
class Detection:
    ip: str = ""
    props: dict = field(default_factory=dict)
    vendors: list = field(default_factory=list)
    fire_os: bool = False
    installed: set = field(default_factory=set)
    disabled: set = field(default_factory=set)
    protected: set = field(default_factory=set)      # Home apps, the keyboard in use (this TV)
    offers: list = field(default_factory=list)
    anim: dict = field(default_factory=dict)          # key → value ("null" = never set)
    key: str = ""
    error: str = ""

    def offer(self, pkg: str) -> Offer | None:
        return next((o for o in self.offers if o.pkg == pkg), None)

    @property
    def title(self) -> str:
        maker = self.props.get("maker") or self.props.get("brand") or ""
        model = self.props.get("model") or ""
        if maker and maker.lower() in model.lower():
            return model
        return " ".join(x for x in (maker, model) if x)


def _out(r) -> str:
    return ((getattr(r, "stdout", "") or "") + (getattr(r, "stderr", "") or "")).replace("\r", "")


def parse_kv(text: str) -> dict:
    out = {}
    for line in (text or "").replace("\r", "").splitlines():
        k, sep, v = line.partition("=")
        if sep and k.strip():
            out[k.strip()] = v.strip()
    return out


def parse_packages(text: str) -> set:
    return {l.strip()[8:] for l in (text or "").replace("\r", "").splitlines()
            if l.strip().startswith("package:") and valid_pkg(l.strip()[8:])}


def parse_home(text: str) -> set:
    """Packages of the activities that answer Home (`pkg/.Activity` lines)."""
    out = set()
    for line in (text or "").replace("\r", "").splitlines():
        m = re.fullmatch(r"\s*([A-Za-z][\w.]*)/[\w.$]+\s*", line)
        if m and valid_pkg(m.group(1)):
            out.add(m.group(1))
    return out


def match_vendors(props: dict, installed: set) -> list[str]:
    hay = " ".join(props.get(k, "") for k in ("maker", "brand", "model", "device")).lower()
    out = ["android"]
    for key, v in VENDORS.items():
        if key == "android":
            continue
        if (v["props"] and re.search(v["props"], hay)) or \
                any(p.startswith(m) for m in v["markers"] for p in installed):
            out.append(key)
    return out


def tv_key(props: dict, ip: str) -> str:
    """Where this TV's changes are kept: maker|model|serial (or the address when the TV hides it)."""
    serial = props.get("serial") or ""
    if not re.fullmatch(r"[\w.:-]{3,64}", serial):
        serial = ip
    parts = [re.sub(r"[^\w.-]+", "_", props.get(k) or "?")[:40] for k in ("maker", "model")]
    return "|".join(parts + [serial])


def build_offers(installed: set, disabled: set, vendors: list[str], protected: set) -> list[Offer]:
    offers = []
    for pkg in sorted(installed):
        if is_protected(pkg, protected):
            continue
        t = tweak_for(pkg, vendors)
        if t:
            offers.append(Offer(pkg, t, pkg in disabled))
    order = {r: i for i, r in enumerate(RISKS)}
    vorder = {v: i for i, v in enumerate(VENDORS)}
    offers.sort(key=lambda o: (order[o.tweak.risk], vorder.get(o.tweak.vendor, 99), o.pkg))
    return offers


def detect(run: Run, ip: str = "") -> Detection:
    """Read-only look at the TV: who made it, what's installed / already off, what answers Home."""
    d = Detection(ip=ip)
    r = run(["shell", _PROBE], 15)
    if getattr(r, "returncode", 1) != 0:
        d.error = _out(r).strip()[:200] or "no answer"
        return d
    kv = parse_kv(r.stdout)
    d.props = {k: kv.get(k, "") for k in ("maker", "brand", "model", "device", "chars", "android",
                                           "serial", "osname")}
    d.anim = {k: kv.get(k, "null") or "null" for k in ANIM_KEYS}
    r = run(["shell", "pm", "list", "packages"], 20)
    if getattr(r, "returncode", 1) != 0:
        d.error = _out(r).strip()[:200] or "pm list packages failed"
        return d
    d.installed = parse_packages(r.stdout)
    d.disabled = parse_packages(getattr(run(["shell", "pm", "list", "packages", "-d"], 20), "stdout", ""))
    home = run(["shell", _HOME], 15)
    d.protected = parse_home(getattr(home, "stdout", ""))
    ime = kv.get("ime", "").split("/")[0]
    if valid_pkg(ime):
        d.protected.add(ime)
    d.vendors = match_vendors(d.props, d.installed)
    d.fire_os = "amazon" in d.vendors or "fire os" in d.props.get("osname", "").lower()
    if d.fire_os and "amazon" not in d.vendors:
        d.vendors.append("amazon")
    d.key = tv_key(d.props, ip)
    d.offers = build_offers(d.installed, d.disabled, d.vendors, d.protected)
    return d


# ================================================================ changing the TV (only on request)

@dataclass
class Result:
    pkg: str
    ok: bool
    msg: str = ""


def disable_args(pkg: str) -> list[str]:
    if not valid_pkg(pkg):
        raise ValueError(f"bad package name: {pkg!r}")
    return ["shell", "pm", "disable-user", "--user", "0", pkg]


def enable_args(pkg: str) -> list[str]:
    if not valid_pkg(pkg):
        raise ValueError(f"bad package name: {pkg!r}")
    return ["shell", "pm", "enable", "--user", "0", pkg]


def install_existing_args(pkg: str) -> list[str]:
    if not valid_pkg(pkg):
        raise ValueError(f"bad package name: {pkg!r}")
    return ["shell", "cmd", "package", "install-existing", "--user", "0", pkg]


def disable(run: Run, det: Detection, pkg: str) -> Result:
    """Switch one offered package off. Refuses anything not offered for this TV."""
    if not valid_pkg(pkg):
        return Result(str(pkg)[:80], False, "bad package name")
    o = det.offer(pkg)
    if not o or is_protected(pkg, det.protected):
        return Result(pkg, False, "not offered for this TV")
    if o.disabled:
        return Result(pkg, True, "already off")
    r = run(disable_args(pkg), 20)
    out = _out(r).strip()
    ok = getattr(r, "returncode", 1) == 0 and "disabled-user" in out and "Error" not in out \
        and "Exception" not in out
    return Result(pkg, ok, out.splitlines()[-1][:200] if out else "")


def enable(run: Run, pkg: str) -> Result:
    """Turn a package Fling switched off back on (install-existing first if it went missing)."""
    if not valid_pkg(pkg):
        return Result(str(pkg)[:80], False, "bad package name")
    r = run(enable_args(pkg), 20)
    out = _out(r).strip()
    if getattr(r, "returncode", 1) == 0 and "new state: enabled" in out:
        return Result(pkg, True, out.splitlines()[-1][:200])
    r2 = run(install_existing_args(pkg), 30)
    out2 = _out(r2).strip()
    r3 = run(enable_args(pkg), 20)
    out3 = _out(r3).strip()
    ok = getattr(r3, "returncode", 1) == 0 and "new state: enabled" in out3
    return Result(pkg, ok, (out3 or out2 or out).splitlines()[-1][:200] if (out3 or out2 or out) else "")


def anim_apply_args(key: str) -> list[str]:
    if key not in ANIM_KEYS:
        raise ValueError(key)
    return ["shell", "settings", "put", "global", key, ANIM_FAST]


def anim_restore_args(key: str, old) -> list[str]:
    if key not in ANIM_KEYS:
        raise ValueError(key)
    if old in (None, "", "null"):
        return ["shell", "settings", "delete", "global", key]
    if not isinstance(old, str) or not _ANIM_VAL.fullmatch(old):
        raise ValueError(f"bad value: {old!r}")
    return ["shell", "settings", "put", "global", key, old]


def anim_apply(run: Run) -> list[Result]:
    out = []
    for k in ANIM_KEYS:
        r = run(anim_apply_args(k), 10)
        out.append(Result(k, getattr(r, "returncode", 1) == 0 and not _out(r).strip(), _out(r).strip()[:200]))
    return out


def anim_restore(run: Run, saved: dict) -> list[Result]:
    out = []
    for k in ANIM_KEYS:
        if k not in saved:
            continue
        try:
            args = anim_restore_args(k, saved[k])
        except ValueError as e:
            out.append(Result(k, False, str(e)))
            continue
        r = run(args, 10)
        msg = _out(r).strip()
        out.append(Result(k, getattr(r, "returncode", 1) == 0 and "Error" not in msg, msg[:200]))
    return out


# ================================================================ what Fling changed (fling.json)

def _book(conf: dict) -> dict:
    b = conf.get("tv_tweaks")
    if not isinstance(b, dict):
        b = conf["tv_tweaks"] = {}
    return b


def rec(conf: dict, key: str) -> dict:
    r = _book(conf).get(key)
    if not isinstance(r, dict):
        r = _book(conf)[key] = {}
    r.setdefault("pkgs", {})
    return r


def rec_add(conf: dict, det: Detection, pkgs: list[str], now: float | None = None) -> None:
    """Note the packages before they are switched off: a crash halfway still leaves a way back
    (turning on a package that was on before is harmless)."""
    r = rec(conf, det.key)
    r["model"] = det.title
    r["ip"] = det.ip
    r["serial"] = det.props.get("serial", "")
    at = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(now if now is not None else time.time()))
    for p in pkgs:
        if valid_pkg(p) and p not in r["pkgs"]:
            r["pkgs"][p] = {"at": at, "prev": "enabled"}


def rec_drop(conf: dict, key: str, pkgs) -> None:
    r = _book(conf).get(key)
    if not isinstance(r, dict):
        return
    for p in pkgs:
        (r.get("pkgs") or {}).pop(p, None)
    rec_prune(conf, key)


def rec_pkgs(conf: dict, key: str) -> list[str]:
    r = _book(conf).get(key) if isinstance(conf.get("tv_tweaks"), dict) else None
    pk = (r or {}).get("pkgs") or {}
    return sorted(p for p in pk if valid_pkg(p))


def rec_anim(conf: dict, key: str) -> dict:
    r = _book(conf).get(key) if isinstance(conf.get("tv_tweaks"), dict) else None
    a = (r or {}).get("anim")
    return dict(a) if isinstance(a, dict) else {}


def rec_anim_save(conf: dict, det: Detection) -> None:
    """Keep the values from before Fling's first change (never overwrite them with 0.5)."""
    r = rec(conf, det.key)
    a = r.setdefault("anim", {})
    r["model"] = det.title
    for k in ANIM_KEYS:
        a.setdefault(k, det.anim.get(k, "null"))


def rec_anim_clear(conf: dict, key: str) -> None:
    r = _book(conf).get(key)
    if isinstance(r, dict):
        r.pop("anim", None)
    rec_prune(conf, key)


def rec_prune(conf: dict, key: str) -> None:
    b = _book(conf)
    r = b.get(key)
    if isinstance(r, dict) and not r.get("pkgs") and not r.get("anim"):
        b.pop(key, None)


# ================================================================ the window (fling_app hands over its look)

_F = None        # fling_app: label(), font(), line_icon(), T / Theme, tr(), LANG, save_conf, adb helpers


def bind_ui(app_module) -> None:
    global _F
    _F = app_module


def _tr(text: str) -> str:
    return _F.tr(text) if _F else text


def _en() -> bool:
    return bool(_F) and _F.LANG == "en"


def _adb(ip: str, args: list, timeout: int = 20):
    return _F.adb_cmd(ip, args, timeout)


def _adb_ready(ip: str) -> str | None:
    return _F._adb_ready_error(ip, "Оптимизация ТВ")


# Tests replace these with fakes (no real TV is touched).
ADB: Callable = _adb
ADB_READY: Callable = _adb_ready

ANIM_WORD = {"window_animation_scale": ("окна", "windows"), "transition_animation_scale": ("переходы", "transitions"),
             "animator_duration_scale": ("анимации", "animator")}
RISK_WORD = {SAFE: "Безопасно", CAUTION: "Осторожно", EXPERT: "Для опытных"}
RISK_HINT = {
    SAFE: "Реклама, промо, телеметрия и демо-режимы: то, чем вы пользуетесь, продолжит работать.",
    CAUTION: "Пропадёт какая-то функция — в описании сказано, какая.",
    EXPERT: "Системные части, на которые опираются некоторые ТВ. Только если понимаете, что делаете.",
}
WARNING = ("Всё, что вы делаете здесь, — на ваш страх и риск. Fling не проверялся на вашем телевизоре, "
           "возможны сбои. Любое изменение можно отменить кнопкой «Вернуть всё».")


def _risk_color(risk: str):
    T = _F.T
    return {SAFE: T.green, CAUTION: T.orange, EXPERT: T.red}.get(risk, T.fg_a(0.5))


def _src_html(t: Tweak) -> str:
    import html
    T = _F.T
    links = []
    for k in t.src:
        name, url = SOURCES.get(k, (k, ""))
        if url.startswith("https://"):
            links.append(f'<a href="{html.escape(url)}" style="color:{_F.Theme.css(T.acc_a(0.9))}">'
                         f'{html.escape(name)}</a>')
    return html.escape(_tr("Источник: ")) + ", ".join(links) if links else ""


def _make_window_class():
    from PyQt6.QtCore import Qt, QSize
    from PyQt6.QtGui import QFont
    from PyQt6.QtWidgets import (QCheckBox, QFrame, QHBoxLayout, QLabel, QMessageBox, QPushButton,
                                 QScrollArea, QToolButton, QVBoxLayout, QWidget)

    class TvTweaksWindow(QWidget):
        """Optimise the TV: what this TV is, a red warning, the offered packages grouped by risk
        (nothing ticked, the expert group folded), "Disable selected" (asks first) and "Restore all".
        All ADB work runs on State.bg."""

        def __init__(self, state):
            super().__init__(None, Qt.WindowType.Window)
            F, T = _F, _F.T
            self.state = state
            self.det: Detection | None = None
            self.busy = False
            self._rows: dict[str, tuple] = {}          # pkg → (checkbox, state label)
            self.anim_box = None
            self.setWindowTitle(_tr("Fling — оптимизация ТВ"))
            self.setMinimumWidth(560)
            self.resize(640, 760)
            pal = self.palette(); pal.setColor(self.backgroundRole(), T.bg); self.setPalette(pal)
            self.setAutoFillBackground(True)
            outer = QVBoxLayout(self); outer.setContentsMargins(0, 0, 0, 0); outer.setSpacing(0)
            area = QScrollArea(); area.setWidgetResizable(True)
            area.setFrameShape(QFrame.Shape.NoFrame)
            area.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
            body = QWidget(); body.setObjectName("tweaksBody")
            area.setStyleSheet(f"QScrollArea,QWidget#tweaksBody{{background:{F.Theme.css(T.bg)}}}"
                               "QScrollBar:vertical{background:transparent;width:10px;margin:2px}"
                               f"QScrollBar::handle:vertical{{background:{F.Theme.css(T.fg_a(0.3))};"
                               "border-radius:3px;min-height:30px}"
                               "QScrollBar::add-line,QScrollBar::sub-line,QScrollBar::add-page,"
                               "QScrollBar::sub-page{background:none;height:0}")
            v = QVBoxLayout(body); v.setContentsMargins(18, 16, 18, 14); v.setSpacing(10)

            head = QHBoxLayout(); head.setSpacing(10)
            ic = QLabel(); ic.setPixmap(F.line_icon("bolt", 20, T.accent).pixmap(20, 20))
            head.addWidget(ic)
            head.addWidget(F.label("Оптимизация ТВ", 18, weight=QFont.Weight.Bold), 1)
            v.addLayout(head)
            self.dev = F.plain(F.label("", 12, T.fg_a(0.75), QFont.Weight.DemiBold, wrap=True))
            v.addWidget(self.dev)
            self.vend = F.label("", 11, T.fg_a(0.55), wrap=True)
            v.addWidget(self.vend)

            # the red warning, always on top
            ban = QFrame(); ban.setObjectName("warn")
            ban.setStyleSheet(f"QFrame#warn{{background:{F.Theme.css(_alpha(T.red, 0.13))};"
                              f"border:1.5px solid {F.Theme.css(_alpha(T.red, 0.75))};border-radius:10px}}")
            bl = QHBoxLayout(ban); bl.setContentsMargins(12, 10, 12, 10); bl.setSpacing(10)
            wi = QLabel(); wi.setPixmap(F.line_icon("exclaim", 22, T.red).pixmap(22, 22))
            bl.addWidget(wi, 0, Qt.AlignmentFlag.AlignTop)
            bt = QVBoxLayout(); bt.setSpacing(3)
            bt.addWidget(F.label("Внимание", 13, T.red, QFont.Weight.Bold))
            bt.addWidget(F.label(WARNING, 12, T.red, QFont.Weight.DemiBold, wrap=True))
            bt.addWidget(F.label("Fling только отключает приложения (pm disable-user) — ничего не удаляет "
                                 "и не стирает данные. Сам он ничего не меняет: только то, что вы выберете.",
                                 11, T.fg_a(0.7), wrap=True))
            bl.addLayout(bt, 1)
            v.addWidget(ban)
            self.note = F.label("", 11.5, T.orange, QFont.Weight.DemiBold, wrap=True)
            self.note.hide()
            v.addWidget(self.note)
            self.status = F.plain(F.label("", 11.5, T.fg_a(0.65), wrap=True))
            v.addWidget(self.status)
            self.groups = QVBoxLayout(); self.groups.setSpacing(10)
            v.addLayout(self.groups)
            v.addStretch(1)
            area.setWidget(body)
            outer.addWidget(area, 1)

            # footer: result, then the buttons (outside the scroll)
            foot = QFrame(); foot.setObjectName("foot")
            foot.setStyleSheet(f"QFrame#foot{{background:{F.Theme.css(T.fg_a(0.04))};"
                               f"border-top:1px solid {F.Theme.css(T.fg_a(0.1))}}}")
            fl = QVBoxLayout(foot); fl.setContentsMargins(18, 10, 18, 12); fl.setSpacing(8)
            self.summary = F.plain(F.label("", 11.5, T.fg_a(0.8), wrap=True))
            self.summary.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
            self.summary.hide()
            fl.addWidget(self.summary)
            row = QHBoxLayout(); row.setSpacing(8)
            self.check_btn = self._button("Проверить ТВ", "refresh", lambda: self.refresh(force=True))
            self.restore_btn = self._button("Вернуть всё", "refresh", self.restore_all)
            self.apply_btn = self._button("Отключить выбранное", "xmark", self.apply, danger=True)
            row.addWidget(self.check_btn); row.addStretch(1)
            row.addWidget(self.restore_btn); row.addWidget(self.apply_btn)
            fl.addLayout(row)
            outer.addWidget(foot)
            self._sync_buttons()

        # ---- pieces
        def _button(self, text, icon, on, danger=False):
            F, T = _F, _F.T
            b = QPushButton(); b.setText(_tr(text))
            b.setFixedHeight(32); b.setFont(F.font(12, QFont.Weight.DemiBold))
            b.setIcon(F.line_icon(icon, 14, QColor_white() if danger else T.fg_a(0.8)))
            b.setIconSize(QSize(14, 14))
            b.setCursor(Qt.CursorShape.PointingHandCursor)
            if danger:
                b.setStyleSheet(f"QPushButton{{border:none;border-radius:8px;padding:0 16px;"
                                f"background:{F.Theme.css(T.red)};color:white}}"
                                f"QPushButton:hover{{background:{F.Theme.css(_alpha(T.red, 0.85))}}}"
                                f"QPushButton:disabled{{background:{F.Theme.css(_alpha(T.red, 0.3))}}}")
            else:
                b.setStyleSheet(F.small_button_css().replace("border-radius:5px", "border-radius:8px")
                                + "QPushButton{padding:0 14px}")
            b.clicked.connect(on)
            return b

        def _badge(self, risk):
            F = _F
            c = _risk_color(risk)
            b = F.label(RISK_WORD[risk], 10.5, c, QFont.Weight.DemiBold)
            b.setStyleSheet(f"color:{F.Theme.css(c)};background:{F.Theme.css(_alpha(c, 0.14))};"
                            "border-radius:4px;padding:1px 6px")
            return b

        def _row(self, o: Offer, mine: bool):
            F, T = _F, _F.T
            t = o.tweak
            fr = QFrame(); fr.setObjectName("row")
            fr.setStyleSheet(f"QFrame#row{{background:{F.Theme.css(T.fg_a(0.035))};border-radius:8px}}")
            h = QHBoxLayout(fr); h.setContentsMargins(10, 8, 10, 8); h.setSpacing(10)
            cb = QCheckBox(); cb.setChecked(False)              # nothing is ever ticked for you
            cb.setCursor(Qt.CursorShape.PointingHandCursor)
            cb.setEnabled(not o.disabled)
            cb.toggled.connect(self._sync_buttons)
            h.addWidget(cb, 0, Qt.AlignmentFlag.AlignTop)
            col = QVBoxLayout(); col.setSpacing(2)
            top = QHBoxLayout(); top.setSpacing(8)
            top.addWidget(F.plain(F.label(t.name, 12.5, T.fg, QFont.Weight.DemiBold)))
            top.addWidget(self._badge(t.risk))
            top.addStretch(1)
            st = F.plain(F.label("", 11, T.fg_a(0.55), QFont.Weight.DemiBold))
            if o.disabled:
                st.setText(_tr("отключено Fling") if mine else _tr("уже отключено"))
                st.setStyleSheet(f"color:{F.Theme.css(T.green if mine else T.fg_a(0.5))};background:transparent")
            top.addWidget(st)
            col.addLayout(top)
            pk = F.plain(QLabel(o.pkg)); pk.setFont(F.font(10.5, mono=True))
            pk.setStyleSheet(f"color:{F.Theme.css(T.fg_a(0.5))};background:transparent")
            pk.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
            col.addWidget(pk)
            col.addWidget(F.plain(F.label(t.desc(_en()), 11.5, T.fg_a(0.78), wrap=True)))
            src = F.label(_src_html(t), 10.5, T.fg_a(0.5), wrap=True)
            src.setTextFormat(Qt.TextFormat.RichText)
            src.setOpenExternalLinks(True)
            col.addWidget(src)
            h.addLayout(col, 1)
            self._rows[o.pkg] = (cb, st)
            return fr

        def _group(self, risk, offers, mine):
            F, T = _F, _F.T
            box = QWidget(); gl = QVBoxLayout(box); gl.setContentsMargins(0, 4, 0, 0); gl.setSpacing(6)
            head = QHBoxLayout(); head.setSpacing(8)
            c = _risk_color(risk)
            head.addWidget(F.label(f"{_tr(RISK_WORD[risk])} · {len(offers)}", 14, c, QFont.Weight.Bold))
            head.addStretch(1)
            content = QWidget(); cl = QVBoxLayout(content); cl.setContentsMargins(0, 0, 0, 0); cl.setSpacing(6)
            cl.addWidget(F.label(RISK_HINT[risk], 11, c if risk == EXPERT else T.fg_a(0.55), wrap=True))
            for o in offers:
                cl.addWidget(self._row(o, o.pkg in mine))
            if risk == EXPERT:                                   # folded and red
                tog = QToolButton(); tog.setText(_tr("Показать"))
                tog.setCursor(Qt.CursorShape.PointingHandCursor)
                tog.setFont(F.font(11.5, QFont.Weight.DemiBold))
                tog.setStyleSheet(f"QToolButton{{border:1px solid {F.Theme.css(_alpha(c, 0.6))};border-radius:6px;"
                                  f"padding:2px 10px;color:{F.Theme.css(c)};background:transparent}}")
                content.hide()

                def flip(_=False, w=content, b=tog):
                    w.setVisible(not w.isVisible())
                    b.setText(_tr("Скрыть") if w.isVisible() else _tr("Показать"))
                tog.clicked.connect(flip)
                head.addWidget(tog)
            gl.addLayout(head)
            gl.addWidget(content)
            return box

        def _anim_group(self, det: Detection, saved: dict):
            F, T = _F, _F.T
            box = QFrame(); box.setObjectName("anim")
            box.setStyleSheet(f"QFrame#anim{{background:{F.Theme.css(T.fg_a(0.035))};border-radius:8px}}")
            h = QHBoxLayout(box); h.setContentsMargins(10, 8, 10, 8); h.setSpacing(10)
            cb = QCheckBox(); cb.setChecked(False); cb.toggled.connect(self._sync_buttons)
            fast = all(det.anim.get(k) == ANIM_FAST for k in ANIM_KEYS)
            cb.setEnabled(not fast)
            h.addWidget(cb, 0, Qt.AlignmentFlag.AlignTop)
            col = QVBoxLayout(); col.setSpacing(2)
            top = QHBoxLayout(); top.setSpacing(8)
            top.addWidget(F.label("Анимации быстрее (×0,5)", 12.5, T.fg, QFont.Weight.DemiBold))
            top.addWidget(self._badge(SAFE)); top.addStretch(1)
            if fast:
                top.addWidget(F.label("изменено Fling" if saved else "уже 0,5", 11,
                                      T.green if saved else T.fg_a(0.5), QFont.Weight.DemiBold))
            col.addLayout(top)
            now = ", ".join(f"{ANIM_WORD[k][_en()]} {det.anim.get(k) if det.anim.get(k) != 'null' else '1'}"
                            for k in ANIM_KEYS)
            col.addWidget(F.label(_tr("Окна, переходы и анимации интерфейса в два раза короче — меню кажутся "
                                      "быстрее. Сейчас: ") + now + _tr(". Прежние значения Fling запомнит и "
                                      "вернёт кнопкой «Вернуть всё»."), 11.5, T.fg_a(0.78), wrap=True))
            src = F.label(_src_html(Tweak("", "android", SAFE, "", "", "", ("devopts", "atvdt"))), 10.5,
                          T.fg_a(0.5), wrap=True)
            src.setTextFormat(Qt.TextFormat.RichText); src.setOpenExternalLinks(True)
            col.addWidget(src)
            h.addLayout(col, 1)
            self.anim_box = cb
            return box

        # ---- state
        def _mine(self) -> set:
            return set(rec_pkgs(self.state.conf, self.det.key)) if self.det and self.det.key else set()

        def _selected(self) -> list[str]:
            return [p for p, (cb, _st) in self._rows.items() if cb.isChecked() and cb.isEnabled()]

        def _sync_buttons(self, *_):
            n = len(self._selected()) + (1 if self.anim_box is not None and self.anim_box.isChecked() else 0)
            mine = len(self._mine()) + (1 if self.det and rec_anim(self.state.conf, self.det.key) else 0)
            self.apply_btn.setText(_tr("Отключить выбранное") + (f" ({n})" if n else ""))
            self.restore_btn.setText(_tr("Вернуть всё") + (f" ({mine})" if mine else ""))
            self.apply_btn.setEnabled(bool(n) and not self.busy)
            self.restore_btn.setEnabled(bool(mine) and not self.busy)
            self.check_btn.setEnabled(not self.busy)

        def _say(self, text: str, color=None):
            T = _F.T
            self.status.setText(_tr(text))
            self.status.setStyleSheet(f"color:{_F.Theme.css(color or T.fg_a(0.65))};background:transparent")

        def _result(self, text: str, color=None):
            T = _F.T
            self.summary.setText(text)
            self.summary.setStyleSheet(f"color:{_F.Theme.css(color or T.fg_a(0.8))};background:transparent")
            self.summary.setVisible(bool(text))

        def showEvent(self, e):
            # Looking is read-only, and only over a link that already works (never a fresh connect)
            if self.det is None and not self.busy:
                self.refresh(force=False)
            super().showEvent(e)

        def refresh(self, force: bool = True):
            s = self.state
            ip = s.ip
            if self.busy:
                return
            if not ip:
                self._say("Телевизор не выбран — выберите его в панели Fling.", _F.T.orange)
                return
            if not force and not s.adb_ok():
                self._say("ADB к этому ТВ не подключён. Подключите его в «Подключение ТВ» → ADB и нажмите "
                          "«Проверить ТВ».", _F.T.orange)
                return
            self.busy = True
            self._sync_buttons()
            self._say("Смотрю, что установлено на ТВ…")

            def work():
                err = ADB_READY(ip)
                if err:
                    return err
                return detect(lambda a, t: ADB(ip, a, t), ip)

            def done(r, e):
                self.busy = False
                if e or isinstance(r, str) or r is None:
                    self._say(str(r or e or "ТВ не ответил"), _F.T.red)
                elif r.error:
                    self._say(_tr("ТВ не ответил: ") + r.error, _F.T.red)
                else:
                    self.det = r
                    self._render()
                self._sync_buttons()
            s.bg(work, done)

        def _render(self):
            F, T = _F, _F.T
            det = self.det
            while self.groups.count():
                it = self.groups.takeAt(0)
                if it.widget():
                    it.widget().deleteLater()
            self._rows.clear()
            self.anim_box = None
            android = det.props.get("android")
            self.dev.setText(" · ".join(x for x in (det.title or _tr("Неизвестный ТВ"),
                                                    f"Android {android}" if android else "",
                                                    det.props.get("device", "")) if x))
            self.vend.setText(_tr("Профили: ") + ", ".join(_tr(VENDORS[v]["title"]) for v in det.vendors))
            notes = []
            if det.fire_os:
                notes.append(_tr("Это Fire OS (Amazon), а не Google TV. Часть служб Amazon защищена и не "
                                 "отключится, а обновление Fire OS может включить отключённое обратно."))
            notes.append(_tr("После обновления прошивки ТВ иногда включает приложения обратно — тогда просто "
                             "отключите их снова."))
            self.note.setText("\n".join(notes))
            self.note.setVisible(bool(notes))
            mine = self._mine()
            by = {r: [o for o in det.offers if o.tweak.risk == r] for r in RISKS}
            on = sum(1 for o in det.offers if not o.disabled)
            if det.offers:
                self._say(_tr("Найдено на ТВ: {n}, из них включено: {on}. Ничего не отмечено — выберите сами.")
                          .format(n=len(det.offers), on=on))
            else:
                self._say("На этом ТВ нет приложений из списков Fling — чистить нечего.")
            for r in RISKS:
                if by[r]:
                    self.groups.addWidget(self._group(r, by[r], mine))
            head = F.label("Ускорение интерфейса", 14, T.fg, QFont.Weight.Bold)
            head.setContentsMargins(0, 4, 0, 0)
            self.groups.addWidget(head)
            self.groups.addWidget(self._anim_group(det, rec_anim(self.state.conf, det.key)))
            self._sync_buttons()

        def _same_tv(self) -> bool:
            if not self.det or self.det.ip != self.state.ip:
                self._say("Выбран другой телевизор — нажмите «Проверить ТВ».", _F.T.orange)
                return False
            return True

        # ---- switching off
        def apply(self):
            if self.busy or not self._same_tv():
                return
            det = self.det
            pkgs = self._selected()
            anim = self.anim_box is not None and self.anim_box.isChecked() and self.anim_box.isEnabled()
            if not pkgs and not anim:
                self._say("Ничего не выбрано.")
                return
            lines = [f"• {det.offer(p).tweak.name} — {p}" for p in pkgs]
            if anim:
                lines.append("• " + _tr("Анимации быстрее (×0,5)"))
            shown = lines[:25] + ([_tr("…и ещё {n}").format(n=len(lines) - 25)] if len(lines) > 25 else [])
            box = QMessageBox(self)
            box.setIcon(QMessageBox.Icon.Warning)
            box.setWindowTitle("Fling")
            box.setText(_tr("Отключить на «{tv}»: {n}?").format(tv=det.title, n=len(lines)))
            box.setInformativeText(_tr(WARNING) + "\n\n" + "\n".join(shown))
            go = box.addButton(_tr("Да, отключить"), QMessageBox.ButtonRole.DestructiveRole)
            cancel = box.addButton(_tr("Отмена"), QMessageBox.ButtonRole.RejectRole)
            box.setDefaultButton(cancel)
            box.exec()
            if box.clickedButton() is not go:
                return
            conf = self.state.conf
            rec_add(conf, det, pkgs)                       # noted first: a crash halfway is still undoable
            if anim:
                rec_anim_save(conf, det)
            _F.save_conf(conf)
            for p in pkgs:
                self._rows[p][1].setText(_tr("ждёт…"))
            self.busy = True
            self._sync_buttons()
            self._result("")
            ip, total = det.ip, len(pkgs)
            run = lambda a, t: ADB(ip, a, t)
            emit = self.state.bridge.call.emit

            def work():
                err = ADB_READY(ip)
                if err:
                    return {"error": err}
                res = []
                for i, p in enumerate(pkgs, 1):
                    emit(lambda i=i, p=p: self._say(_tr("Отключаю {i} из {n}: {pkg}…").format(i=i, n=total, pkg=p)))
                    r = disable(run, det, p)
                    res.append(r)
                    emit(lambda r=r: self._row_state(r, "✓ отключено", "✗ не вышло"))
                anim_res = anim_apply(run) if anim else []
                return {"res": res, "anim": anim_res, "det": detect(run, ip)}

            def done(r, e):
                self.busy = False
                if e or not r or r.get("error"):
                    # nothing ran: forget what was noted
                    rec_drop(conf, det.key, pkgs)
                    if anim:
                        rec_anim_clear(conf, det.key)
                    _F.save_conf(conf)
                    self._say(str((r or {}).get("error") or e or "ТВ не ответил"), _F.T.red)
                    self._sync_buttons()
                    return
                new = r["det"]
                off = new.disabled if not new.error else set()
                failed = [x for x in r["res"] if not x.ok and x.pkg not in off]
                rec_drop(conf, det.key, [x.pkg for x in failed])
                if anim and not any(x.ok for x in r["anim"]):
                    rec_anim_clear(conf, det.key)
                _F.save_conf(conf)
                ok_n = len(r["res"]) - len(failed)
                text = _tr("Отключено: {ok} из {n}.").format(ok=ok_n, n=len(r["res"]))
                if anim:
                    text += " " + (_tr("Анимации: 0,5.") if all(x.ok for x in r["anim"])
                                   else _tr("Анимации: не вышло."))
                if failed:
                    text += "\n" + _tr("Не вышло:") + "\n" + "\n".join(f"✗ {x.pkg} — {x.msg or '?'}" for x in failed)
                text += "\n" + _tr("Если что-то работает не так — нажмите «Вернуть всё».")
                self._result(text, _F.T.red if failed else _F.T.green)
                if not new.error:
                    self.det = new
                    self._render()
                self._say("Готово." if not failed else "Готово, но не всё получилось — смотрите ниже.",
                          _F.T.orange if failed else None)
                self._sync_buttons()
            self.state.bg(work, done)

        def _row_state(self, r: Result, ok_word: str, bad_word: str):
            row = self._rows.get(r.pkg)
            if not row:
                return
            T = _F.T
            row[1].setText(_tr(ok_word if r.ok else bad_word))
            row[1].setStyleSheet(f"color:{_F.Theme.css(T.green if r.ok else T.red)};background:transparent")

        # ---- turning back on
        def restore_all(self):
            if self.busy or not self._same_tv():
                return
            det, conf = self.det, self.state.conf
            pkgs = rec_pkgs(conf, det.key)
            saved = rec_anim(conf, det.key)
            if not pkgs and not saved:
                self._say("Fling ничего не менял на этом ТВ.")
                return
            n = len(pkgs) + (1 if saved else 0)
            ok = QMessageBox.question(self, "Fling", _tr("Включить обратно всё, что Fling изменил на «{tv}» ({n})?")
                                      .format(tv=det.title, n=n))
            if ok != QMessageBox.StandardButton.Yes:
                return
            for p in pkgs:
                if p in self._rows:
                    self._rows[p][1].setText(_tr("ждёт…"))
            self.busy = True
            self._sync_buttons()
            self._result("")
            ip = det.ip
            run = lambda a, t: ADB(ip, a, t)
            emit = self.state.bridge.call.emit

            def work():
                err = ADB_READY(ip)
                if err:
                    return {"error": err}
                res = []
                for i, p in enumerate(pkgs, 1):
                    emit(lambda i=i, p=p: self._say(_tr("Включаю {i} из {n}: {pkg}…").format(i=i, n=len(pkgs), pkg=p)))
                    r = enable(run, p)
                    res.append(r)
                    emit(lambda r=r: self._row_state(r, "✓ включено", "✗ не вышло"))
                anim_res = anim_restore(run, saved) if saved else []
                return {"res": res, "anim": anim_res, "det": detect(run, ip)}

            def done(r, e):
                self.busy = False
                if e or not r or r.get("error"):
                    self._say(str((r or {}).get("error") or e or "ТВ не ответил"), _F.T.red)
                    self._sync_buttons()
                    return
                failed = [x for x in r["res"] if not x.ok]
                rec_drop(conf, det.key, [x.pkg for x in r["res"] if x.ok])
                anim_ok = bool(r["anim"]) and all(x.ok for x in r["anim"])
                if anim_ok:
                    rec_anim_clear(conf, det.key)
                _F.save_conf(conf)
                text = _tr("Включено обратно: {ok} из {n}.").format(ok=len(r["res"]) - len(failed), n=len(r["res"]))
                if saved:
                    text += " " + (_tr("Анимации: как было.") if anim_ok else _tr("Анимации: не вышло."))
                if failed:
                    text += "\n" + _tr("Не вышло:") + "\n" + "\n".join(f"✗ {x.pkg} — {x.msg or '?'}" for x in failed)
                bad = failed or (saved and not anim_ok)
                self._result(text, _F.T.red if bad else _F.T.green)
                if not r["det"].error:
                    self.det = r["det"]
                    self._render()
                self._say("Готово.")
                self._sync_buttons()
            self.state.bg(work, done)

    return TvTweaksWindow


def _alpha(c, a: float):
    from PyQt6.QtGui import QColor
    c = QColor(c); c.setAlphaF(a)
    return c


def QColor_white():
    from PyQt6.QtGui import QColor
    return QColor("white")


_WINDOW: list = []
_CLASS: list = []


def window_class():
    if not _CLASS:
        _CLASS.append(_make_window_class())
    return _CLASS[0]


def open_window(state):
    """Open (or raise) the one "Optimise TV" window. Opening only looks; nothing changes until
    the user ticks something and confirms."""
    if not _WINDOW:
        _WINDOW.append(window_class()(state))
    w = _WINDOW[0]
    w.show(); w.raise_(); w.activateWindow()
    return w
