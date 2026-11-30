<p align="right"><a href="install-windows.md">🇬🇧 English</a> &nbsp;·&nbsp; <a href="install-windows.ru.md">🇷🇺 Русский</a></p>

# Flingport for Windows and the browser extension — step-by-step install

← [Back to the README](../README.md)

Flingport is an icon next to the clock that sends videos from your browser to the TV
(Chromecast / Google TV) and turns the PC into a remote: power, apps, d-pad, volume,
typing. It's a port, made with the authors' permission, of the macOS app
[Fling](https://github.com/tatianathevisionary/fling) by Damion Rashford and Tatiana.

Two parts:

1. **The Flingport app** on the PC — it talks to the TV.
2. **The Flingport extension** in the browser — tells the app which tab is open and adds a
   "cast" button to the browser. Flingport works without it (clipboard links, remote), but then
   "Cast this tab" only knows about Firefox.

## Requirements

| | |
|---|---|
| Windows | 10 (1809 or newer) or 11, 64-bit. ARM laptops (Snapdragon) too, via Windows 11's x64 emulation |
| TV | Chromecast, Google TV, or a TV with Android TV / Google TV built in |
| Network | PC and TV on the **same** network (same router / Wi-Fi) |
| Rights | no administrator needed — installs for your user only |

## Part 1. The app

### Option A — ready-made build (easiest)

1. Download **`Flingport-Setup-….exe`** from [Releases](https://github.com/orfixe/flingport/releases).
   *Optional:* **verify your download** — every release has `SHA256SUMS.txt` signed with the
   Flingport release key; [SECURITY.md](../SECURITY.md#is-my-copy-the-real-fling) shows the two
   commands. Only files that pass this check are the real Flingport.
2. Run it. **SmartScreen** may say "Windows protected your PC" — the setup isn't signed with a
   paid certificate. Click **More info → Run anyway**.
3. Pick the extras (desktop icon, start with Windows, *Install on TV* for `.apk` files, the `fling`
   command) and finish — Flingport starts. It installs for your user only, no admin rights needed.
4. To remove it: *Settings → Apps → Fling → Uninstall*. Your settings stay in `%APPDATA%\Fling`.
   Some antivirus products are wary of unsigned apps; if Fling.exe or fling-guard.exe lands in
   quarantine, add `%LOCALAPPDATA%\Programs\Fling` to the exclusions.

No Python needed — everything is bundled, scrcpy for LIVE included. Next to Flingport runs
**fling-guard**: it checks Flingport's files against the signed list and lets only those programs
(and trusted system ones) run as Flingport's helpers; see
[SECURITY.md](../SECURITY.md#what-protects-you-after-the-install-windows).

### Option B — from source

1. **Code → Download ZIP** (or `git clone https://github.com/orfixe/flingport.git`).
2. Double-click **`windows\install.cmd`**. It installs [uv](https://docs.astral.sh/uv/), a
   private Python 3.12, Qt, [catt](https://github.com/skorokithakis/catt) and Google's ADB
   (≈300 MB, 2–5 min) and starts Flingport.

Everything lives in `%LOCALAPPDATA%\Fling`; settings in `%APPDATA%\Fling\fling.json`.
Update: run `install.cmd` again. Remove: `uninstall.cmd`.

### First start

1. **Windows Firewall** asks whether Flingport (or Python) may use the network — tick
   **Private networks** → **Allow**. Without it Flingport can't find the TV.
2. The Flingport icon appears **bottom right, next to the clock** (click **^** if hidden and drag it
   onto the taskbar).
3. **Left-click** opens the panel, **right-click** the menu.
4. After ~10 s the TV's name shows at the bottom of the panel with a green dot.
5. **Pair the remote once:** "Pair with TV" → type the 6-character code shown on the TV.
   For the real title and artwork of whatever plays on the TV, open **Connect TV… → Find and
   connect everything** and enable ADB as the window explains.
6. If adb or scrcpy is missing (a source install, or you prefer your own copy), open **Tools…**
   in the tray menu (or `fling tools`): it lists the copies found on the PC, lets you pick one
   and installs or updates them with a progress bar. Its **Catalog** tab installs free apps on the
   TV over ADB (VLC, Kodi, Jellyfin, Moonlight, LocalSend, Tailscale, Material Files, F-Droid) and
   FFmpeg on the PC, from official sources only, each file checked before it is installed.

## Part 2. The browser extension

A Flingport button in the toolbar (cast, pause, seek, volume, remote), "Cast … to TV" in the
right-click menu on links and videos, and **Alt+Shift+C**. If the page's video is already
playing, the TV resumes at the same spot.

Files: `%LOCALAPPDATA%\Programs\Fling\extension` after the setup, `%LOCALAPPDATA%\Fling\extension` after a
source install, or `flingport-chrome-…zip` / `flingport-firefox-…zip` on the Releases page.

### Chrome, Edge, Brave, Opera, Vivaldi, Yandex

1. Open `chrome://extensions` (Edge: `edge://extensions`).
2. Turn on **Developer mode**.
3. **Load unpacked** → choose the **`extension\chrome`** folder.
4. Pin Flingport via the puzzle icon 🧩. Click it: a green dot and your TV's name mean it works.

Keep the folder where it is — the browser loads the extension from it.

### Firefox

Until the extension is on addons.mozilla.org, regular Firefox loads it temporarily (until restart):
`about:debugging#/runtime/this-firefox` → **Load Temporary Add-on…** → `flingport-firefox-…zip`.
Permanently: Firefox Developer Edition / Nightly with `xpinstall.signatures.required = false`,
then `about:addons` → ⚙ → **Install Add-on From File…**.

### Safari (Mac)

Safari is Mac-only, so its extension works with Flingport running on that Mac
(`python3 desktop/fling_app.py`). Build with Xcode: `./extension/safari/build-safari.sh`, open
the resulting `Fling.app` once, allow unsigned extensions in Safari's Develop menu, and enable
Flingport in Safari → Settings → Extensions.

### Extension settings

- **Let Flingport see which tab is open** — the address goes only to Flingport on this computer
  (127.0.0.1). Private windows are never shared.
- **Pause the video here after casting.**
- **Notify when the video changes** — same switch as in the panel.
- **Remember recent casts** — the list under the Flingport button; kept only in this browser.

## Everyday use

| What | How |
|---|---|
| Cast the tab | the extension's button, **Alt+Shift+C** in the browser, or **Win+Shift+C** anywhere (**Ctrl+Alt+Shift+C** if another app owns it — the panel shows which; change it in Settings → Casting) |
| Cast a link | copy it → "Cast copied link", or right-click the link → "Cast link to TV" |
| Pause / seek | Space, ← / → in the panel or the extension popup |
| Install an app on the TV | Android badge in the panel → *Install APK…*, or right-click an `.apk` in Explorer → *Install on TV (Flingport)*. Needs ADB (*Connect TV…* → ADB) |
| TV arrows | the arrow keys on the keyboard while the panel is open, the arrows in the panel, or scroll over the panel |
| Remote modes | under the app grid: Arrows, Mouse (click the pad: the mouse drives the TV's pointer; Alt or Esc gives it back), Numbers, Media |
| Favourite apps, scenes, sleep timer | pin apps per TV; the **…** menu in the remote has scenes, the sleep timer and Turn on / Turn off |
| Files, playlists, slideshows | drop files or folders on the panel, or *Files from this computer to the TV…*: they play as a queue with shuffle / repeat; subtitles next to a video are found automatically |
| TV screen (LIVE) | **LIVE** at the top of the panel: the TV's screen in the panel, the mouse as the TV pointer (scrcpy, needs ADB) |
| Apps for the TV | *Tools… → Catalog* (or `fling catalog`): install, update, open or remove VLC, Kodi, Jellyfin, Tailscale and more, from official sources |
| Away from home | remote access over Tailscale: *Settings → Remote access* and the **Via Tailscale** group in the TV chooser — see [Remote access over Tailscale](tailscale.md) |
| Settings, themes | the gear in the panel's corner or *Settings…* in the tray menu: 11 themes, accent colour, "As the system", remote and casting options, About |
| Next-video notifications | on by default (green bell); click "Notify when the video changes" to turn off (red bell) |
| Guide, compact view | the **?** and ⤡ buttons in the panel's top-right corner. Compact view keeps the artwork and ⏪ ⏯ ⏩ ⏹ keys — labels show on hover |
| Language, light / dark | the globe (RU \| EN) and the moon (Auto \| Light \| Dark) at the bottom of the panel |
| Start with Windows | "Start at login" |
| Commands | `fling`, `fling setup`, `fling settings`, `fling about`, `fling tools`, `fling catalog`, `fling cast-tab`, `fling clip`, `fling screenshot`, `fling install-apk app.apk`, `fling send file…`, `fling play file/folder/playlist…`, `fling slideshow folder`, `fling next` / `fling prev`, `fling scene "Name"`, `fling sleep-timer 30`, `fling tv-on` / `fling tv-off`, `fling help`, `fling quit` |

## Troubleshooting

| Symptom | Fix |
|---|---|
| "No device found" | Same network? Allow Fling/Python on **Private** networks in Windows Firewall; set your network profile to **Private**. VPNs, guest Wi-Fi and router "client isolation" block discovery — add the TV by IP (**Select** in the panel footer → Add by IP) |
| Extension says the app isn't running | Start Flingport. If port 47613 is taken, set `"bridge_port"` in `fling.json` and the same port in the extension settings |
| "Cast this tab" is grey | Install the extension and open a video tab |
| Pause ignored on YouTube | Pair the remote — YouTube on the TV ignores Cast pause |
| Mic silent | Settings → Privacy & security → Microphone → allow desktop apps. On laptops with vendor audio effects (Realtek, Intel, AMD, Dolby) try turning noise suppression off in the vendor's app |
| Win+Shift+C does nothing | Another app (often vendor laptop utilities or GPU overlays) owns it; Flingport falls back to Ctrl+Alt+Shift+C; pick another key in Settings → Casting |
| Black panel corners (Remote Desktop, VM, old graphics driver) | Usually detected automatically; otherwise add `"solid_panel": true` to `fling.json` |
| "ADB is not installed", LIVE doesn't start | Open **Tools…** in the tray menu and install adb / scrcpy, or pick a copy you already have |
| A TV added over Tailscale doesn't answer | Is Tailscale on and signed in on both the PC and the TV? The footer shows *via Tailscale · no connection* until it is back; see [Remote access over Tailscale](tailscale.md) |
| Antivirus removed Fling.exe or fling-guard.exe | Restore it and add an exclusion, or use Option B |
| Not sure the download is genuine | Check it as [SECURITY.md](../SECURITY.md#is-my-copy-the-real-fling) explains; a file that fails the check is not Flingport |

Log: `%LOCALAPPDATA%\Fling\logs\app.log` — attach the last lines when you report a problem.

## Updating and removing

- **Setup:** run the new `Flingport-Setup-….exe` over the old one; it closes Flingport, updates it and
  keeps pairing and settings. To remove: *Settings → Apps → Flingport → Uninstall*; to also forget
  pairing and settings, delete `%APPDATA%\Fling` and `%LOCALAPPDATA%\Fling`.
- **From source:** update with `git pull` and `windows\install.cmd`; remove with `windows\uninstall.cmd`.
- Remove the extension on the browser's extensions page.
- The TV keeps "Fling (Windows)" in its list of remotes; you can remove it in the TV's settings.

## Privacy

Everything stays on your network. Flingport only talks to your TV and youtube.com (titles and
artwork). Only when you ask, it downloads adb / scrcpy and the Catalog's apps from their official
publishers. Over Tailscale it only reads the Tailscale status and never changes its settings.
The extension sends the tab address only to Flingport on the same computer.
No analytics, no accounts, no servers.
