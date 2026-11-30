<p align="center">
  <a href="https://boosty.to/orfixe"><img src="https://img.shields.io/badge/Support%20on-Boosty-F15F2C?style=for-the-badge&logo=boosty&logoColor=white" alt="Support on Boosty"></a>
  <br><sub>Flingport is free. If it helps you, support its development on <a href="https://boosty.to/orfixe">Boosty</a>.</sub>
</p>

<p align="right">
  <b>English</b> &nbsp;·&nbsp; <a href="README.ru.md">Русский</a>
</p>

<p align="center">
  <img src="docs/screenshots/logo.png" width="96" alt="Flingport logo">
</p>

<h1 align="center">Flingport</h1>

<p align="center">
  <b>Your TV, from the Windows tray, the KDE panel, the Mac menu bar, your browser and your phone.</b><br>
  Cast a tab or a link to a Chromecast / Google TV — and drive the TV itself.<br>
  <sub>Called <i>Fling</i> until version 0.8.8 — a port of <a href="https://github.com/tatianathevisionary/fling">Fling</a>, made with its authors' permission.</sub>
</p>

<p align="center">
  <a href="https://github.com/orfixe/flingport/releases/latest"><img src="https://img.shields.io/github/v/release/orfixe/flingport?sort=semver&label=release" alt="Latest release"></a>
  <a href="#download"><img src="https://img.shields.io/badge/Windows-10%20%7C%2011-0078D6?logo=windows&logoColor=white" alt="Windows 10 | 11"></a>
  <a href="#download"><img src="https://img.shields.io/badge/Linux-KDE%20Plasma-1D99F3?logo=kde&logoColor=white" alt="Linux KDE Plasma"></a>
  <a href="#download"><img src="https://img.shields.io/badge/macOS-14%2B-000000?logo=apple&logoColor=white" alt="macOS 14+"></a>
  <a href="#download"><img src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white" alt="Android 8+"></a>
  <a href="#browser-extension"><img src="https://img.shields.io/badge/extension-Chrome%20%7C%20Edge%20%7C%20Firefox%20%7C%20Safari-4285F4?logo=googlechrome&logoColor=white" alt="Browser extension"></a>
  <a href="https://github.com/orfixe/flingport/actions/workflows/tests.yml"><img src="https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Forfixe%2Fflingport%2Fbadges%2Ftests.json" alt="Tests"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/orfixe/flingport?color=lightgrey" alt="License: MIT"></a>
  <img src="https://komarev.com/ghpvc/?username=orfixe-fling-port&label=views&color=8a63d2&style=flat" alt="Views">
</p>

<p align="center">
  <img src="docs/screenshots/hero.gif" width="100%" alt="Flingport on Windows, on KDE Plasma and on Android, in each theme">
</p>

<p align="center">
  <img src="docs/screenshots/extension.gif" width="100%" alt="The browser extension: Install from the Flingport panel, then cast any tab">
</p>

<p align="center">
  <img src="docs/screenshots/controls.gif" width="100%" alt="The PC panel and the phone: arrows, mouse, numbers, media, touchpad, one per task">
</p>

> [!WARNING]
> **In development.** Things change between releases and some parts are still rough
> (LIVE, the ADB console, scenes, queues, the Tools window). Please report what breaks in
> [Issues](https://github.com/orfixe/flingport/issues).

> [!NOTE]
> **Authorship.** A port, made with the authors' permission, of **[Fling](https://github.com/tatianathevisionary/fling)** —
> the macOS menu-bar caster and TV remote created by **[Damion Rashford](https://github.com/damionrashford)**
> (author of the original code) and published by **[Tatiana](https://github.com/tatianathevisionary)**.
> Its idea, design, wording, app catalog and protocol work belong to them. They licensed Flingport
> under the Boost Software License 1.0 and allowed this port; it brings their app to
> Windows, Linux, Android and the browser. Windows, Linux, Android and the browser extension are an
> independent re-implementation (Python/Qt, Java, JavaScript), not a fork: no Swift code was copied.
> The macOS build is the original Swift app with a few changes, under the original's Boost Software
> License 1.0. See [CREDITS.md](CREDITS.md).

## What it does

- **Casts** the browser tab, a link, local files and playlists to the TV — and resumes where the
  page's video is.
- **Is the TV's remote:** power, apps, d-pad, volume, typing, voice search — from the tray, the
  browser, the keyboard or the phone.
- **Knows what really plays** on the TV (title, artwork, time) over ADB and YouTube's TV link.
- **LIVE** shows the TV's screen on the PC and the phone, with mouse and keyboard (scrcpy).
- **Works away from home** over Tailscale — through your home computer, so the TV needs nothing
  installed — and with **Samsung**, **LG**, **Roku**, **Philips** and **Panasonic** TVs and Miracast screens.

## Download

All files are on the **[latest release](https://github.com/orfixe/flingport/releases/latest)** page.
Each release has a signed `SHA256SUMS.txt` — [how to verify your download](SECURITY.md#is-my-copy-the-real-fling).

| Platform | File | How |
|---|---|---|
| <img src="docs/screenshots/os/windows.svg" width="14" alt=""> **Windows 10 / 11** | `Flingport-Setup-<version>.exe` | Run it — installs for your user, no admin rights. [Guide](docs/install-windows.md) |
| <img src="docs/screenshots/os/linux.svg" width="14" alt=""> **Linux** (KDE Plasma) | `Flingport-Setup-<version>-linux.run` | Make it executable and open it, or `bash Flingport-Setup-*-linux.run`. [Details](#linux) |
| <img src="docs/screenshots/os/apple.svg" width="14" alt=""> **macOS 14+** | `Flingport.app.zip` | Install from Terminal — [macos/README.md](macos/README.md#install-on-a-mac-recommended) |
| <img src="docs/screenshots/os/android.svg" width="14" alt=""> **Android 8+** | [`Flingport.apk`](https://github.com/orfixe/flingport/releases/latest/download/Flingport.apk) | Open it on the phone and allow installing from that source |
| 🧩 **Browser extension** | `flingport-chrome-<version>.zip`, `flingport-firefox-<version>.zip` | Install the app first, then [the extension](#browser-extension) |

The computer / phone and the TV must be on the same network (or on one tailnet — see
[Tailscale](docs/tailscale.md)).

## Quick start

1. **Install** Flingport for your system (above). On Windows allow it on **Private networks** when the
   firewall asks — otherwise it can't find the TV.
2. **Open the panel** (tray icon, `fling`, or the app on the phone): after a few seconds the TV
   shows at the bottom with a green dot.
3. **Pair the remote once:** *Pair with TV* → type the 6-character code from the TV screen.
4. *(Optional)* **Connect TV… → Find and connect everything** adds ADB (the real "now playing",
   LIVE, screenshots) and YouTube's TV code. See [Connecting the TV](#connecting-the-tv).
5. **Cast:** open a video in the browser and press **Win+Shift+C** (Windows), **Meta+Shift+C**
   (KDE) or **Alt+Shift+C** in the browser with the extension.

## Screenshots

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/panel-en.png" alt="The panel with the remote"><br><sub>The panel: casting, remote modes, favourite apps</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/tv-chooser-en.png" alt="The TV chooser with TVs on Tailscale"><br><sub>TV chooser: search, cards, TVs on Tailscale</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/catalog-en.png" alt="Tools: the Catalog of official TV apps"><br><sub>Catalog: official TV apps, verified before install</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="2"><img src="docs/screenshots/settings-en.png" width="560" alt="Settings: themes with a live preview"><br><sub>Settings: 11 themes with a live preview</sub></td>
    <td align="center"><img src="docs/screenshots/extension-popup-en.png" alt="The browser extension popup"><br><sub>The browser extension</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="2"><img src="docs/screenshots/settings-remote-en.png" width="560" alt="Settings: Remote"><br><sub>Settings → Remote: the TV behind a box, keys and permissions</sub></td>
    <td align="center"><img src="docs/screenshots/android-en.png" alt="Flingport for Android"><br><sub>Android</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="2"><img src="docs/screenshots/settings-access-en.png" width="560" alt="Settings: Remote access with the step-by-step check"><br><sub>Settings → Remote access: three modes and a checklist that ticks itself</sub></td>
    <td align="center"><img src="docs/screenshots/tray-menu-en.png" width="260" alt="The tray icon's menu with the quick keys on top"><br><sub>The tray icon's menu: power, pause and mute on top</sub></td>
  </tr>
</table>

## Features

### Remote
- Power, app launcher, d-pad, volume, typing on the TV, voice search through the microphone.
- **Remote modes** under the app grid: Arrows, Mouse (the computer's mouse drives a pointer on the TV), Numbers, Media; scroll or swipe anywhere = d-pad.
- **Favourite apps per TV** (pin, reorder, rename, add by package), **scenes** and a **sleep timer**.
- **App tiles** above the remote with the TV's own icons; **typing in any alphabet** (Cyrillic too)
  through Flingport's small keyboard on the TV.
- **Panel layout** (Settings → Panel layout): three presets, block order, hidden blocks, tiles per row, key size; changes apply at once, with Undo, Revert and Default.
- **Quick keys in the tray icon's menu** (right-click): TV power, pause and mute as icons, without
  opening the panel; everything else about the TV stays in the panel.
- The laptop as a **Bluetooth LE remote** when the network remote isn't paired (Linux).
- **Settings → Remote → Keys and permissions…**: forget the remote pairing with one TV or all,
  forget Samsung permissions, or make a new ADB key — without resetting the app.

### Casting
- The current browser tab (system-wide shortcut or the extension), links from the clipboard,
  the share sheet and the right-click menu; timestamps in YouTube, Twitch and Vimeo links are kept.
- **Resume on the TV** where the page's video is; most sites [yt-dlp](https://github.com/yt-dlp/yt-dlp) understands.
- Queues, playlists (m3u / pls), photo slideshows, subtitles next to a video; photos, videos and music from the phone.
- Real now-playing over ADB, a notification when the TV moves to the next video, YouTube "Link with TV code".

### LIVE — the TV's screen
- The TV's own screen with mouse and keyboard (scrcpy): inside the panel on Windows, in a scrcpy
  window on Linux and macOS, hardware-decoded on Android — at home or over Tailscale. The TV
  encodes in its hardware codec (H.265 on boxes whose H.264 is software: 40–60 frames/s instead of 8–19).
- TV screenshots and APK installs over ADB; the **Tools** window finds and updates adb / scrcpy,
  the **Catalog** installs official TV apps (VLC, Kodi, Jellyfin, Moonlight, Tailscale…).

### Samsung and Miracast (Smart View)
- Samsung TVs: the network remote, apps and DLNA; screen mirroring over Miracast, also over
  Wi‑Fi Direct without a shared network. See [docs/smart-view.md](docs/smart-view.md).

### LG, Roku, Philips, Panasonic
- **LG webOS**, **Roku** TVs and boxes, **Philips** without Android TV (JointSpace) and **Panasonic
  Viera** over their own network remotes: found on the network with the others or added by address;
  keys, typing, apps, a file or a stream from the computer, power. Not yet tried on real sets.

### Android TV box on a TV
- A box (Mi TV Stick and the like) plugged into a TV gets **two volume sliders, each under the
  device's own name**: the **TV's own volume (0–100)**, set over the network, and **the box's own
  volume** (its steps). Many TVs ignore volume from a box over HDMI‑CEC, so Flingport talks to the TV
  directly: Samsung, LG, Philips, Panasonic, Roku and UPnP TVs (*Settings → Remote → Volume of the
  TV behind the box*; Windows, Linux).
- **Optimise TV** switches off the maker's ad and telemetry apps (switch-off only, *Restore all*
  brings them back). See [docs/tv-cleanup.md](docs/tv-cleanup.md).

### Away from home (Tailscale)
- *Settings → Remote access* has three modes: **Home only**, **Through this computer** (Tailscale
  only on the computer and the phone; the computer forwards the TV's ports inside your tailnet, so
  the TV needs nothing installed) and **Directly to the TV** (Tailscale on the TV itself). A
  checklist under the modes ticks the done steps and shows what is missing. *Expert*: another
  VPN (ZeroTier, NetBird, WireGuard…), own port forwards, a connection log, `fling gateway on|off|status`.
  See [docs/tailscale.md](docs/tailscale.md).

### Everywhere
- English / Russian UI, themes (11 on the PC with Material You tones, Material You on Android),
  first-run welcome tour. Windows fit the screen at any display scaling.
- Signed releases; on Windows `fling-guard` checks Flingport's files against the signed list.

<details>
<summary><b>Full feature matrix</b></summary>

| | Windows | Linux (KDE) | Android | Browser extension |
|---|:---:|:---:|:---:|:---:|
| Tray/panel UI modelled on the macOS Flingport popover | ✓ | ✓ | ✓ | ✓ popup |
| Cast the current browser tab | ✓ **Win+Shift+C** | ✓ **Meta+Shift+C** | — | ✓ **Alt+Shift+C** |
| Resume on the TV where the page's video is | ✓ ¹ | ✓ ¹ | — | ✓ |
| Cast a link: clipboard / share sheet / right-click menu | ✓ | ✓ | ✓ | ✓ |
| Play / pause, ±30 s, volume, stop | ✓ | ✓ | ✓ | ✓ |
| **Real now-playing** (title, artist, artwork, time) via ADB | ✓ | ✓ | ✓ | ✓ |
| Notification when the TV moves to the next video / track (can be turned off) | ✓ | ✓ | — | — |
| YouTube "Link with TV code" (live video + position) | ✓ | ✓ | ✓ | — |
| TV remote: power, app launcher, d-pad, volume, typing | ✓ | ✓ | ✓ | ✓ |
| Voice search through the microphone | ✓ | ✓ | voice typing: the phone recognises the speech and types it on the TV | — |
| Laptop as a **Bluetooth LE remote** (HID over GATT) | — ² | ✓ | — | — |
| One-click **Connect TV** window | ✓ | ✓ | ✓ *First steps* | — |
| Scroll / swipe anywhere = d-pad | ✓ | ✓ | ✓ | ✓ |
| Phone volume keys, Quick Settings tile | — | — | ✓ | — |
| Remote modes (mouse, numbers, media keys), favourite apps, scenes | ✓ | ✓ | touchpad, mouse, own keys, app tiles | favourite apps |
| Sleep timer for the TV | ✓ | ✓ | ✓ | — |
| Queue, playlists (m3u / pls), photo slideshow, subtitles, resume | ✓ | ✓ | queue ³ | — |
| Cast photos, videos and music from the phone (Share → Cast to TV) | — | — | ✓ | — |
| Playback notification with lock-screen controls | — | — | ✓ | — |
| Settings with themes and a live preview | ✓ 11 themes | ✓ 11 themes | ✓ incl. Material You | ✓ options |
| **LIVE** — the TV's screen with mouse and keyboard (scrcpy) | ✓ in the panel | ✓ scrcpy window | ✓ ⁴ | — |
| Remote access over **Tailscale** (remote, ADB, LIVE away from home) | ✓ | ✓ | ✓ | — |
| **This computer as a gateway** to the TV over Tailscale (no Tailscale on the TV) | ✓ | ✓ | uses it | — |
| **Quick keys** in the tray icon's menu (power, pause, mute) | ✓ | ✓ | — | — |
| **Arrange the panel**: presets, block order, tiles per row, key size | ✓ | ✓ | ✓ | — |
| **LG webOS, Roku, Philips, Panasonic** over their network remotes ⁶ | ✓ | ✓ | ✓ | — |
| **Smart View**: Samsung TVs (remote, apps, DLNA) and Miracast mirroring, incl. Wi‑Fi Direct | ✓ ⁵ | ✓ mirroring via GNOME Network Displays ⁵ | ✓ Samsung; mirroring via the system Cast screen ⁵ | — |
| Android TV box on a TV: the TV's and the box's volume | ✓ | ✓ | ✓ | — |
| **Optimise TV**: switch off the maker's ad / telemetry apps | ✓ | ✓ | ✓ | — |
| First-run welcome: language, then a short animated tour (skippable) | ✓ | ✓ | ✓ language + tips | — |
| **Tools** window: find, install and update adb / scrcpy | ✓ | ✓ | — | — |
| **Catalog**: official TV apps, checked before install | ✓ | ✓ | — | — |
| Signed releases, guard against foreign processes | ✓ | — | — | — |
| English / Russian UI | ✓ | ✓ | ✓ | ✓ |
| TV screenshot over ADB (saved to Pictures/Fling) | ✓ | ✓ | ✓ | — |
| Install an APK on the TV over ADB (pick a file, or right-click it in Explorer) | ✓ | ✓ | ✓ pick files on the phone | — |
| The TV's apps: list, stop, disable, uninstall, save the APK | — | — | ✓ | — |
| Gamepad on the phone screen for games on the TV (over ADB) | — | — | ✓ | — |
| Infrared remote on phones with an IR emitter ⁷ | — | — | ✓ | — |

<sub>¹ when the extension casts the tab. ² Windows doesn't let apps act as a Bluetooth keyboard / remote.
³ several shared files play one after another. ⁴ since 0.4.1, not yet tested on many devices.
⁵ since 0.5.0; see [docs/smart-view.md](docs/smart-view.md). Mirroring over Wi‑Fi Direct was tested on a
Samsung hotel TV; the Samsung network remote and DLNA were tested against a protocol simulator, not a real TV yet.
⁶ since 0.7.9; not yet tried on real sets. ⁷ not yet tried on a phone with an IR emitter.</sub>

</details>

## Compatibility

| | Supported | Tested on |
|---|---|---|
| **Windows** | 10 (1809+) and 11, 64-bit; ARM laptops via x64 emulation | Windows 11 with Edge and Chrome |
| **Linux** | KDE Plasma (other desktops with a system tray should work; the global shortcut and blur are KDE-specific) | Kubuntu 26.04, CachyOS (Plasma 6, Wayland) |
| **macOS** | 14 or newer | — |
| **Android** | 8.0+ | Android 17 |
| **Browsers** | Chrome, Edge, Brave, Opera, Vivaldi, Yandex; Firefox 128+; Safari 17+ | Edge, Chrome (Firefox and Safari not yet) |
| **TVs** | Chromecast, Google TV, Android TV; Samsung (Smart View); LG webOS, Roku, Philips, Panasonic Viera; Miracast screens | a Google TV box in a Samsung TV |

## Install

### Windows

Download **`Flingport-Setup-<version>.exe`** and run it. It installs for your user only (no admin rights)
with a Start menu entry, the `fling` command and, if you like, autostart; uninstall from
*Settings → Apps*. Python, Qt, catt, yt-dlp and scrcpy are bundled. SmartScreen may warn about an
unsigned app: *More info → Run anyway*. The installed app is watched by `fling-guard`, which checks
Flingport's files against the signed list.

**From source:** double-click **`windows\install.cmd`** — installs [uv](https://docs.astral.sh/uv/),
a private Python 3.12, PyQt6, catt and ADB into `%LOCALAPPDATA%\Fling`; `windows\uninstall.cmd`
removes everything. Step by step: **[docs/install-windows.md](docs/install-windows.md)**.

### Linux

1. Download **`Flingport-Setup-<version>-linux.run`** ([verify it](SECURITY.md#is-my-copy-the-real-fling) if you like).
2. In Dolphin / Files allow it to run (*Properties → Permissions → Is executable*) and double-click it,
   or in a terminal: `bash Flingport-Setup-*-linux.run`.
3. Start **Flingport** from the app menu. The icon lives in the system tray.

The installer works for your user only and needs **no root**: everything goes to `~/.local`
(a private Python environment in `~/.local/share/fling`, `fling` in `~/.local/bin`, menu entries,
the **Meta+Shift+C** shortcut after re-login). What the system lacks comes from the official
sources — PyQt6 and lz4 from PyPI, adb from Google and scrcpy from its GitHub releases, each checked
against the publisher's checksum, [uv](https://docs.astral.sh/uv/) and catt from their projects.
On Debian/Ubuntu, Arch, Fedora and openSUSE it first offers the missing system packages (asks your
password; say no, or pass `--no-system`, to skip them — only KDE notifications and the Bluetooth
remote need D-Bus / PyGObject from the system).

Run a newer `.run` to update (a running Flingport restarts). Remove everything with
`bash Flingport-Setup-*-linux.run --uninstall`; `--extract DIR` only unpacks the files.
From source: `git clone https://github.com/orfixe/flingport.git && flingport/linux/install.sh`;
a `.run` from your checkout: `linux/make-run.sh` (→ `dist/`).

### macOS

The original Swift app with a few changes, installed from Terminal so the download isn't
quarantined; nothing is installed unless the files match the release's signed `SHA256SUMS.txt`.
See [macos/README.md](macos/README.md#install-on-a-mac-recommended).

### Android

Install [`Flingport.apk`](https://github.com/orfixe/flingport/releases/latest/download/Flingport.apk) on the
phone (allow installing from that source). Java with AndroidX and Material, no Google Play Services;
the build is Gradle (the wrapper is in the repository):

```sh
cd android
./build.sh        # needs ANDROID_HOME (platform android-37, build-tools) and JDK 17
adb install -r Flingport.apk
```

### Browser extension

One extension for **Chrome, Edge, Brave, Opera, Vivaldi, Yandex, Firefox and Safari**
(`extension/src`, built with `python extension/build.py`). It is the browser half of the desktop app:
a toolbar popup with *Cast this tab* (or **Resume on TV at 12:34**), now playing, play/pause/seek/stop,
volume and the TV remote; *Cast link / video / page* and *Cast from this moment* in the right-click
menu; **Alt+Shift+C** plus shortcuts you can assign; recent casts. It also tells the app which tab is
active, so the panel's *Cast this tab* and the system-wide shortcut work with any browser.

It talks **only** to the Flingport app on the same computer (`http://127.0.0.1:47613`), which accepts
browser extensions and local tools and refuses web pages.

| Browser | Install |
|---|---|
| Chrome, Edge, Brave, Opera, Vivaldi, Yandex | `chrome://extensions` → Developer mode → **Load unpacked** → the `extension\chrome` folder of the installed app, or `flingport-chrome-….zip` from Releases, unzipped |
| Firefox | `about:debugging` → **Load Temporary Add-on** → `flingport-firefox-….zip` (a permanent install needs Developer Edition until it's on AMO) |
| Safari (Mac) | `extension/safari/build-safari.sh` on a Mac with Xcode; needs Flingport (the macOS build or `desktop/fling_app.py`) running on that Mac (not tested yet) |

Details: [Windows guide → Part 2](docs/install-windows.md#part-2-the-browser-extension).

## Connecting the TV

Open **Connect TV…** (panel, tray menu, or `fling setup`) and press **Find and connect everything**.
Each step shows ✓ done · ⏳ working · ! needs you on the TV · ✗ failed.

1. **Find TV on local network** — mDNS/Cast discovery; pick a device if you have several.
2. **TV remote (network)** — the TV shows a 6-character code; type it or click the on-screen
   0–9 / A–F keys (a Russian keyboard layout is translated automatically).
3. **ADB** — the TV asks *"Allow debugging?"*: choose **Always allow**. If ADB is off:
   *Settings → System → About → tap "Android TV OS build" 7×*, then
   *Settings → System → Developer options → USB debugging + Wireless debugging*.
   If the TV shows a pairing port and code, enter them in the window (`adb pair`).
4. **YouTube on the TV** *(optional)* — *YouTube → Settings → Link with TV code*, enter the 12 digits.
5. **Bluetooth remote** *(backup, Linux)* — on the TV: *Settings → Remotes & Accessories → Pair accessory →
   "Flingport Remote"*. KDE asks you to confirm pairing.

## Usage

- **Panel:** click the tray icon. Space = play/pause, ←/→ = ±30 s, Ctrl+. = stop,
  scroll anywhere = d-pad, Esc = close. The ⟳ button on the artwork refreshes.
- **Cast this tab:** with the [browser extension](#browser-extension) Flingport knows the active tab of
  Chrome, Edge, Firefox or Safari. Without it, it reads the active Firefox tab from the
  session store (set `browser.sessionstore.interval` to `2000` in `about:config` for quick pick-up).
  Don't cast browser tabs? Press **Hide** under the extension hint in the panel — *Settings → General →
  Casting browser tabs* brings it back.
- **Remote:** below the app grid switch between Arrows, Mouse, Numbers and Media. The **…** menu
  has scenes, the sleep timer and Turn on / Turn off; pin your favourite apps per TV.
- **Files, playlists, slideshows:** drop files or folders on the panel, use *Files from this computer to the TV…*, or
  `fling play` / `fling slideshow`. Subtitles next to a video are picked up automatically.
- **Settings:** the gear in the panel's corner — themes, accent colour, remote and casting options.
- **Android:** share a link to **Flingport** from YouTube or a browser — it goes straight to the TV;
  share photos, videos or music (*Cast to TV*) and the phone plays them on the TV. Volume keys
  control the TV while the app is open or from the playback notification. Add the *Pause on TV*
  Quick Settings tile.

What can be cast: YouTube (opened in the TV's YouTube app), direct media files
(mp4, mkv, mov, webm, mp3, opus, m3u8, mpd, …), photos (heic, webp and tiff are converted),
local files and playlists, and most sites yt-dlp understands. DRM services (Netflix etc.) can be
launched and controlled but not cast.

<details>
<summary><b>Commands</b> (the same on Windows, in PowerShell / cmd)</summary>

```text
fling             open the panel (starts Flingport if needed)
fling tray        start only the tray icon
fling setup       open the Connect TV window
fling settings    open Settings (themes, remote, casting)
fling about       open Settings → About
fling tools       find, install or update adb and scrcpy
fling catalog     open the Catalog of TV apps
fling help        open the "How to use" guide
fling screenshot  save a TV screenshot (needs ADB)
fling install-apk app.apk   install an APK on the TV (needs ADB; no file = choose one)
fling cast-tab    cast the current browser tab
fling clip        cast the link from the clipboard
fling send file…  to the TV: APKs install, media play, the rest goes to Download
fling play [file|folder|playlist|link…]   play on the TV as a queue (no argument = choose files)
fling slideshow [folder] [seconds]       photo slideshow (default 7 s per photo)
fling next / fling prev                  next / previous item of the queue
fling scene "Name"                       run a scene (e.g. from Task Scheduler / cron)
fling sleep-timer N                      turn the TV off in N minutes
fling tv-on / fling tv-off               turn the TV on / off
fling quit        exit
fling tui         terminal remote (Linux)
```

</details>

## How it works

Flingport talks to the TV over several open protocols and uses whichever is available:

| Channel | Used for | Library / implementation |
|---|---|---|
| **Google Cast v2** (TLS :8009) | casting media, play/pause/seek/volume | [catt](https://github.com/skorokithakis/catt) on Windows/Linux; own Java client on Android |
| **Android TV Remote v2** (TLS :6466/:6467) | power, keys, app links, typing, voice | [androidtvremote2](https://github.com/tronikos/androidtvremote2) on Windows/Linux; own Java client on Android |
| **ADB over network** (:5555) | what is *really* playing (`dumpsys media_session`) | platform-tools `adb` on Windows/Linux; own Java ADB client on Android |
| **YouTube Lounge API** | exact video and position in the YouTube TV app | [pyytlounge](https://github.com/FabioGNR/pyytlounge) |
| **Bluetooth LE HID** | keys when the network remote isn't paired (Linux) | BlueZ D-Bus (`linux/bt_remote.py`) |
| **Local bridge** (HTTP, 127.0.0.1:47613) | browser extension ↔ desktop app | `desktop/fling_bridge.py`, `extension/` |

Why so many? Native YouTube on Google TV reports a *frozen* Cast session (stuck in
`BUFFERING`, old artwork) and ignores Cast pause. Flingport detects that, hides the stale data,
and routes control through the TV remote protocol, while ADB or YouTube Lounge provide the
real title, artwork and position.

## Troubleshooting

| Symptom | Fix |
|---|---|
| Pause does nothing on YouTube | Pair the TV remote (Connect TV → step 2); Cast pause is ignored by native YouTube. |
| Old artwork / wrong title | That's the TV's frozen Cast session; connect ADB (step 3) for the real one. |
| "Not a video page" | Plain web pages can't be cast; open the video page itself. |
| Can't type the TV code | Use the on-screen keys under the field. |
| TV screenshot is black | DRM: video surfaces are protected; Flingport uses media metadata instead. |
| Bluetooth remote not visible (Linux) | Press *Connect as Bluetooth remote* again (the window lasts 3 min); check `bluetoothctl show` lists *Human Interface Device*. |
| Panel is tiny / blurry (Linux) | Fling reads the XWayland scale from `~/.config/kwinrc`; set `QT_SCALE_FACTOR` to override. |
| Windows: TV not found, extension offline, mic, shortcuts, black corners | See the [Windows guide](docs/install-windows.md#troubleshooting). |

Logs: `~/.cache/fling/app.log`, `~/.cache/fling/bt.log` (Linux), `%LOCALAPPDATA%\Fling\logs\app.log` (Windows).

## Privacy

Everything stays on your network. Flingport contacts only your TV, plus `youtube.com` for
titles/artwork lookups (oEmbed and search) and the YouTube Lounge API when you link it.
Only when you ask, it checks GitHub for a newer release (*Settings → About*) and downloads
adb / scrcpy from Google and GitHub (*Tools*).
The browser extension sends tab addresses only to the Flingport app on the same computer and never
from private windows. Pairing certificates live in `~/.local/share/fling/atv/` (Linux),
`%LOCALAPPDATA%\Fling\atv\` (Windows) or the app's private storage (Android).
No analytics, no accounts.

## Documentation

| Document | What it covers |
|---|---|
| [Windows install guide](docs/install-windows.md) · [RU](docs/install-windows.ru.md) | Step by step: app, browser extension, first start, troubleshooting |
| [Remote access over Tailscale](docs/tailscale.md) · [RU](docs/tailscale.ru.md) | Control the TV away from home: setup, ACLs, what works remotely |
| [Smart View — Samsung and Miracast](docs/smart-view.md) · [RU](docs/smart-view.ru.md) | Screen mirroring (also in hotels over Wi‑Fi Direct), the Samsung remote, DLNA, resolution |
| [Architecture](docs/architecture.md) | Components, threading, the browser bridge, now-playing sources, files |
| [Protocols](docs/protocols.md) | Cast v2, Android TV Remote v2, ADB, YouTube Lounge, Bluetooth LE HID, the bridge API |
| [Development](docs/development.md) | Building, checks, testing on a real TV, translations, releases |
| [Security](SECURITY.md) | Verifying downloads, what protects you after the install |
| [Changelog](CHANGELOG.md) | What changed in each version |

<details>
<summary><b>Project layout</b></summary>

```text
desktop/             shared by Windows and Linux (PyQt6)
  fling_app.py       tray + panel + Connect TV window + help window
  fling_platform.py  everything OS-specific: paths, processes, autostart, hotkey, microphone
  fling_bridge.py    local HTTP bridge for the browser extensions (127.0.0.1 only)
  fling_help.py      texts of the built-in "How to use" guide (EN + RU, Windows variants)
  sf_icons.py        line icons in SF-Symbols style
  fling_remote.py    remote modes (mouse, numbers, media), favourite apps, scenes, sleep timer
  fling_media.py     what can be cast and how: formats, queues, playlists, slideshows, subtitles
  fling_settings.py  Settings window (Appearance, General, Remote, Casting, About)
  fling_themes.py    theme presets and the "As the system" resolution
  fling_devices.py   TV chooser window (search, cards, add by IP)
  fling_tailscale.py remote access over Tailscale: tailnet TVs, keep-alive, Settings page
  fling_tools.py     Tools window: find / install / update adb and scrcpy
  fling_samsung.py   Smart View: Samsung remote, Miracast / Wi-Fi Direct mirroring, DLNA, TV resolution
  fling_tvaudio.py   the Samsung TV behind an Android TV box: its own volume
  fling_fastkeys.py  remote keys over ADB: one open control-only scrcpy session per TV
  fling_live.py      TV screen (LIVE): the codec the TV encodes in hardware, scrcpy flags
  fling_welcome.py   first-run welcome: language, then an animated tour
guard/               fling-guard and fling-sign (Rust): signed file list, process allowlist, CPU watchdog
security/            the release public key (fling-release.pub)
windows/
  install.ps1        install from source / update / uninstall (install.cmd, uninstall.cmd)
  build.ps1          standalone Fling.exe + release zip (PyInstaller)
  setup-shortcuts.ps1  Start menu + `fling` command for the standalone build
linux/
  bt_remote.py       Bluetooth LE HID remote service (BlueZ D-Bus)
  fling              launcher (single instance, commands)
  fling-tui          terminal remote (bash + catt)
  install.sh         installer / uninstaller
macos/               the original Swift app with this port's changes, install.sh
extension/
  src/               background, popup, options, locales — one source for every browser
  build.py           → dist/chrome, dist/firefox, dist/safari + zips
  safari/            Xcode wrapper script for Safari
android/
  src/app/fling/     MainActivity, Ui, L (i18n), SettingsActivity; Atv (TV remote), Cast (Cast v2), Adb (ADB client),
                     Discovery (mDNS); Samsung, WebOs, Roku, PhilipsTv, Viera (network remotes of other TVs);
                     LiveActivity + Scrcpy (LIVE), FastKeys, GamepadActivity, IrRemote, TvAudio (TV behind a box),
                     AppsActivity, InstallActivity, CleanupActivity (the TV's apps), MediaServer (phone files)
  flavors/           github: self-update (Updater); play: no self-update
  tvagent/, tvkeyboard/, tvtool/   what Flingport installs or runs on the TV: Fling Agent, the keyboard, the helper
  res/, AndroidManifest.xml, build.gradle.kts, build.sh
docs/                guides, architecture, protocols, screenshots
```

</details>

## Credits

- **[Fling](https://github.com/tatianathevisionary/fling)** — the original macOS app, its idea,
  design, wording and protocol research. Created by **[Damion Rashford](https://github.com/damionrashford)**
  (author of the original code) and published by **[Tatiana](https://github.com/tatianathevisionary)**
  (repository owner). This port exists only because of their work.
- [catt](https://github.com/skorokithakis/catt) (BSD-2-Clause),
  [androidtvremote2](https://github.com/tronikos/androidtvremote2) (Apache-2.0),
  [pyytlounge](https://github.com/FabioGNR/pyytlounge) (MIT),
  [PyQt6](https://www.riverbankcomputing.com/software/pyqt/) (GPL-3.0),
  [python-sounddevice](https://github.com/spatialaudio/python-sounddevice) (MIT),
  [PyInstaller](https://pyinstaller.org/), BlueZ, Android platform-tools.

Details in [CREDITS.md](CREDITS.md).

## License

The code of this port is [MIT](LICENSE), © 2026 orfixe and the Fling port contributors. The
original Fling — its design, texts and idea — belongs to Damion Rashford and Tatiana; see
[NOTICE](NOTICE) and [CREDITS.md](CREDITS.md). The Windows build bundles third-party software
under its own licenses — PyQt6 (GPL-3.0; the complete source is this repository), scrcpy
(Apache-2.0) and others: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). Redistributing the
port means keeping these files and the in-app credit line with it.
