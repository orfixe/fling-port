# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

Flingport is a port of [Fling](https://github.com/tatianathevisionary/fling)
by Damion Rashford and Tatiana; see [CREDITS.md](CREDITS.md).

## [Unreleased]

## [0.10.8] - 2026-12-05

### Added
- Android: an error now offers its fix in place, as a button in the error line: "Ask on the TV" (asks the TV for debugging access again, with a countdown), "Retry", "Reconnect", "Pair again", "Choose TV", "Wi-Fi", "Allow" (microphone). Nothing sends you to Settings → "First steps" any more; only a TV whose debugging is switched off gets "How to switch it on", which opens the setup right at that step. When debugging worked before and the TV stops allowing it, Flingport asks the TV once by itself.
- Android: "First steps" open at the first unfinished step for the current TV, not at the TV list.
- Android: under the TV's volume slider, "<box> volume: 15 of 15" opens the box's own slider; it opens by itself only while the box is below its top, and stays as you open or close it.

### Changed
- Android remote: the arrows ring sits in the middle; the volume rocker beside it is gone. One volume control at a time: a slider with mute when the level is known, else − 🔇 + keys.
- Android: the volume slider looks like the system's: a thick bar in the theme's colour with a thin handle, the value above the finger while dragging, a tick on every 5 %. A tap far from the handle moves it one step, not to the finger (no more jumps to 100). TalkBack and the D-pad can change it.
- Android: typing in "Type on TV" goes to the TV letter by letter as you type, and a deleted letter is deleted on the TV; the keyboard's action key is the TV's Enter.
- Android: app tiles in the strip are as wide as their names ("YouT…" before) and the next one fades out at the edge; the volume line names its device above the slider instead of a running marquee; the TV info (⋯) buttons no longer repeat "TV".
- Android: after the TV drops the remote (it slept, its remote service restarted) Flingport connects again by itself (1, 2, 4 … 30 s); keys pressed meanwhile wait up to 2 s instead of erroring; after 5 s of "Connecting…" a "Reconnect" button shows. The dot, the title and the error line now say the same thing.
- Android: the pairing code field takes only 0–9 and A–F (O becomes 0); a wrong code keeps the same code valid on the TV to fix the typo.
- Android: one main volume control for any set of devices, the one that really sets the loudness: an Android TV itself; the TV behind a box (over its network remote, or its keys over HDMI-CEC when the box passes them on); an AV receiver or soundbar the sound goes through (CEC System Audio; a slider when it answers as a UPnP renderer, else its keys). The phone's volume keys go to the same device; the box and the TV stay a tap away under it, the box's line opening by itself only below its top. What the box's HDMI-CEC says is read from the box (the TV's and the receiver's names and makers, whether the box passes its volume keys on: then no box slider), as on the PC. Without ADB, an Android TV's own level comes from the remote session. Not tried with a real receiver yet.

### Fixed
- Android and macOS: text typed for an Android TV / Google TV over its network remote was dropped by the TV (it ignores edits without its current text-field number); it arrives now. Checked on a real Google TV box from Android; the macOS build only through CI.
- Android: the box's volume line could not be hidden while the box was below its top.
- Android: the background Chromecast check no longer shows "Couldn't reach the TV" every few seconds while the remote works, and no longer covers an error you caused.
- Android: a TV that answered the remote slowly (waking up, restarting its remote service) no longer makes Flingport forget the pairing; it is forgotten only after the TV keeps rejecting the certificate for over a minute. Cancelling a pairing keeps the old one.

## [0.10.7] - 2026-12-04

### Added
- PC: Settings → Panel layout: presets «Крестик» (D-pad) and «Медиа» (Media). «Крестик»: the TV row with power, a bigger ring, Back, Home and volume. «Медиа»: now playing, play / pause, previous / next, seek and volume; no apps or keyboard. "Remote" picks the tabs or one page (D-pad, Media) without tabs.
- PC: Settings → Panel layout → "Keys" (Tonal, Filled, Outline, No fill) and "Shape" (Round, Rounded, Square) for the remote's keys; a pressed key shrinks a little when Windows animations are on.
- PC: Kodi as a TV of its own: JSON-RPC over HTTP (port 8080). Keys, typing, volume, play / pause, links and files in Kodi's player, YouTube through Kodi's YouTube add-on. When Kodi's web server asks for a login, Flingport asks once and keeps it.
- PC: any other DLNA MediaRenderer (Hisense, TCL, Sharp, a receiver) as a TV of its own, when nothing else answers at its address (players on a PC, phone or NAS are not listed): files and links over AVTransport, volume and mute over RenderingControl, play / pause / stop.
- PC: an Amazon Fire TV over ADB is shown as "Fire TV"; YouTube and Prime Video open under Amazon's packages. The ADB step names Fire TV's "ADB debugging" switch.
- PC: "Not needed" beside "Pair with TV" hides the pairing offer for this TV when the remote already works. Pairing stays in "Connect TV…"; a TV that forgot this PC shows the offer again.

### Changed
- PC: the card of what plays on the TV shows the whole 16:9 cover instead of a narrow strip of it; a new cover fades in over the previous one, the progress bar glides, and "Link YouTube" stands under the keys and only while the video or its time is not known. On a low screen (1366×768, 1080p at 150 %) the cover is a strip, so the title, the bar and the keys stay in view, and the mouse wheel scrolls a panel taller than the screen instead of going to the TV.
- PC: a long title on that card takes two lines and ends in "…" (it was cut at the top and bottom); a square or upright cover (an album, a poster) is shown whole; the empty card follows the theme; the times under the bar are easier to read.
- PC panel: a height change glides instead of jumping (an error line, the F1 help, the typing field, the compact view): the edge away from the taskbar travels and the rows by the taskbar stay where they are. Windows only, with a see-through panel and with Windows' "Animation effects" on; it lands on whole pixels at 100–200 % scaling. Opening a view, LIVE, a scrolled or screen-high panel still change at once.
- PC panel: every key eases its hover and press in the same way (the corner buttons, the tabs, menu rows, app tiles, chips, the power key, the small text keys, the media keys); before, most of them switched colour at once and a few faded.
- PC panel: the volume knob glides to a level that came from the TV or from a key, and follows the finger at once while dragged.
- PC panel: switching Arrows / Mouse / Numbers / Media fades the new keys in.
- PC panel: menu rows start at the same gutter as the rest of the panel.

### Fixed
- Browser extension and PC: a YouTube video sent from a tab where another audio track (a dub) is picked now plays with that track on the TV; it always started with the video's original one. The extension reads the track from the page's player and Flingport asks the TV's YouTube app for it once the video starts (Chromecast / Google TV). Not tried on a real TV yet.
- PC: the cover of what plays on the TV sometimes never appeared (an empty card with a triangle) when the network dropped the first request; it is asked for again now, and a cover seen once shows at once the next time.
- PC, English: a video's or a page's title and a channel's name are shown as they are; Russian words in them were replaced by the interface's own phrases.
- PC: with no TV chosen the panel no longer offers "Pair with TV" and "Turn TV on".
- PC (Linux): the panel no longer takes keys typed in other programs. It stayed open over other windows and what was typed elsewhere went to the TV; it now gets keys only while it is the active window and hides once another program is active.
- PC: LG, Roku, Philips, Panasonic over the network, checked against protocol emulators (still no real set): LG registers with the signed app manifest real clients send; a Roku TV on Wi-Fi and a Philips with both adapters are woken by the MAC of the adapter in use; Play on 2011–2015 Philips (JointSpace API 1) is PlayPause, the key those sets know.
- PC panel, Russian: the "keyboard drives the TV" strip wrapped onto a second line; it is shorter and always one line (cut with "…" if a font is wider).
- Screenshots (docs/screenshots/shoot.py): the windows were filled with the system's window colour, not the theme's; the script no longer looks for TVs on the real network.

## [0.10.6] - 2026-12-02

### Fixed
- macOS: the app said it was version 0.3.2 (in its log, to the browser extension and in its requests) whatever the release; it carries the release's version now.

### Changed
- PC, a box plugged into a TV: volume over HDMI-CEC is a choice in Settings → Remote ("HDMI-CEC"), not something Flingport turns on by itself. Before, a box whose TV had no network volume got its HDMI-CEC volume forwarding switched on after half a minute, and its own slider disappeared.
- PC: what the box's HDMI-CEC says is read, not guessed: the TV's maker (any maker), an AV receiver or soundbar on the bus and whether the sound goes through it, and whether the box already passes its volume keys on. A box that forwards them shows the − / + keys and no slider; the guess from "the level didn't move" is gone.
- PC: "HDMI-CEC" is offered behind any TV but a lone Samsung (it ignores CEC volume), and always when a receiver or soundbar is on the bus; Settings names the receiver.

## [0.10.5] - 2026-12-02

### Fixed
- PC, volume: the panel's slider over ADB did nothing on Android 14 without Fling Agent — the TV accepts the "set volume" command and ignores it (seen on Google TV 14). The level is now read back and what is missing is walked with the volume keys. The slider shows the TV's own level, not the Cast app's, so it no longer jumps back after a refresh.
- PC, volume: the TV-volume slider (a paired Android TV) stayed for good on a level the TV did not reach (its own limit, a dropped session); it returns to the TV's level when the walk ends. Choosing another TV no longer shows the last TV's level.
- macOS: the volume slider no longer jumps back after a drag: a level just asked for is not replaced by an older answer of the TV (Cast, LG).
- macOS: Philips and Panasonic end on the level the slider stopped at (levels sent during a drag could arrive out of order and leave the TV on an older one).
- macOS: another TV chosen starts without the last TV's volume slider, and a volume change still on its way is not sent to it.
- macOS: no volume slider that does nothing for a Samsung that is not connected yet (its volume is the remote's keys).
- PC, Android TV and Google TV: "Turn off the TV", "Turn on the TV" and the sleep timer decide by what the TV says once the remote session is up. Before, with the session just reconnecting they sent SLEEP / WAKEUP, which Google TV ignores over the remote (seen on a Google TV 14 emulator): the timer fired and the TV stayed on.
- PC: an app tile the TV refuses to open over the remote (Google TV refuses "market://launch" links) now says so on the panel and points to ADB; it did nothing, silently.
- macOS: the sleep timer, a scene's "Turn off the TV" and "Turn off the TV" in the "⋯" menu no longer turn on a Samsung that already sleeps (its power key toggles; the TV is asked first).
- macOS: play / pause on a Samsung and a Panasonic sends pause and play in turn (it always sent "play").
- macOS: an LG TV added by IP does not ask "Allow?" again once its id is known or its address changes (the key is kept under its id and its address).
- macOS: "Turn on the TV" reaches a Roku that went off after its last answer.
- macOS: the search for Samsung, LG, Roku, Philips and Panasonic TVs goes out of every network the Mac is on, not only the one the system prefers.

## [0.10.4] - 2026-12-01

### Changed
- PC: fewer words and no doubled controls. The panel says once that the browser extension is missing (it said it twice); Connect TV opens without its introduction, and its ADB card keeps one "Install ADB" button instead of a button and a link; the tray menu has no "About Flingport…" (it is a page of Settings); the Catalog's introduction, the TV chooser's footnote and the "Stay connected while the TV sleeps" note are one sentence each.

### Fixed
- PC: the sleep timer, a scene's "Turn off the TV" / "Turn on the TV" and the "⋯" menu now work on a Samsung, LG, Roku, Philips and Panasonic TV (they answered "no connection to the remote or ADB" and the TV stayed on). A Samsung that already sleeps is not turned on by the timer.
- PC: "Turn on" for a Samsung no longer takes the remote back to that TV when another TV was chosen meanwhile.
- PC: play / pause on a Samsung and a Panasonic sends pause and play in turn (it always sent "play").
- PC: Roku, Philips, Panasonic: presses made while the TV did not answer are dropped after 6 s instead of all arriving when it is back.
- PC: an LG TV is known by its MAC as well as its address, so it does not ask "Allow?" again after its address changes; an LG with Chromecast built in is one line in the TV list, not two.
- PC: a Samsung app tile pressed after the connection dropped connects again (as a key does).
- PC: the search for Samsung, LG, Roku, Philips and Panasonic TVs goes out of every network the computer is on, not only the one the system prefers (a VPN or a virtual adapter could hide every TV).
- Linux: a gateway port that was switched off closes at once (it accepted one more connection) and can be opened again right away.

## [0.10.3] - 2026-12-01

### Fixed
- A Samsung TV's own apps: a renamed tile no longer hides another app in "+" (PC), and its own app is not offered again (macOS); another TV starts without the last one's list (PC); such a tile can be a custom button (Android).
- Android: a Samsung link that failed while sending was not opened again (the ping, the held keys and the app-list request closed it without saying so).

## [0.10.2] - 2026-12-01

### Changed
- PC, macOS: a Samsung TV's line under its name says "Samsung", without "network remote"; on the PC the words are gone everywhere (the Connect TV cards, Settings, Help): it is "the remote".

### Added
- PC, Android, macOS: a Samsung TV's own apps. The "+" tile lists the apps the TV says it has; a tile opens that very app by the id the TV gave.

### Fixed
- Android: the first-steps tour crashed the app when it was closed while it moved to the next step.

## [0.10.1] - 2026-12-01

### Added
- **Mac scenes for work.** New steps: cast the browser tab, the copied link or a given link, type text on the TV, take a TV screenshot (saved, not opened), open LIVE; a key can be pressed several times, and scenes can press arrows, stop, next / previous, volume, captions and info. Ready-made scenes in the Scenes menu open in the editor, nothing runs or is saved until asked. A link longer than 2000 characters is refused.

### Changed
- macOS: the remote's arrows are one ring around OK (a click anywhere in a quarter of the ring is that arrow); Back and Home are wide named keys under it; the power key is red and apart from its neighbours. An arrow held with the mouse repeats until released; VoiceOver names the arrows.

- PC scenes: the screenshot step only saves the picture (it used to open it, in front of everything); a link longer than 2000 characters is refused instead of cut.

### Fixed
- macOS: a TV that answers only on its ADB port (wireless debugging) was shown offline; text typed while the remote session is down goes over ADB instead of an error (not after a timeout: the TV may have got it).
- macOS: the TV volume slider of a box on HDMI‑CEC fixed volume (its level stays at the top, its keys move the TV) jumped back after every drag; such a box gets the volume keys. A new slider value waits for the walk in flight, and a key that doesn't go out ends the walk.
- macOS: opening an app waited 8 s when Android 14 had frozen Fling Agent in the background; a 1 s check first, then the remote opens it at once.
- macOS: one saved ADB port of the wrong type (written by hand as text) made Flingport forget every TV's ADB port.
- macOS: one saved scene with a step this version doesn't know hid every scene; the others load now, and that one stays in storage for a newer version.

## [0.10.0] - 2026-12-01

### Added
- **The remote's keys, on the phone and the computer.** The arrows are one ring around OK; Back and Home are wide named keys under it (they stood in the arrows' row); the power key is red and apart from its neighbours. Android: the volume is a rocker beside the ring with mute under it (a row of keys again when its block is moved, or in Touchpad / Mouse mode), and more app tiles than a row holds scroll sideways (a long press opens the grid to arrange them).
- **PC scenes for work.** New steps: cast the browser tab, the copied link or a given link, type text on the TV, take a TV screenshot, open LIVE; a key can be pressed several times, and scenes can press arrows, stop, next / previous, volume, captions and info. Ready-made scenes in the Scenes menu (they open in the editor, nothing runs until asked): browser tab to the TV, copied link to the TV, TV screenshot, app check, TV screen on the computer, end of work.
- Android: "Add by address" takes a device where only network debugging answers.
- Logs: what the TV search found, the remote link's real error, and why the app last stopped (a freeze with the main thread's stack, a low-memory kill).
- Tests that drive Flingport against a TV and check the result on the TV itself: `desktop/tests/e2e_virtual_tv.py` (an Android TV emulator or a real TV: keys, apps, volume, screenshot, scenes, power, Cast), `e2e_samsung.py`, `e2e_live.py`.
- Windows: the "Cast tab" shortcut (Win+Shift+C) can be changed in Settings → Casting: click it and press the new keys; Default brings Win+Shift+C back. If another app owns the chosen keys, the page says which one works.
- README GIFs: controls.gif names the TV behind a box (HDMI‑CEC, two volume sliders); extension.gif says where to change the shortcut.

### Fixed
- **Android: the TV chooser froze and the app died behind a VPN.** A VPN in TUN mode also counts as Wi‑Fi, so the search swept the proxy's 198.18.x range, where every address answers: hundreds of "ADB devices" and a redraw for each. VPN networks and non-home addresses are skipped, an address that answers on a closed port is not a device, the list is capped and redrawn at most four times a second.
- Android: a TV was lost when mDNS gave its IPv6 address first (Android 14+); TVs of another Wi‑Fi stayed in the list; the search could stall or spin.
- **"The TV is off or asleep" while it was being driven.** Android: the online check now tries ADB too, and a remote link that fails while ADB works is logged, not shown every few seconds. PC: the same guard compared with words the message no longer uses.
- **Volume sliders.** Android: moves of the slider started overlapping bursts of keys; one walk now, reading the TV's level before every few keys. PC: the same for the box's slider. A box on HDMI‑CEC fixed volume (its level stays at the top, its keys move the TV) has no slider.
- Android: the box's CEC TV was asked for again every 3 s while there was no answer; once in 10 minutes now.
- PC: opening an app waited 8 s when Android 14 had frozen Fling Agent in the background; a 1 s check first, then ADB opens it at once.
- PC: Connect TV is a window of its own (in the panel's place its lower cards were cut off).
- Android: pairing ADB by code crashed on Android 8–12 (it needs Android 12, and says so now); Back in the app list cleared nothing on Android 16.
- Windows: the Cast-tab shortcut page says when no key could be taken, and the labels follow the key Windows gave after Esc.

## [0.9.0] - 2026-11-30

### Added
- **macOS: features from the PC version.** Add TV by IP… and Forget a TV in the TV chooser; the sleep timer and "Turn off the TV" turn LG / Roku / Philips / Panasonic off without toggling. The TV helper (asked once): Fling Agent and the icon reader over ADB give the tiles the TV's own app names and icons, "Add an app from the TV", and Dimming (Off, 20–80 %) in ⋯. Optimise TV… in the ADB block (pm disable-user only, Safe / Caution / Expert, Restore all). Settings → Panel layout (presets, block order, hidden blocks, tiles per row, key size) and the pinned remote window. Built and unit-tested in CI; not yet tried on a real Mac.

## [0.8.10] - 2026-11-30

### Changed
- **README**: an animated cover (the Windows panel, the browser extension, KDE Plasma and Android going through the 11 themes) and below it the remote's modes on the PC and on the phone, each with the task it is for. Shots are made from the real apps on demo data: `docs/screenshots/make_hero_gif.py`.
- **Desktop**: the speaker by the volume sliders is a thin line icon like the others (it was a filled grey blot); the TV's and the box's sliders end at the same point.
- **Android**: sliders don't take the touch until the finger moves sideways, so the page scrolls over them. Version, updates and authorship are in Settings → About the project only.
- **TV keyboard** (versionCode 4) is signed with the release key.
- The name Flingport in three places the rename missed: a Tailscale hint in English, Linux notifications, the Linux uninstaller. English tooltip for the accent "From the theme".

### Removed
- Desktop: three functions nothing called (Samsung transport, Tailscale `set_net`, tools `scan_all`).

## [0.8.9] - 2026-11-30

### Added
- **Dimming** (desktop): More (⋯) → Dimming darkens the picture with a black layer, 20–80 % or off; `fling dim N` from the command line. Needs ADB and Fling Agent 0.10.0 on the TV. The TV's backlight stays as it is (a box behind HDMI can't reach it).
- **macOS: LG webOS, Roku, Philips and Panasonic TVs** over their own network remotes, ported from the Windows/Linux version: search, keys, typing, the TV's apps (LG, Roku), casting files and links, volume, power and Wake-on-LAN. Built and unit-tested in CI; not yet tried on a real Mac with these TVs.

### Changed
- **Fling Agent 0.10.0** (TV helper app): target SDK 35, so Google Play Protect no longer blocks it as "built for an older version of Android"; the lasting service is declared `specialUse`, receivers are not exported; the dimming layer is kept across reboots. The PC app installs the update on the TV over ADB.
- **New name: Flingport** (was Fling): one word that a search finds, instead of a name shared with dozens of apps. App names on Windows, Linux, macOS, Android and the browser extension, windows, tray, notifications, installer, Start menu shortcut, help and README. Credits to the original Fling stay as they are.
- What stays the same, so nothing breaks for people who have it installed: the Android package (app.fling), settings folders and fling.json, the `fling` command, file names in releases (Fling-Setup-….exe, Fling.apk), the name TVs know this remote by ("Fling (Windows)" and so on: no new "Allow?" on the TV), the repository address.
- Windows: the old "Fling" shortcuts in Start, on the desktop and in Send to are removed by the setup and made again as "Flingport".

## [0.8.8] - 2026-11-30

### Changed (desktop)
- Authorship wording everywhere (app footers on PC and Android, About, extension, installer, README, CREDITS, NOTICE, file headers): "port, made with the authors' permission" instead of "unofficial port" — the authors licensed Fling under BSL-1.0 and accept changes from this port.
- Windows: Fling's own windows (Settings, Help, Connect TV, Tools, ADB console, Optimise TV) open next to the panel instead of closing it; the panel hides on a click into another program.
- The paperclip (Pin the remote) moved next to ⋯ and power in "On the TV"; in the pinned remote Esc unpins, Esc again closes the panel.
- **Fling's windows open in place of the panel** (TV chooser, Connect TV, How to use, ADB console, Optimise TV): the panel grows to the window's size with its right and bottom edges in place, the window slides in; ← or Esc brings the remote back. Settings and Catalog stay separate windows; the Catalog tab comes first, then Tools.
- The menu under the TV's name in the footer lists only the other TVs; "Find TV…" and "Add TV by IP…" are gone from it (the "Select" button next to it opens the chooser with both). With no other TV, the click opens the chooser.
- Hiding "Now playing and casting" in Settings → Panel layout now hides the playing card too (YouTube and casts); the remote keeps working.

### Fixed (desktop)
- Catalog and Tools: after an install finished or was cancelled the card stayed on its last step ("Checking that the app is on the TV…") until the window was reopened.

## [0.8.7] - 2026-11-30

### Removed (desktop)
- The Mic key in the panel: TV voice search opened and closed at once (Android TV boxes take voice only from their own remote).

## [0.8.6] - 2026-11-30

### Changed (Android)
- YouTube card: the CC, "On the phone" and "Track" keys are removed: YouTube on the TV ignored them or handled them unreliably.

### Fixed (Android)
- **Each phone pairs under its own name** ("Fling (<the phone's name>)"): the TV keeps one pairing per
  name, so two phones paired as "Fling (Android)" unpaired each other.
- No "The phone isn't connected to Wi‑Fi" / "different Wi‑Fi networks" when the TV answers: the real
  error is shown.
- The animation of the TV's menus (First steps, the empty TV list) no longer shows the name and the
  network address of the box it was recorded on.
- **Pin puts the remote at the top of the screen and keeps it there.** Tapping the pin eases the page
  so the remote's top is at the top of the screen; the page gives a quarter of the finger's travel and returns as soon
  as the finger lifts, with no coasting; the same after Fling is closed and opened. A remote
  taller than the screen scrolls inside itself. The pin key shrinks and springs back as its icon
  changes. Before, a pinned remote lost its place after a cold start and the page scrolled freely.

### Changed (Android)
- **Optimise TV: a liability line.** In red under the warning and in the "Disable…?" window: the
  changes are at the person's own risk, Fling and its authors accept no liability. The same text as
  on the computer.

### Added (desktop)
- **Pinned remote**: the paperclip in the panel's header turns the panel into a small window with only the
  d-pad, Back / Home, volume, power and the app tiles. Moved by its header, resized by its edges (the keys
  scale), optional «Always on top». Position, size and on-top are kept in fling.json and restored on start.
  The paperclip in that window puts it back into the panel; the tray click brings it to the front.

### Changed (desktop)
- **Panel buttons, one place each.** Default block order: On the TV, Arrows and modes, Volume, Apps,
  Keyboard and mic, Tab and casting. The missing browser extension is one line with Install. Screenshot
  lives only in the ADB keys. Power and ⋯ are 32 px,
  power has a tooltip before pairing. Keyboard and Mic are labelled keys like the volume ones. Theme and
  Language tooltips; the catalog button in the footer has its own icon.
- **The green Android in the footer opens ADB keys right in the panel**: a grid of icon keys (screenshot,
  TV screen, TV settings, apps, developer options, close app, APK, console, optimise, disconnect,
  reboot) instead of a text menu. A second click folds it.
- Smoother motion: keys fade on hover and release, the panel fades in, the ADB keys fade in; no motion when Windows animations are off.
- Motion, the same 160 ms everywhere: the cast card, warnings, the PIN and YouTube rows fade in; the highlight slides between the mode tabs and in theme / language switches; switches slide their knob; app tiles fade on hover and release; the LIVE morph takes 200 ms instead of 300.
- The menu under the TV's name in the panel's footer no longer repeats that TV (with two ticks): it lists
  only the other TVs, then Find TV… and Add TV by IP…
- Desktop texts: shorter messages without filler in both languages (guide, welcome tour, Connect TV,
  Optimise TV), button names in quotes, broken English fixed; "How to use…", "About Fling…" and
  "Report for the developer…" end with an ellipsis everywhere.

### Added (desktop)
- **Fling Agent 0.9.0 (versionCode 6): a control link.** Socket `fling-agent` over `adb forward`, one JSON
  object per line, protocol 1 with a hello listing the agent's features: ping, now (app in front, screen,
  volume, media sessions), launch (package or link), volume (read, set, step, mute), health, and pushed
  events (app in front, media, volume, screen, apps installed / removed). Fling opens apps, reads now-playing
  and sets the volume through it, and reads now-playing when the TV says something changed instead of every
  4–6 s. Older agents keep working over the ADB shell.
- The agent's heat notification: "Let it cool down." / «Дайте ему остыть.»
- **Faster start and a lighter tray** (median of 3 runs, offscreen, two Android emulators running on the
  same PC; empty settings / one paired TV):
  - start to tray: 323 / 347 ms → 263 / 266 ms; `import fling_app` 167 / 162 ms → 132 / 134 ms;
    the panel built in 85 / 113 ms → 70 / 70 ms;
  - panel refresh with a TV: 13.0 ms → 0.5 ms; opening the panel with a TV: 31.5 / 17.3 ms → 14.2 / 3.7 ms
    (first / later);
  - idle with a TV: 5.7 → about 1 ms CPU per second; the tray timer wakes every 10 s instead of 2 s
    while the panel is closed and nothing plays.
  How: the adb / scrcpy path search (every PATH folder) is kept for 10 s and redone when the Tools
  window changes a tool; the download clients load the system certificates on first use, not at import;
  tar / zip / XML and the Optimise TV window load when needed; the panel's app-wide key filter is on only
  while the panel is shown; English texts are translated once per string.

### Fixed (desktop)
- A fling.json that holds valid JSON but not an object (`[]`, `null`) no longer stops Fling from starting.
- Two catalog install errors were shown in Russian in the English UI.
- An unreadable fling.json is kept as `fling.json.bad-<time>` (and logged) before the next save
  replaces it, so the TV pairing tokens in it can be recovered. A fling.json with a UTF‑8 BOM is read.
- Appearance: Cancel after picking a custom colour no longer saves that colour with the next Apply.
- Appearance: the custom colour field opens without a pause.
- Panel layout: the preview shrinks with a narrow Settings window instead of being cut off on the
  right, and a tall panel is shown whole.
- Optimise TV: no empty gap above the warning before the TV is read.
- LIVE follows the chosen TV: switching TVs restarted nothing, and the picture, mouse and keys
  stayed on the previous TV while the header named the new one.
- A fling.json whose `device` / `devices` are not TV entries no longer stops Fling from starting.
- A panel taller than the screen scrolls to the ADB keys opened from the footer Android; they
  opened below the visible part and pushed the footer out of view.
- An arrow or volume key held while the panel or LIVE hides no longer keeps repeating on the TV.

### Added (browser extension)
- **"Cast to the TV?" on YouTube.** On a YouTube video page a small card asks whether to cast the video
  and shows the device it goes to (with several TVs, a list to pick from); Cast switches to that TV and
  casts from the current moment. Once per video, never in private windows, gone after 20 s; "Don't ask
  again" turns it off. It needs access to youtube.com, which is optional: the popup's "Offer to cast
  YouTube videos — Turn on" (or the options page) asks the browser once, so updating the extension asks
  for nothing new.

## [0.8.5] - 2026-11-30

### Added (desktop)
- A **Catalog & tools** button in the panel's footer, next to the Android mark: opens the Catalog of TV
  apps (the Tools tab is next to it). Before, it was only in the icon menu.
- **ezMod in the Catalog** (a store of apps and mods for Android TV), from ezmod.ru's own link. The site
  publishes no checksum or version, so this source is checked by the developer's pinned signing key only
  (a file signed by anyone else is refused) — the card says so and shows the file's date on the site.
  Installed over the copy on a Mi TV Stick (same key, data kept).
- **Ten more TV apps in the Catalog**, all free: SmartTube, NewPipe, TV Bro, Just Player, mpv, Nova
  Video Player, Wholphin (GitHub releases, GitHub's checksum + the developer's pinned key) and RetroArch,
  Aurora Store, Fossify Gallery (F-Droid's signed index).
- Catalog cards show real icons: ezMod's ships with Fling (with a ♥ — its developer helps the project),
  other apps show the TV's own icon once they are on it.
- **Mouse mode in the remote** (Arrows · **Mouse** · Numbers · Media): a click on the pad hands
  the computer's mouse to the TV — a real mouse is plugged into the TV over the fast-keys scrcpy session
  (UHID, as the Android app), Android TV shows its pointer; left clicks, right is Back, the wheel scrolls.
  Alt or Esc (or closing the panel) gives the mouse back and unplugs the TV's mouse. Right-click the pad
  for the pointer speed (0.5×–2×). Needs ADB. Checked on a Mi TV Stick.
- **AMOLED** switch in Settings → Appearance: dark themes on a pure black background.
- **Custom accent colour**: the rainbow dot after the preset colours opens a hue/saturation field and a
  hex field; the colour is kept readable on dark and light themes.

### Changed (desktop)
- **The remote's Touchpad tab is gone** (dragging the computer's mouse to make arrows was awkward): Arrows,
  the keyboard's arrows, the wheel over the panel and the new Mouse tab do it better. Its speed setting
  in Settings → Remote went with it.
- **What plays takes one row:** ⏮ ⏪ ⏯ ⏩ ⏭ ■ and "cast this tab" as round keys like the remote's,
  instead of five text rows and two more under them (the words are in the tooltips). Previous / next
  show only for a YouTube queue.

### Changed (desktop)
- **Panel layout moved to Settings → Panel layout.** Presets, blocks (show / hide, up / down), tiles per row
  and key size are saved and shown on the panel at once, with a live preview of the panel. «Шаг назад» undoes
  the last change, «Вернуть как было» restores the layout the window opened with, «По умолчанию» the default.
  The pencil is gone from the panel. Tile order stays in the tile's right-click menu.
- All windows share one look: margins, heading size, button height and radius, fields, cards, menus,
  tooltips and scroll bars. Filled buttons take the accent's tonal pair, so text stays readable on
  light accents. The Help window background now matches the theme. ADB console has a heading.
- Settings → Appearance: Apply / Cancel stay at the bottom of the window and show only when something changed.

### Fixed (desktop)
- **The browser bridge never gets in another program's way.** Fling takes its port exclusively and skips a
  port another program already answers on, moving to the next free one (47613–47622; a `bridge_port` set by
  hand is used alone). The browser extension now sends a tab's address only after the program on the port
  says it is Fling (`/v1/ping` → `"app": "fling"`) and finds Fling on that range by itself — before, a tab's
  address could go to whatever listened on 47613. Checked with a web server holding 47613.
- The remote's tab (Arrows / Touchpad…) and Remote access (off / gateway / direct) shared one setting:
  switching the tab overwrote Remote access. The tab now lives in its own setting.
- **The panel no longer jumps when it opens from the tray.** It is laid out before it shows, the
  "keyboard drives the TV" line is there from the first frame, and the TV / box volume sliders keep
  their last level for 10 minutes instead of vanishing for a moment while a fresh one is read.
- A panel taller than the screen (a laptop at 150 %, every block shown) scrolls inside instead of
  being pushed up and cut off at the bottom by Windows. With a paired remote the wheel still moves
  the TV's menus; the scrollbar scrolls the panel.

### Removed (desktop)
- "Mouse on the TV, no video" — the separate scrcpy window in the ADB menu: the remote's Mouse tab does it
  without a window. `fling mouse` now opens the panel on that tab.
- Unused code on the computer: helpers nothing called (catalog "open on TV", Miracast support probe,
  queue state), write-only fields, translations of removed buttons and an unused import.

### Added (Android)
- **Analog remote** as an option (*Settings → Analog remote*, off by default): a stick in place of
  the arrow keys. A press near the edge is that arrow at once and repeats while held; a drag leans
  the stick, further for faster repeats (420 ms down to 100 ms at speed 1×); in the middle circle a
  tap is OK, a long press is Back. Back and Home stay as keys under it.
- **Held keys repeat.** A paired Android TV gets the key down and up, so it repeats the key itself
  as with its own remote (a held OK is a long press); other TVs get presses every 110 ms after
  0.4 s. The volume keys repeat too. Before, a held key repeated only over the ADB channel.
- **Vibration** on the remote's keys; *Settings → Vibration* now switches it for the remote and the
  gamepad together.
- **Fling Agent from the phone**: "⋯" → *Install Fling Agent* (or *Update*) puts the agent on the TV
  over ADB, grants what it needs and starts it. Before, only Fling on the computer could.

### Changed (Android)
- **The microphone key types by voice.** Hold it and speak (or tap, speak, pause): the phone's own
  speech recognition turns the speech into text, the words appear in the field as they are
  recognised, and the text goes to the TV when the key is released. It works with every TV that
  takes text, Samsung and LG included. The key used to open the TV's voice search over the remote
  protocol; a Mi TV Stick opens it only for its own remote, so nothing happened.
- **Arranging the remote: drag a block by its dots.** While a block is held, all blocks fold to
  their title bars, so the whole order fits on the screen; the others move aside under the finger.
  The arrows stay.
- **Pin keeps the remote in place instead of freezing the page.** Pinned, the remote stays at the
  spot on the screen where it was left: when cards above it appear or go and when Fling is opened
  again. The page still scrolls; where the person scrolls the remote to becomes its new place.
- **"Switch" (another TV) is at the top**, on the line with the TV's name and dot; the card at the
  bottom is gone.
- Network messages reworded: "The phone and the TV are on different Wi‑Fi networks.", "The phone
  isn't connected to Wi‑Fi."
- **No TVs found: what to check.** The TV list, when the search ends empty, lists four steps (same
  Wi‑Fi and no guest network, VPN off, where debugging is switched on in the TV's menus with the
  animated picture, search again or enter the address).
- **The helper question isn't repeated**: before asking, Fling looks on the TV for its helper file
  or Fling Agent; a TV that has one is treated as allowed.
- Settings: the AMOLED switch is greyed out in the light theme, with "Dark theme only."
- **Own keys: no "+" on the remote.** The "+" key and its hint show only while arranging the remote
  (the pencil); there a tap on an own key opens its menu. With no own keys the block isn't shown.
- **First tips** point at the newer parts one by one: app tiles, Buttons / Touchpad / Mouse, volume,
  typing and the microphone, own keys, arranging the remote.
- **scrcpy-server is inside the APK** (0.7 MB, the official 5.0.1 file, checked against its pinned
  SHA-256): LIVE, the mouse, the gamepad and fast keys start without a download from GitHub. The
  download stays as the fallback. The APK is 1.4 MB instead of 0.7 MB.
- **Calmer by default**: the stick, touchpad and mouse speed starts at 0.8× instead of 1× (a speed
  already chosen in Settings is kept); the same slider now sets the stick's repeat rate.

### Fixed (Android)
- The volume scale sits right under the volume keys in every preset (it was below the own keys); a
  remote arranged by hand keeps its order.
- **Samsung had no volume scale.** A Samsung TV chosen directly now shows its own level 0–100 (read
  over UPnP every 3 s) and the scale sets it at once.
- Samsung: the play / pause / stop keys under *Turn the TV on over the network* were flattened ovals.
- The token window of the updater no longer says the Fling repository is private: it says GitHub
  didn't give the update without a token, which happens with a private copy of the repository.
- English texts that said more or less than the Russian ones (update download, own keys, mouse
  hints, the helper question); "Enable" / "Turn on" and "Source" / "Input" no longer depend on
  which duplicate entry was read last.

### Removed (Android)
- Unused code: seven members nothing called (now-playing shortcut, Cast mute, a media-server check,
  the LIVE rotate key's handler, an old TV menu label, gamepad colours, a Samsung helper) and seven
  unused imports.
- The TV voice session of the remote protocol (it worked on no tested TV).
- Five strings nothing showed any more and 22 duplicate entries in the translation table.

### Docs
- README: the Android column of the feature table matches the app (LG webOS, YouTube TV code,
  the TV's volume behind a box for every maker, Optimise TV, APK install, the TV's apps, gamepad,
  infrared remote); the Android build is Gradle with AndroidX and Material, platform android-37.
- docs/development.md: the Android version lives in `build.gradle.kts`, the release APK is built
  by `windows\android-key.ps1 -Build`.

## [0.8.4] - 2026-11-29

### Changed (Android)
- **The update notification shows what's new.** Expanded, it lists the release's changes; a tap opens
  "Fling X" with the list and Update / Later / Skip at once (it used to just open Fling). The list comes
  from the release notes, in Russian when the notes have a Russian part.

### Changed
- Update and other notifications on the computer and Android are short and plain.

## [0.8.3] - 2026-11-29

### Fixed
- **LIVE: the quality menu closed a moment after opening.** LIVE hands the keyboard to the TV's video
  whenever its window is activated, which closed the menu just opened; it now waits while a menu is open
  and gives the keyboard back to the TV when the menu closes.

### Changed
- LIVE: the line under the keys says plainly what each mouse mode does ("A click taps the TV at that
  point…", "The mouse and keyboard don't control the TV."), and it is translated in English too.
- **UI texts on the computer and in the Android app say plainly what happens**: about 50 messages and
  hints lost asides, "by itself", "just" and reassurance ("menus feel faster", "Fling won't ask again by
  itself"), and the ADB-port hint names the fields and buttons in order.

## [0.8.2] - 2026-11-29

### Changed
- **LIVE quality is named by what it is**: "Auto: 1280 px · 60 fps · 6 Mbit/s", "1920 px · 30 fps · 8 Mbit/s",
  "960 px · 60 fps · 4 Mbit/s", "960 px · 30 fps · 2 Mbit/s" instead of Sharp / Fast / Saver; the line at the top and
  every message use the same numbers. LIVE texts say "video" / "TV screen" instead of "picture".

### Removed
- The "TV only / Extend / Duplicate" buttons under *Mirror screen* (Windows): that's Windows' own Win+P,
  Fling doesn't repeat it. A saved choice is no longer applied after mirroring.

## [0.8.1] - 2026-11-29

> Checked with the real TV box (Mi TV Stick behind a Samsung): the agent, standby, CEC, the
> volume and LIVE on the computer. The Android app was checked on an Android 15 emulator connected
> to that box, not yet on a phone.

### Added

- **Fling Agent on the TV** (`app.fling.tv`, signed with Fling's release key). Fling installs it over
  ADB once "Helper on the TV" is allowed (a Play Protect window on the TV may ask to confirm). It
  starts with the TV, puts back the standby settings that keep the TV reachable when an update
  resets them, and watches storage, memory, heat, Wi‑Fi and ADB: a notification on the TV when a
  person has to act, and Fling on the computer says it too. Java only — one APK for every
  processor (ARM 32 / 64, x86) — and Android 5.0 on. TVs that can't take the app get the same
  check over ADB, read-only.
- **The TV stays reachable while it sleeps** (*Settings → Remote → Stay connected while the TV
  sleeps*, on by default): Low Power Standby and Xiaomi's deep sleep are switched off over ADB.
  Checked on a Mi TV Stick (Android 14): ADB answered 24 times out of 24 over 12 minutes of standby.
  *Turn on* sends Wake-on-LAN to the box and to the TV it is plugged into when the box doesn't answer.
- **HDMI-CEC profile for boxes**, taken from a box where it works well: CEC on, the box wakes → the TV turns on (one touch play), the box sleeps → the TV goes off, routing on, the TV doesn't change the box's language, and no CEC volume to a Samsung (it ignores it). Fling puts it back over ADB when it differs; Android TV sets are left alone. With the TV reachable asleep, *Turn on* from the computer turns the TV on through the box.
- **Samsung behind a box: a big volume move in seconds.** When the TV refuses to set the level directly (it does on an HDMI input), Fling holds the volume key like the TV's own remote (~18 steps/s) for most of the way, then finishes with exact presses: 54 → 14 → 54 took 4.5 s each way instead of ~13 s key by key.
- **LIVE: the TV cursor no longer drifts.** In the TV-cursor mode Fling Agent draws the cursor on the TV exactly where the mouse points (checked to a pixel at four spots) and clicks go to the same place; Android's pointer acceleration and the smaller picture made the old cursor drift.
- **The computer stays awake while the gateway serves** (on mains power; a step in Remote access).
- **LIVE on the computer shows the real response time**, measured with Fling Agent (its cursor in
  a corner of the TV and the time until it shows in the LIVE window): "response ≈85 ms · ping 1 ms".
  Before, only the ping was shown ("1 ms"), while the video was ~85 ms behind. Without the agent
  the line says "ping". On the TV's own settings screens Android hides the agent's cursor, so the
  measurement waits and tries again.
- **LIVE diagnostics** (the quality menu, with Fling Agent on the TV): five readings, then one line —
  "Response 89 ms (79–95) · ping 1 ms · 60 fps · H.265 (hardware). All good." — with a tip when
  the network or the quality setting is what slows it. Also `fling live-diagnose`.

### Changed
- **"How to use" rewritten** on the computer and in the Android app: by task (connect, cast, remote,
  LIVE, Fling Agent, a box in a TV, away from home), with what each step gives and the real button
  names; the commands list has `tv-on`, `gateway` and `live-diagnose`.

- **Catalog on old and 32-bit TVs**: the build for the TV's own processor comes before the
  universal APK (many boxes run 32-bit Android on a 64-bit chip), F-Droid versions are picked for
  the TV's Android version, and a build the TV refuses is retried with the next one.
- **One User-Agent everywhere**: `FlingPort/<version> (<system>; desktop|app; +https://github.com/orfixe/fling-port)`
  on Windows, Linux, Android and macOS; no more pretending to be a browser.
- The TV helper (names and icons of the TV's apps) now runs on Android 5.0 and later.
- Settings → Remote on the computer shows how Fling Agent is ("Fling Agent ✓", "low storage (348 MB)").

### Added (Android)

- **Own remote keys** ("Свои кнопки", a block of the arranged remote): "+" opens a catalogue by
  group (navigation, playback, volume, channels and digits, colour keys, power), an app from the
  TV, own text or a volume level; tap runs it, a long press renames, moves or removes it.
- **Arranging the remote** (the pencil): presets Classic / Compact / Large keys, block order and
  visibility, tiles per row, key size.
- **LIVE mouse settings**: hold the mouse key for speed and acceleration.
- LIVE: the corner number is labelled "ping" — it is the network round trip, not the video's latency.
- "О телевизоре" shows Fling Agent's state.

### Changed (Android)

- **The LIVE mouse follows the finger.** It was sluggish: the finger's speed was used in place
  of the speed setting, and on a 4K box the pointer moves in physical pixels (now read from the
  TV once). Measured on the box: a slow swipe over a quarter of the picture moved the pointer
  320 px before, ~920 px now; a quick swipe goes further.
- LIVE keys no longer run into one strip; the page no longer scrolls under the status bar; the
  header and the remote card line up (16 dp).
- Messages at the bottom stand out: errors solid red with a "!" badge; one error at most once in
  15 s; socket words ("connection closed") said in plain language.
- App icons on the tiles: when the helper question was skipped in the first steps, the icons never
  came; the tiles now ask ("Show the apps' icons?").
- LIVE on the H.265 hardware encoder where H.264 is software; the TV behind a box for every maker.

## [0.8.0] - 2026-11-29

> **Not tested on real devices.** The gateway, the remote access modes and the tray menu were
> checked with unit tests and on the network with a stand-in for the TV, but not yet with a real
> TV and a phone away from home. Please report what doesn't work.

### Added (Windows, Linux)

- **This computer as a gateway to the TV over Tailscale.** Tailscale on the TV is no longer
  needed: Fling on the home computer forwards the TV's ports (ADB, remote, Cast, Samsung, LG,
  Roku, Philips, Panasonic) from the computer's Tailscale address, and a phone or laptop away from
  home adds the TV by that address. It listens only on the Tailscale address, lets in only
  tailnet addresses, and on Windows offers one firewall rule limited to the TV ports and
  `100.64.0.0/10`. Measured: under 0.05 ms added per key press, over 100 MB/s.
- **Remote access modes with a step-by-step check** in *Settings → Remote access*: Home only,
  Through this computer, Directly to the TV. Each step (Tailscale installed, signed in, TVs
  chosen, firewall, the TV answering through the gateway) ticks itself and says what's missing;
  the check through the gateway runs by itself.
- **Expert gateway settings** (folded by default): listen on another VPN's address (ZeroTier,
  NetBird, Headscale, WireGuard, OpenVPN) and let in only that network; own forwards
  (`15555 → 192.0.2.21:5555`, e.g. a second Android TV); a connection log (who, port, data,
  duration, why the TV didn't answer); the whole state as JSON for a report. The firewall rule
  follows the ports and the network.
- **`fling gateway on | off | status`** from the command line (status prints JSON).
- **Quick keys in the tray icon's menu**: TV power, pause and mute as a row of icons on top (a
  tooltip names each).

### Changed (Windows, Linux) — the tray icon's menu

- Shorter: choosing the TV, the TV's tools (scenes, sleep timer, screenshot, ADB), the playback /
  volume lines and the gateway switch left it for the panel and Settings; the menu now fits one column at any scaling. The cast-tab line shows
  *Win+Shift+C* instead of Qt's *Meta+Shift+C*.

### Fixed (Windows)

- **Miracast displays you no longer use are gone from the TV list.** Windows remembers every
  Wi‑Fi Direct display it ever connected to, and Fling listed them all as online (a hotel TV
  from weeks ago, say). Now only the displays in range are listed.

### Changed (Windows, Linux)

- **Windows fit the screen at any display scaling**: Settings, Tools, Optimise TV, Connect TV,
  the guide and the ADB console never open taller or wider than the free screen area (1366×768
  at 125 % included), and Settings opens smaller (860×640).
- Welcome tour: plainer wording; the tray page mentions the new menu.
- README, Tailscale guide and screenshots brought up to date (the TVs added in 0.7.9, the panel
  layout, the TV behind a box of any maker, Optimise TV, the gateway). Screenshots of the new
  windows come from `docs/screenshots/shoot.py` on demo data.

## [0.7.9] - 2026-11-29

### Added (Android)

- **More TVs over their own network remote**, found on the Wi‑Fi like the others and listed
  under their real names. None of them has been tried on a real set yet.
  - **Roku TVs** (TCL, Hisense, Sharp, Philips and others sold as "Roku TV") and Roku boxes:
    keys, typing, the TV's own apps as tiles with their icons, YouTube links, a file or a
    stream from the phone, power.
  - **Philips TVs without Android TV** (JointSpace): keys, the volume as a slider, standby,
    on over Wake-on-LAN.
  - **Panasonic Viera**: keys, the volume as a slider, a file or a stream from the phone.
    Sets that ask for a code on the screen first (2018 and later) are not supported yet.
  - A TV that also has Android TV keeps Fling's normal remote.

### Added (Windows, Linux)

- **LG, Roku, Philips and Panasonic TVs over their own network remotes**, as in the Android
  app: found on the network with the others, grouped by maker in the TV list, or added by
  address. None of them has been tried on a real set yet.
  - **LG webOS**: keys, typing, apps and YouTube links, a page in the TV's browser, a file or
    a stream from the computer, off, on over Wake-on-LAN. The TV asks on its screen once.
  - **Roku TVs** (TCL, Hisense, Sharp, Philips… "Roku TV") and Roku boxes: keys, typing, apps
    and YouTube links, a file or a stream from the computer, power.
  - **Philips without Android TV** (JointSpace): keys, standby, on over Wake-on-LAN.
  - **Panasonic Viera**: keys, a file or a stream from the computer. Sets that ask for a code
    first (2018 and later) are not supported yet.
  - A TV that also has Android TV keeps Fling's normal remote. "Add by address" now takes a
    Samsung too.

- **Arrange the panel yourself** (pencil in the corner): three presets (Classic, Compact, Big
  keys), move blocks up and down, hide them, tiles per row, key size S / M / L, Reset. The
  authorship lines, version, TV chooser, menus and warnings can't be moved or hidden.
- **Material You colours**: keys, tiles, tabs and sliders take tones of the accent (or the
  Windows accent), the accent while pressed; every theme keeps its background, Black stays
  black. The panel opens about twice as fast.
- **Touchpad speed** (0.5x-2x) in Settings.
- **The TV behind a box: any maker**, not only Samsung (LG, Philips, Panasonic, Roku, UPnP
  TVs); the Samsung's slider sets the level at once.
- **One window to find and choose the TV**, also from Connect TV.

### Changed (Windows, Linux)

- **LIVE uses the TV's hardware video codec**: on boxes whose H.264 is software (a Mi box:
  8-19 frames/s) it switches to hardware H.265 (40-57 frames/s, about half the delay), with a
  fall back to H.264 if the TV refuses; faster start and restart; LIVE windows a killed Fling
  left behind are closed.

### Fixed (Windows, Linux)

- The panel no longer stalls ~0.2 s when switching TVs (Samsung file server); notifications
  from background work are shown safely; Tailscale's link check no longer stops after a TV
  switch during a ping; chosen tools are no longer lost on Windows; the browser-extension
  bridge closes bad connections and limits requests; old installers are cleaned by exact name.

### Security (Windows, Linux)

- A TV's Miracast name can no longer inject a PowerShell command.
- The installer's signature is checked again right before it runs.
- The official build refuses an unsigned file list; a chosen tool is trusted alone, not its
  whole folder.

### Fixed (Android)

- **The Samsung behind a box: a big slider move sets the level at once** instead of walking it
  key by key (which could stop halfway and open apps from the TV's menu).

## [0.7.8] - 2026-11-29

### Added (Android)

- **A pin by the remote's header**: pinned, the page doesn't scroll, the remote stays put.

### Added (Windows, Linux)

- **App tiles above the remote, as on the phone**, with the TV's own app icons and names, read
  by the same small helper on the TV as the Android app (only after you allow it: "Helper on
  the TV — Install / Without helper"; it only reads). Long press to arrange: drag a tile, ✕ to
  remove, "+" to add, "Default" to start over.

### Changed

- **The Mac app in a release is the one built for it.** Releases used to re-ship the Mac app of
  an older release, so Mac changes never reached anyone; now the release takes the CI build of
  its own code (macOS typing through Fling's keyboard on the TV comes with it).
- Sending a folder to the TV no longer holds the panel while the files are listed (a slow or
  network disk); Settings opens faster when Fling runs from source.

### Added

- macOS: **remote access over Tailscale.** *TVs on Tailscale…* in the footer's TV menu (and
  *Remote access (Tailscale)…* in the right-click menu) opens a window with the TVs on your
  tailnet (online state, **Add**, all devices on request, home networks behind a subnet router),
  adding a TV by `100.x.y.z` or MagicDNS name (Fling checks Cast 8009, remote 6466, ADB 5555),
  what works away from home (the remote yes; casting through catt needs the home network) and
  an example ACL to copy. Added TVs stay on the TV list across launches and are picked when the
  home scan finds nothing; a TV paired at home is tried with the same key on its tailnet address.
  The footer shows *via Tailscale · 38 ms* with a direct / relayed tooltip. Plain-word hints when
  Tailscale isn't installed, is off or isn't signed in. Fling only reads `tailscale status --json`
  and `tailscale ping` (Tailscale.app or Homebrew CLI) and never changes Tailscale's settings.
- macOS: a tailnet TV whose Cast port doesn't answer says so instead of casting, and catt isn't
  polled against it.
- macOS: **remote modes** under the app grid — Arrows, Touchpad (drag = arrows, click = OK,
  right-click = Back, middle-click = Home), Numbers (digits, channel ±, Input, Guide, Info,
  Settings; the Mac's digit keys type digits while it is open) and Media (previous / rewind /
  play-pause / fast-forward / next, stop, subtitles, audio track, colour buttons). The choice is
  remembered.
- macOS: **favourite apps per TV** — right-click a chip to move, rename or remove it; "+" adds the
  app open on the TV, a catalog app or any package; "Restore the default set".
- macOS: **scenes** (turn on → open an app → volume …, with remote buttons, waits, the sleep
  timer, turn off and "switch to this TV first") with an editor window; run them from the "⋯" menu
  in the remote or the menu-bar icon's right-click menu.
- macOS: **sleep timer** (15 min – 2 h) with a "the TV turns off in N min" strip and Cancel, plus
  explicit Turn on / Turn off, in the same "⋯" menu and right-click menu.
- macOS: **LIVE — the TV's screen with the Mac's mouse and keyboard**, in its own window
  (scrcpy over ADB, like Linux). "TV screen in its own window" and "Mouse on the TV, no
  picture" are in the panel and in the right-click menu (TV screen (LIVE)); the same item
  again closes it. Same as on the PC: low delay (the TV's encoder asked for realtime
  priority and at most one frame held; a TV that refuses gets the plain start and is
  remembered), quality Auto / Sharp / **Fast** (960 px at 60 frames/s) / Saver, "Mouse" (the
  Mac's pointer, each click exactly there) by default or "TV cursor" (falls back to taps on
  TVs without it), "Just watch", keyboard to the TV (on by default; the window comes to the
  front so typing goes to the TV at once), TV sound on the Mac (Android 11+). Russian and
  accented letters scrcpy can't type go through the TV remote instead. Options are
  remembered; changing one reopens the picture.
- macOS: LIVE finds scrcpy and adb where Homebrew and Android Studio put them; when one is
  missing it says so in plain words and copies the install command (`brew install scrcpy`,
  `brew install --cask android-platform-tools`). It connects ADB to the chosen TV by itself
  (the wireless-debugging port the TV announces, or 5555) and says when the TV wants
  "Allow" pressed or network debugging turned on.
- macOS: quitting Fling closes the TV screen it opened (only Fling's own scrcpy).
- macOS: **ADB in one click**, as on the PC: Fling finds adb (Homebrew, Android SDK, PATH; if it's
  missing the panel says `brew install android-platform-tools` — nothing is installed silently),
  finds the TV's ADB ports by mDNS, keeps each TV's own port, waits for "Allow" on the TV, asks
  for the 6-digit code only when the TV shows "Pair with code", says how to turn debugging on
  and connects by itself once it is; IP and ports by hand under "By hand…".
- macOS: **what really plays on the TV** (title, artist, position, artwork from a YouTube search)
  from the TV's media session over ADB — every 3 s with the panel open, 10 s while something
  plays, once a minute when idle; only for a TV that already allowed this Mac (no prompts).
- macOS: **TV screenshot** over ADB, saved to ~/Pictures/Fling and opened; black DRM shots explained.
- macOS: **install an APK on the TV**: file picker (several files = one split app), drop on the
  ADB block, or Finder "Open With → Fling Port".
- macOS: Fling runs its own adb server on its own port and stops only that one on quit —
  Android Studio's adb is left alone.

### Fixed

- macOS (PC and Android since 0.7.0): **"what's playing" over ADB never showed anything on Android 14 TVs.**
  Android 14 writes the playback state by name (`state=PLAYING(3)`), and Fling only read the
  old form (`state=3`), so it always saw "nothing playing". Both forms are read now (found on a
  Xiaomi Mi TV casting through the built-in Cast receiver).
- macOS: **one refused handshake no longer ends the pairing.** A TV that has just woken up or
  restarted can drop the first TLS handshakes; for a paired TV Fling now tries again after
  2, 4 and 6 s before it believes the TV forgot this Mac. Not again for a TV that refused in
  the last minute; key presses during the wait are dropped instead of arriving late (the
  panel says "Reconnecting to the TV…" in grey); choosing another TV or starting a pairing
  stops the wait at once.
- macOS: **when the TV really has forgotten this Mac**, Fling drops its "paired" mark: the
  panel shows "Pair with TV" at once and says what happened and what to press. If the TV
  turns out to trust this Mac after all, the next successful connect puts the mark back.
- macOS: errors are **red**, "…in progress" notes grey; the remote's messages are in plain
  words (no raw network / certificate errors — those go to ~/Library/Logs/Fling.log).
- macOS: **the chosen TV survives a restart** and stays chosen when it doesn't answer a TV
  search (shown offline) instead of being swapped for another TV; a failed search keeps the
  known TVs. The footer dot is a real check (green / red / grey), and when the TV in use is
  offline while another known TV answers, the panel offers it: "“Living room” is offline —
  switch to “Bedroom”", one click.
- macOS: with the remote not paired, the Mac keyboard's remote keys aren't sent into the
  void: Fling says once to pair.
- macOS: **Samsung TVs (Smart View) in the TV list and on the panel's remote.** Found over SSDP
  (then the TV's `/api/v2/`), remembered when off, and listed next to Chromecast and Google TV.
  The d-pad, OK, back, home, volume, mute, power, typing, the Mac keyboard and the app grid
  drive the TV over its own network remote (WebSocket 8002, 8001 on older sets); the TV asks
  "Allow?" once and Fling keeps its token in UserDefaults. *Cast this tab* / *Cast clipboard
  URL* send media links over DLNA (UPnP AVTransport), YouTube to the TV's YouTube app, other
  pages to its browser; *Turn TV On* wakes it over the network. Tested against a local
  simulator only (see [docs/smart-view.md](docs/smart-view.md#on-a-mac)).
- macOS: **the TV chooser is sorted by kind** — Google TV / Android TV, Chromecast, Samsung —
  in the panel and the right-click menu, each TV labelled with its kind; the current TV first.
- macOS: **Mirror screen (AirPlay)…** for a Samsung TV opens System Settings ▸ Displays, with a
  hint for Control Center ▸ Screen Mirroring. macOS has no Miracast, and Fling doesn't pretend
  to: AirPlay (built into Samsung TVs from 2018 on) is macOS's own route.
- macOS: **the browser extension works with the Mac app.** The same local bridge as on Windows /
  Linux (`127.0.0.1:47613`, extensions and local tools only): cast the tab from where the page's
  video is, the popup's remote, right-click casts. The unpacked Chrome / Firefox extension ships
  inside the app (*Settings → Casting → Show extension folder*). Safari needs Xcode to build.
- macOS: **⌃⌥⌘C casts the current tab from anywhere** without Accessibility access (upstream's
  ⌘⇧C still works where granted); Firefox, Edge, Brave… through the extension.
- macOS: **files from the Mac to the TV** — videos, music, photos, folders and m3u / pls playlists
  as a queue (next / previous, repeat, shuffle), **photo slideshows**, subtitles next to a video
  (srt / ass / Windows-1251 converted), resume where a film was left off.
- macOS: **notification when the TV moves to the next video / track** (can be turned off).
- macOS: **Settings window** — language, open at login, casting browser tabs and the extension
  hint, notifications, the hotkey, the extension link, queue options. No themes: the Mac app
  follows the system's appearance.
- macOS: *Cast clipboard URL* also takes a copied file path and keeps `?t=` start times.
- macOS: **Tools window** (right-click menu ▸ Tools & Catalog…) finds catt, adb and scrcpy
  already on the Mac (Homebrew, uv, Android SDK, PATH) and shows each copy's path and version,
  which one is used, the newest version the publisher offers and copies too old for Fling.
  Install / Update runs `brew install` / `brew upgrade` (catt: `uv tool install`, getting uv
  the way `macos/install.sh` does) only when clicked, with the command and its output shown;
  without Homebrew it says in plain words what to install and links the official pages.
- macOS: **Catalog** tab — the same official TV apps as the PC build (VLC, Kodi, Jellyfin,
  Moonlight, LocalSend, Tailscale, Material Files, F-Droid) with the same checks before
  anything reaches the TV: the publisher's SHA-256 (GitHub digest and checksum file must agree;
  VideoLAN / Kodi checksum from the official host with redirects refused; Tailscale's own
  `.sha256`; F-Droid's index verified through its signed `entry.jar` against the pinned
  repository key, with no rollback to an older index), then the APK's package name and the
  developer's pinned signing certificate (APK Signature Scheme v2/v3/v3.1 or v1). Shows which
  apps are on the TV and their versions, installs, updates, opens and removes them over ADB.
- macOS: **a guard built into Fling Port**, the Mac counterpart of fling-guard
  ([SECURITY.md → macOS](SECURITY.md#what-protects-you-after-the-install-macos)).
  `install.sh` installs nothing unless the files match the release's signed `SHA256SUMS.txt`
  (minisign, or the installed Fling Port's own verifier), and refuses older releases.
  At every start Fling Port checks its own code signature and the hash recorded at install.
  Every program it starts (catt, osascript, adb, scrcpy…) is checked first: system folders,
  Apple / Developer ID / App Store signatures pass; unsigned tools such as uv's Python or
  Homebrew builds run after you allow them once, and are asked about again when they change.
  Unsigned code in temporary folders is refused. A child process using more than 30% of the
  machine for 90 s is stopped. Log: `~/Library/Logs/Fling Port/guard.log`. Builds from
  source only report.
- macOS: the app is signed with the **hardened runtime** (microphone and Apple Events allowed).
- macOS: `Fling --verify-release`, `--guard-check`, `--guard-selfcheck` command-line checks.


## [0.7.7] - 2026-11-29

### Added

- Android: **fast keys** — once debugging is allowed, every remote key, the touchpad and the
  box's volume go over one open channel to the TV (no connection per press; held keys repeat
  like a real remote). The mouse and the gamepad share it; app tiles open over it.
- Android: **Wireless debugging as a second way in**: over port 5555 Fling switches it on once;
  the TV takes the same key on its own port without a code, so Fling gets in after a reboot.
- Android: **the gamepad** has a new layout: shoulders on top, two sticks, ABXY,
  SELECT / HOME / START, stick clicks, Material You colours.
- Android: one **touchpad and mouse speed** setting (0.5x-2x).
- Windows / Linux: **remote keys over ADB land at once.** When a key goes over ADB (no paired
  remote, or while the remote reconnects), Fling keeps one control-only scrcpy session open on
  the TV (no picture, no sound — scrcpy-server of the scrcpy Fling uses for LIVE) and sends each
  press as a key down + up on it: about half a millisecond on this computer instead of a new
  `adb shell input keyevent` (~120 ms on a box, much more on a slow TV) per press, and held keys
  no longer queue up. It starts on the first ADB key (that press goes the old way), ends after
  10 minutes without keys, on another TV and on quit; if it can't start, keys go the old way.
- Windows / Linux: **Wireless debugging as a second way in.** Once per TV, over a working
  port 5555, Fling switches the TV's own Wireless debugging on if it is off (Android 11+ only,
  `adb_wifi_enabled` from 0 to 1, never again for that TV). The TV accepts the same key on that
  port without a pairing code, so after a reboot closes 5555 Fling still gets in on the port the
  TV announces over mDNS; the log says which port won (wireless debugging, 5555 or the saved one).

### Changed

- Android: **LIVE is always landscape**, Close in the top corner, panels in the theme's colours.

### Fixed

- Android: **the Samsung behind a box keeps working**: a link the TV closed or that ran out no
  longer stays "open"; presses wait in order while it reconnects; a TV with a token is never
  asked "Allow?" again; volume lands in ~0.1 s, also while YouTube plays.
- Android: **typing in LIVE**: "abc" no longer arrives as "aababc".
- Windows / Linux: **Samsung stops asking "Allow?" again and again.** On a slow answer (a video playing) the
  remote fell back to the plain port 8001, which carries no token; a TLS TV now stays on TLS.
  With a token Fling waits for a slow TV instead of saying "press Allow", keeps the presses,
  retries a dropped channel and keeps it ready while the panel is open.
- Windows / Linux: **The TV behind a box: volume works while YouTube plays** on the box, and the box's own
  volume is read every 8 s instead of every 2.5 s (fewer adb runs).
- Windows / Linux: **Faster:** the TV search finds Cast TVs in-process (~2 s instead of ~5.7 s), Cast loads on
  first use (quicker start), the Firefox tab check no longer runs tasklist.exe (275 → 4 ms),
  LIVE finds the scrcpy window sooner, "what's playing" is read every 4 s while a video plays.
- Browser extension: **the popup's app buttons are the TV's own**, the same favourites as the
  panel's remote (renamed and added apps included), and the app open on the TV is lit by its
  package, not by name; they open the app the way the panel does (ADB first). With the remote
  paired (or on a Samsung) the popup shows one volume control, the TV's keys, instead of a Cast
  slider next to them, and its remote appears whenever the panel's does (Bluetooth, ADB, Samsung),
  not only with the network remote paired.

## [0.7.6] - 2026-11-28

### Security

- **The installed Fling no longer runs without its guard.** A release build refused to start
  only when fling-guard.exe was changed; deleting it, or setting FLING_NO_GUARD, simply turned
  the protection off. Now a release build (signed file list or the official build flag) won't
  start without a working guard, ignores FLING_NO_GUARD, and if the guard is stopped while
  Fling runs, starts it again once — then stops its helpers and closes with a plain message.
  Updates and theme / language restarts are not affected.

### Added

- Android: **LG webOS TVs** over the network: found on Wi‑Fi, allowed once on the TV's screen,
  then the remote, volume, power, the TV's own apps as tiles, typing and links. First steps for
  LG: choose the TV → allow on the TV → done. Not tested on a real LG TV yet.
- Android: **infrared remote** on phones with an IR emitter: *TVs → Add TV by IR*, pick the brand
  (Samsung, LG, Sony, Philips, Panasonic, Xiaomi, TCL, Hisense, Sharp, Toshiba, Haier), press
  Power to find the working code set. Buttons, hold-to-repeat, digits, channels and input. Phones
  without an IR emitter don't show it. Not tested on IR hardware yet.

### Changed

- Android: one *Forget TV permissions* in Settings for every TV that asked "Allow?".

## [0.7.5] - 2026-11-28

### Added

- Android: **TV optimisation**, as on the PC (*TV apps → Optimise TV*): the same lists, risk
  levels and rules — only switching off, nothing pre-ticked, a warning first, **Restore all**
  turns back on exactly what Fling switched off; faster animations (×0.5) with the old values kept.

## [0.7.4] - 2026-11-28

### Added

- **TV optimisation** (Windows, Linux; *Connect TV → ADB commands → TV optimisation…*): Fling
  detects the TV's maker and model and offers to switch off ad / promo / telemetry preinstalls
  that are actually installed — 188 entries for Android TV / Google TV, Xiaomi, TCL, Sony, Philips,
  Sharp, Nvidia Shield and Fire OS, each with a description, a risk level (safe / caution /
  expert) and its sources (UAD-ng, CleanYourTV). Only `pm disable-user`, nothing is uninstalled;
  launchers, settings, keyboards, Play services, network and anything Fling needs are never
  offered; nothing is pre-ticked; a red warning and a confirmation come first; **Restore all**
  turns back on exactly what Fling switched off. See [docs/tv-cleanup.md](docs/tv-cleanup.md).
- **The Connect TV window, redone** (Windows, Linux): three steps (TV on the network → network
  remote → ADB) with icons, states and one obvious action each, a progress bar, large code
  fields that send themselves, and an **ADB commands** card (TV info, screenshot, install APK,
  home, wake, sleep, settings, apps, developer options, close app, console, reconnect,
  disconnect, reboot with confirmation). The top button says what it does: *Connect “Living room”*.
- **Typing in any alphabet over ADB** (Windows, Linux; the Mac app gets it with its next build): without the paired network
  remote, Cyrillic and other text goes through Fling's own invisible keyboard on the TV (the
  phone app's `tv-keyboard.apk`), and the TV's keyboard is put back afterwards.
- Android: **first steps** on full screens with an animation of the TV's menus; **the phone as a
  gamepad** for TV games; **mouse** in LIVE and as a remote mode; an **app manager** for the
  TV's apps; **install apps on the TV** from the phone (APK / APKS / XAPK); **volume sliders**
  named after the devices, including the TV behind a box; LIVE at ~45 fps with Fling's keyboard
  on the TV; app tiles only for apps the TV has, with their icons; full Material 3 accents.

### Fixed

- **ADB heals itself without nagging**: a dropped link is reconnected once, then checked again
  after 5, 10, 20 … 120 s instead of a flat 30 s; the TV's "Allow debugging?" is still never
  re-asked within 5 minutes, and the shared adb server is never restarted.
- The box's own volume on Android 14 steps with the volume keys (the shell's `--set` is ignored).
- A Samsung TV's name shows without the "[TV]" prefix in the TV chooser, the panel and Settings.
- The Connect TV window's search no longer wipes Samsung / Miracast TVs and TVs added by IP.
- **The TV behind a box (PC) finds its Samsung again** when Fling had lost the TV's address
  (only its permission was left): it looks for Samsung TVs that already allowed Fling — SSDP,
  the computer's ARP table, then the Samsung port nearby — at most every 5 minutes.
- Android: app tiles are never removed because the TV didn't send icons (they're checked
  against the TV's full app list); the first run asks before putting the helper on the TV and
  doesn't pick a TV by itself; "Allow debugging?" appears only when you ask for it; a Samsung
  isn't asked "Allow?" again and again; Settings without brand names, a clean globe icon.
- Releases are 8 files instead of 12 (the Mac app only as Fling.app.zip).

## [0.7.3] - 2026-11-28

### Added

- **The TV behind an Android TV box** (Windows, Linux): a box such as a Mi TV Stick plugged into
  a Samsung TV gets two volume sliders on the panel, each under the device's own name — the
  TV's own volume (0–100, read over UPnP and stepped with the TV's network remote; Samsung TVs
  ignore volume from a box over HDMI‑CEC) and the box's own steps. The Samsung is found by the
  box's CEC vendor; *Settings → Remote → Volume of the TV behind the box* picks it by hand or
  turns it off.
- **Settings → Remote → Keys and permissions…** (PC and Android): forget the remote pairing with
  this TV or with all of them, forget Samsung permissions, or make a new ADB key — each with a
  confirmation, without resetting the app.
- Typing from the PC works over ADB while the network remote isn't paired (Latin letters,
  digits and signs; other alphabets ask to pair).

### Fixed

- **The theme and language switches on the PC panel did nothing**: the choice was overwritten
  while Fling closed, and the restart could hang on a TV that didn't answer. Light / Dark now
  pick the light / dark theme chosen in Settings.
- **One volume control**: with the remote on screen the casting card (PC, Android) and the idle
  card show no second slider.
- **An app could start by itself** (Netflix over YouTube): a paused background media session
  was taken for "what's playing", so Space / Play went to it. Only active sessions count now;
  on Android the app on screen is read from the TV over ADB, so the right tile is lit.
- "The TV forgot this PC" no longer repeats while ADB drives the TV, "Pair with TV" stays on
  the panel, keys go over ADB while the remote reconnects, and the "connection lost" line goes
  away once the remote is back.
- ADB is polled much less (every 6 s with the panel open and nothing playing, almost never
  with it closed); Fling no longer hangs on quit waiting for a Cast link.
- Settings no longer lose the ADB port, Samsung tokens or the YouTube link to a stale copy.
- Security: file names sent to the TV are quoted for its shell; page and device names are
  shown as plain text; Samsung device descriptions are fetched only from the TV itself; the
  update's signature check matches the exact version; the single-instance socket and
  `fling.json` are private to the user; Android's Share accepts only other apps' content.
- Many Russian and English texts on the PC and Android, the browser extension's app buttons
  (the TV's own, lit by package), README and screenshots.

## [0.7.2] - 2026-11-28

### Changed

- **Theme and language right on the PC panel** (Windows, Linux): a moon with Auto | Light |
  Dark and a globe with RU | EN at the bottom of the main panel, instead of the small flag.
  Light / Dark keep a chosen named theme (Graphite, OLED…).
- Android Settings: theme and language as icon rows (moon, globe) with compact switches,
  each in its own section.

## [0.7.1] - 2026-11-28

### Added

- Linux: **a normal installer** — `Fling-Setup-<version>-linux.run` on the Releases page. Download,
  open (double-click opens it in a terminal window), done: no `git clone`, no root. It works on
  any distribution: what the system lacks comes from the official sources — PyQt6 and lz4 from
  PyPI, adb and scrcpy as the publishers' builds with their checksums checked. On Debian/Ubuntu,
  Arch, Fedora and openSUSE it offers the missing system packages first (`--no-system` skips
  them). Running a newer `.run` updates Fling and restarts it; `--uninstall` removes it.
  Built by `linux/make-run.sh` (reproducible), signed with the release in `SHA256SUMS.txt`.

### Changed

- `linux/install.sh` no longer needs Debian/Ubuntu: it knows apt, pacman, dnf and zypper, asks
  for the password only for packages that are really missing, installs every `desktop/*.py`
  and gives Fling its own menu icon.

## [0.7.0] - 2026-11-28

### Added

- Android: **pairing with the TV's code** (Wireless debugging, Android 11+ TVs). On the TV:
  Developer options → Wireless debugging → "Pair device with pairing code"; Fling sees that
  window by itself and asks for the 6 digits. ADB, LIVE, the helper and the TV's volume then
  work with the phone alone — no computer, no port 5555. (Port 5555 still works where it's on.)
- Android: **First steps** on the first start: the TV list first, then one step at a time —
  Wireless debugging, the helper, pairing the remote, YouTube by code — each moving on by
  itself when done. Again any time from Settings → First steps.
- Android: **YouTube to the second** — Settings → YouTube → "Exact, with the TV's code" links
  Fling to YouTube on the TV: seeking with the bar, speed, next / previous. Without it,
  YouTube keeps the ±30 s keys (the bar no longer pretends to seek it).
- Android: **"⋯" → About the TV**: model, Android, screen, memory, storage, uptime; close the
  app on screen, clear the apps' cache (and how much it freed), TV settings, restart.
- Android: the **helper on the TV** reads every launcher app with its name and a sharp
  192 px icon in one go (the "+" list), and the TV's details. Still read-only.
- Android: **On the phone, link, speed, audio track, from the start** in the now-playing card.
- Android: **Material 3** (Monet): every key, chip, field and switch takes the wallpaper's
  tones; AMOLED stays pure black.
- **The icon animates**: the white ball — a command — flies the arc of bubbles into the TV
  and the screen lights up (Android launch and welcome screen). A short flight GIF in the README.
- Android: **seek by dragging the progress bar**; the time shows where it will go, letting go
  seeks. For an app started on the TV (YouTube from its remote) it goes in 10 s steps.
- Android: in the now-playing card, **subtitles (CC), previous and next** for the TV's own
  apps; the title is one running line instead of two cut ones.

### Changed

- Android: the remote sits right under the header; tiles three to a row with the TV's icon
  beside the name; lighter keys (the d-pad, Back and OK stay bold); "Home screen" instead of
  "Launcherx"; in the TV list the remotes by their names (Android TV Remote, Samsung Remote).
- Android: LIVE upright shows the remote under the picture, sideways the keys stay put; it
  follows the rotation lock.
- The icon is a vector everywhere: an adaptive Android icon with a themed (monochrome) layer,
  a Windows .ico with every size drawn at its size (sharp tray and taskbar), the extension's
  icons redrawn.

### Fixed

- Android: the **sleep timer** turned off only a paired TV; now ADB or Samsung's own remote too.
- Android: tiles you added kept refusing after the TV had allowed ADB; they try again.
- Android: "Allow debugging?" was asked before anyone looked and then not again for 5 minutes;
  "Check" asks again at once.
- PC and Android: **volume did nothing for YouTube started on the TV** — the slider sent a
  Cast volume, and such an app has no Cast session. With ADB it now sets the TV's own volume
  (and the phone's volume keys do too); pause and seek also go over ADB without pairing.
- Android: the remote no longer disappears when the TV has forgotten the phone but ADB works.
- Android: "Now:" uses the TV's name for the app ("HDrezka App", not "Hdrezkaapp").

## [0.6.2] - 2026-11-28

### Fixed

- PC and Android: **app tiles did nothing** for most apps. Many TVs (Google TV on Xiaomi, for
  one) refuse to open an app by its package or an https:// link over the remote protocol —
  only an app's own link (YouTube, Netflix) works there. Tiles now open apps over ADB, which
  opens any installed app; an app that isn't on the TV says so ("Prime Video isn't installed
  on the TV"), and without ADB Fling says to turn on network debugging.

## [0.6.1] - 2026-11-28

### Added

- Android: **any accent colour** — drag along the rainbow under the colour circles; the dot
  next to it shows the colour at once, letting go applies it. The wallpaper colours are
  called **Monet** and their circle shows the wallpaper's three tones.

### Changed

- Android: volume down, mute and volume up are **round keys with just their symbol**, like
  on a remote; app tiles with icons are oblong again (smaller icon, less padding); a tile
  named from its package takes the TV's own name ("HDrezka App", not "Hdrezkaapp").
- Android: clearer texts — "Keep the screen on while Fling is open", the AMOLED switch, the
  notification remote, volume keys, updates; "away from home" instead of "not from home".

### Fixed

- Android: **the remote's keys did nothing while the phone wasn't paired** (arrows, home,
  back, volume…). They now go over ADB then, as the notification's keys do.

## [0.6.0] - 2026-11-28

### Added

- Android: **the TV in the notification.** What's on the TV now — by the name the TV itself
  gives it ("Sleep mode", not "Dreamx") — and keys for power, volume −/+, play/pause and home,
  from the shade and the lock screen. Keys go over ADB (no pairing needed) or the paired remote.
  Settings → "Remote in the notification"; a swipe hides it until Fling opens again.
- Android: **your own app tiles, per TV, with real icons.** Hold a tile to rearrange: drag it
  to another place, ✕ removes it, **+** adds an app installed on the TV, "Done" finishes. The
  names and icons come from the TV itself (a 3 KB helper Fling runs over ADB, like
  scrcpy-server) and are kept on the phone, so they show without ADB too.

### Fixed

- Android: **a TV that has forgotten this phone looked connected**: the remote was shown and
  keys went nowhere. The TV takes the TLS handshake and hangs up ("unknown device"); Fling now
  reads that as "doesn't trust this phone", tries again (2, 4, 6 s) and then shows "Pair with
  TV". App tiles still open apps over ADB meanwhile.
- Android: the TV screenshot is saved only when you tap "Save", into the phone's own
  Screenshots folder (DCIM/Screenshots on Samsung), not Pictures/Fling.

### Changed

- Android: **dialogs in Fling's own look** — the update offer, "Allow installing", the GitHub
  token, the TV address, remote access, the TV screenshot and the guide are rounded cards in
  the app's colours with the main answer as a tonal accent button. They were the system
  dialogs of Android 5: square, ALL-CAPS buttons, system colours.
- Android: **the top of the main screen** says what Fling is ("Remote and casting for your
  TV") and shows the TV with a dot: green — connected, red — not. The "At home" chip is gone
  (it read like the Wi‑Fi's name); a tap on the TV's name says whether it goes through
  Tailscale and with what delay.
- Android: the AMOLED switch says what it does and where it helps: "Black instead of dark grey.
  Saves battery on OLED and AMOLED screens." (it promised battery savings on every screen).
  The guide describes the theme as Auto / Light / Dark plus the AMOLED switch.

## [0.5.8] - 2026-11-28

### Fixed

- Android: **"An update is available" kept coming back after updating.** Releases 0.5.6 and
  0.5.7 carried the 0.5.5 APK, so the app compared its 0.5.5 with the release's 0.5.7, offered
  the update, installed the same 0.5.5 again — and offered it again. This APK is 0.5.8.
- Android: **one failed handshake no longer says "the TV doesn't trust this phone any more".**
  A TV that has just woken up or restarted can drop the first TLS handshakes; for a paired TV
  Fling now tries again after 2, 4 and 6 s before asking to pair. Not again for a TV that
  refused the phone in the last minute, key presses during the wait are dropped instead of
  arriving late, and switching TVs or closing the app stops the wait at once.

## [0.5.7] - 2026-11-28

### Fixed

- PC: **automatic updates were stopped by Fling's own guard.** In the signed builds the guard
  blocked the downloaded setup (it is neither in the install's file list nor
  Authenticode-signed) and showed "Fling stopped a program…". The guard now lets through
  exactly the setup whose SHA-256 is in the release's SHA256SUMS.txt signed with the release
  key — the list the updater already checked — and stops watching while it installs.
  **From 0.5.5 or 0.5.6, install 0.5.7 by hand once** (download the setup from the release
  page); later updates install by themselves.

- PC: **`fling quit` with no Fling running started the whole app** for a moment (it connected
  to the TV and left a TV search behind). Now it does nothing.
- PC: **the setup could hang for ~30 s** when it was run while Fling was searching for TVs:
  Fling's adb server kept its files busy. The setup now asks Fling to quit and stops Fling's
  own adb first (an Android SDK adb used by Android Studio is left alone).
- PC: with the panel closed and nothing playing, Fling asks the TV what's on once a minute
  instead of every 10 s (six adb starts a minute for nothing, and a fast-growing guard log).

## [0.5.6] - 2026-11-28

### Fixed

- PC: **after an automatic update the remote looked unpaired and Fling had switched to
  another TV.** A TV search cut short (by the update, a crash or a time-out) counted as
  "no Android TV on the network", so Fling picked another TV it saw in parallel (a Samsung)
  and saved it. A failed search now keeps the TVs Fling knew, and a chosen TV that doesn't
  answer once (asleep, off) stays chosen, shown offline, instead of being swapped out.
- PC: **one failed connect no longer drops the pairing.** The remote library calls any TLS
  hiccup "pair again"; for a TV that was paired, Fling now retries three times (2, 4, 6 s)
  before it shows "Pair with TV".
- PC: **"OSError: [Errno 22] Invalid argument" window during an update.** Before running the
  setup, Fling stops what it started (TV searches, adb, scrcpy), starts nothing new and
  closes the remote session properly; a TV search left without its Fling exits quietly.
- PC: with the remote not paired and no ADB / Bluetooth, keys aren't sent into the void any
  more: Fling says once to pair the remote.

## [0.5.5] - 2026-11-27

### Fixed

- PC: **"The TV no longer trusts this computer" kept coming back, in grey, with no way out.**
  When the TV has forgotten this computer (after a TV reset or update), Fling now drops its
  "paired" mark, so the panel shows "Pair with TV" at once, and says what happened and what
  to press.
- PC: errors on the panel are **red** (they were grey like hints); "…in progress" notes stay grey.
- PC: messages in plain words instead of raw errors: "No TV chosen — click Choose at the
  bottom of the panel", "The remote isn't answering: the TV is off or on another network…",
  "The TV screen didn't open: …" (no "scrcpy"), "There's no link on the clipboard", and
  clearer menu items ("Cast this tab instead of the current video", "TV screen in its own
  window", "Mouse on the TV, no picture", "Turn the TV on").

## [0.5.4] - 2026-11-27

### Changed

- PC: **ADB in one click.** Fling finds the TV's ADB ports itself (adb's mDNS) — no typing
  ports; after a reboot, when wireless debugging moves to a new port, it follows. Each TV keeps
  its own port (one global port mixed up two TVs). Then it does what the TV needs: waits for
  "Allow" on the TV and connects as soon as it's pressed; when the TV shows "Pair with code",
  asks for the 6 digits only; when debugging is off, says how to turn it on and connects by
  itself once it's on. IP and ports by hand are under "By hand…".
- PC: **the TV list is sorted by kind** — Android TV / Google TV, Chromecast, Samsung, screen
  mirroring (Miracast) — in the chooser and the menus; in each, the current TV, then those
  online, then by name. The kind comes from what the TV answers to (remote, ADB, Cast).
- PC: when the TV in use stops answering and another known TV answers, the panel offers it:
  "“Living room” is offline — switch to “Bedroom”", one click.

- PC, LIVE: **less delay.** The TV's encoder is asked for low latency (realtime priority, at
  most one frame held; a TV that refuses gets the plain start and is remembered), and "auto"
  runs at 60 frames/s — the encoder holds frames, so twice the frames is about half the wait.
  "Smooth" is now **"Fast"**: 960 px at 60 frames/s, the least delay.
- PC, LIVE: **the mouse lands where it points.** The default is now "Mouse": the computer's
  own pointer over the picture, each click exactly there. The TV's own cursor (the old
  default) moves from relative steps with Android's acceleration and can't stay in step with
  the picture — it's still there as "TV cursor" for apps that need it.
- PC, LIVE: **the keyboard goes to the TV** as soon as the picture opens and after a click on
  the toolbar (before, only after a click on the picture). Letters scrcpy can't type —
  Russian, accented — go through the TV remote instead.
- PC, LIVE: the number next to the quality said "1 ms" while the picture lagged: it is the
  network only. It now reads "network 1 ms", and its tooltip explains the rest of the delay
  (the TV compressing each frame, which the TV doesn't report).

### Fixed

- PC: **Fling 0.5.3 closed right after starting on computers that had Fling since 0.3.1–0.3.2.**
  The extension folder kept the Firefox zip of every past version; the oldest ones weren't in
  the signed file list, so fling-guard took them for tampering and closed Fling. The setup now
  makes that folder afresh, and the build ships this version's zip only.

## [0.5.3] - 2026-11-27

### Added

- PC: **updates by themselves.** Fling checks GitHub once a day. On Windows a new version is
  downloaded in the background, checked against the release signature (fling-guard) and the
  signed checksum list, and installed while the panel is closed and no TV screen is shown;
  Fling restarts by itself. Settings → About: Install / Skip this version, and switches for
  checking and installing automatically. Linux and source runs get a notification.
- PC: **a report for the developer** — Settings, the tray menu or `fling report` make
  `fling-report-<date>.zip` in Downloads: version, system, screens, settings and the log, with
  passwords, tokens, keys, e-mails, MACs, public IPs and the user name removed. The log now has
  the time on every line, Qt warnings, and the stacks of crashes.
- Android: **a report for the developer** (Settings → About), shared through the share sheet:
  the app's own log (errors, the TV's connection, pairing, updates, crashes) and its logcat,
  cleaned the same way.
- Android: **Skip this version** in the update window and notification, and **Install updates
  automatically**: the daily check downloads and installs the update while Fling is closed
  (Android 12+ without asking once Fling has updated itself before).
- Android: **updates download in the background**, with the progress in a notification
  (and Cancel); Fling can be closed meanwhile. When the file is in, Android's install screen
  opens at once if Fling is on screen, otherwise a "Tap to install" notification waits.
- Android: **a notification when a new version is out**: once a day Fling checks GitHub, also
  while closed and after a reboot; "Update" in the notification starts the download. Each
  version is announced once; Settings → "Tell me about new versions" turns it off. (Not a push
  service: nothing is sent to the phone, it asks GitHub.)

### Fixed

- Browser extension: on some YouTube videos it **didn't offer to cast the tab** — the popup's
  "Cast" stayed disabled with "not a web page", and the app's panel never heard of the tab.
  Finding the page's player waits for every frame, and some ad / embed frames never answer;
  that wait now gives up after 1.5 s (then asks the top frame alone), and the tab is
  reported either way.
- PC: **WASD drove the TV only every other time** on Windows: the keyboard hook that catches
  keys for the tray panel knew the arrows but not W A S D (nor H, M, P, < >), so they worked
  only when the panel happened to have the focus. The same keys on the Russian layout too,
  and the panel's d-pad now lights up for them as for the arrows.

### Changed

- PC and Android: **the first screen (language)** no longer mixes Russian and English on one
  line: "Fling", then two cards, each entirely in its own language (Русский · Продолжить на
  русском / English · Continue in English); a tap goes on.
- PC: **one keyboard capture with three modes** (the "Capture ▾" button on the strip): the
  whole keyboard to the TV (new default — nothing typed leaks into the app behind the panel),
  only the remote's keys, or none. A key that does nothing on the TV says so; F1, "?" or a few
  such keys in a row open a guide: which key does what, and the ways out (Esc, the other
  modes, typing on the TV). Ctrl / Alt / Win shortcuts and the laptop's media keys always stay
  with Windows. The numpad (8 2 4 6 5 0 3) drives the TV too.
- Android: an update ended at once with "connection closed" when the connection to GitHub's
  file storage dropped. The APK now comes from two sources, each tried up to 5 times, a dropped
  download resumes where it stopped, the check falls back to github.com when api.github.com
  can't be reached, and a failure says which server and what to try, with Try again and
  Download in the browser.
- Android: after allowing "Install unknown apps" for the first update, the "Update" window now
  comes back by itself instead of asking to tap "Check for updates" again.
- Android (English): the update button read "Refresh".

## [0.5.2] - 2026-11-27

### Changed

- Android: **messages appear in one line at the bottom of the screen**, over the content, so
  they are seen wherever the page is scrolled: neutral for progress and confirmations, red for
  a failed action; tap to dismiss. This replaces the orange banner at the top of the page and
  the toasts.
- Android: the **language is chosen in Settings** (and at the first launch) only, no longer
  with a third switch at the bottom of the main screen.
- Android: hints are grey, not orange; a failed pairing is shown in red.

### Fixed

- Android: a TV that is off or away no longer shows an error each time the app opens: the
  status line under the title turns red and the TV is checked again at once (tap it to check
  again).
- Android: the TV dot was green whenever a TV was chosen; it is now green when the TV answers,
  red when it doesn't and grey before the first check, as on the PC.
- Android: "Sent to TV" was shown before the TV answered; it now says "Sending to the TV…" and
  a failure follows as an error.

## [0.5.1] - 2026-11-26

### Added

- Android: **Cast checks that the device is a real Chromecast.** A Chromecast replaces its TLS
  certificate by itself, so it can't be pinned; Fling now does what Chrome and the Google Cast
  SDK do — a challenge on the `deviceauth` channel, answered with the device's certificate
  (issued by Google's Cast root) and a signature over this connection's certificate. A man in
  the middle can't answer it, and Fling doesn't connect.
- Android: **a TV chooser like the PC's.** "Switch" opens a screen that searches at once and
  shows every TV as a card: at home (Chromecast, Google TV, Samsung), ADB devices on the same
  Wi‑Fi (network debugging, e.g. a Fire TV) and Tailscale TVs with their delay; what answers on
  each (Cast, remote, ADB, Samsung) and whether it's online. Add by address right there.
- Android: a **Google Play** build (App Bundle, no self-update) next to the GitHub APK.
- Android: TV certificates of the remote (6466/6467) and Samsung (8002) are **pinned on first
  use**; pairing again or forgetting a TV learns them again.

### Changed

- Android: built with Gradle, AndroidX and Material; release APKs are signed with a new release
  key **with key rotation**, so installed apps keep updating (Android 9+ moves to the new key,
  Android 8 keeps the old one).
- Android: Settings → theme is one **Auto | Light | Dark** control, with **AMOLED** (pure black)
  as its own switch; a saved "Black" theme becomes Dark + AMOLED.
- Android: a proper settings gear icon.
- Windows, Linux, browser extension: no changes besides the version number.
- macOS: installs without GitHub CLI once the repository is public; licensing notes updated now
  that the original Fling is under the Boost Software License 1.0.

### Fixed

- Android 17: Settings closed itself when opened.
- Android 8–10: a crash on `WindowInsets.CONSUMED` (API 30).

## [0.5.0] - 2026-11-26

### Added

- Desktop: **Smart View for Samsung TVs and Miracast displays, inside the main panel** (no
  separate window; see [docs/smart-view.md](docs/smart-view.md)). Samsung TVs and Miracast
  displays in range over **Wi‑Fi Direct** appear in the normal TV chooser, so mirroring works
  without a shared network too (hotel rooms, guest Wi‑Fi). *Mirror screen* in the panel and the
  tray (`fling mirror`): Fling opens Windows' Cast panel and picks the TV itself (Linux: GNOME
  Network Displays over D-Bus), then moves the TV's display to its largest 16:9 mode — a 4:3
  mode like 1152×864 used to stretch the picture. *TV only / Extend / Duplicate* in the panel,
  remembered. With a Samsung on the same network, the panel's remote, typing, volume and apps
  drive it over the TV's own network remote (the TV asks "Allow?" once), it turns on over the
  network, and videos, music, photos and media links go to it over DLNA (YouTube links open in
  its YouTube app, other pages in its browser). The file server serves only the picked file and
  answers only the TV's address.
- Desktop: a **first-run welcome** — the language first, then a short animated tour (Skip,
  arrow keys); Settings → About replays it.
- Desktop: **Hide** under the extension hint removes *Cast this tab* and the hint from the panel
  and the tray; Settings → General → *Casting browser tabs* brings them back.
- Desktop: Settings → About shows the **build** (commit and date; "from source" for a run from
  the repository), and the copied system info includes it.
- Android: **Samsung TVs** (Smart View) in the same TV list — found over SSDP or added by IP. The
  app's remote (d-pad, back, home, power, volume, typing, app chips) drives them over the TV's
  own WebSocket; the TV asks "Allow?" once and Fling keeps its token. Links and phone files go to
  the TV over DLNA (YouTube opens in its app, other pages in the TV's browser), plus *Mirror
  screen* (opens Samsung's Smart View or the system Cast screen) and *Turn the TV on over the
  network* (Wake-on-LAN).
- Android: on first launch, the **language first** (Русский / English), then the tips in it;
  Settings → About can show the tips again and shows the **build** (version, commit, date).

### Changed

- Desktop: the tray menu is grouped in a steadier order (casting, playback, TV and tools,
  switches, windows, Quit); *Fling log* left the ADB submenu (it stays in Settings → About and
  as `fling log`); wording fixes in the ADB console and the extension.
- Desktop: the TV's dot is **really green or red** now: Fling checks every known TV in the
  background (all its ports at once, about a second) instead of turning green whenever a TV is
  selected. Click the TV's name in the panel to **switch TVs** in one click — each with its
  status; the TV chooser cards show the same dots.
- Desktop: *Open on TV…* is now *Files from this computer to the TV…* (videos, music or photos, a
  whole folder, a photo slideshow, recent), in the panel and the tray.
- Desktop: a real cog for Settings.
- Desktop: after a theme or language change, Fling opens the panel in its new look instead of
  Settings again.

### Fixed

- Desktop: up to 10 small windows flashed for a moment at every start, worst at boot with
  autostart (widgets were shown before they were put into the panel).
- Desktop: switching the theme or the language could leave no Fling running: the new copy
  talked to the old one while it was still quitting and exited. It now waits for the old copy
  to end, and only a running Fling that answers counts.
- Desktop: the switch between the panel (full or compact) and LIVE no longer shakes at
  125/150 % scaling: the morph window stays still and draws on whole pixels.

## [0.4.1] - 2026-11-26

Remote access over Tailscale, the TV screen on the phone, and a Catalog of official apps for the
TV.

### Added

- Android: **LIVE on the phone** — the TV's screen in Fling for Android with low latency
  (scrcpy: the official scrcpy-server, checked against its published SHA-256, hardware decoding
  straight to the screen), a mini remote over the picture, swipes as arrows, typing to the TV and a
  latency chip. Works at home and over Tailscale; quality adapts to the network.
- **Remote access over Tailscale** — desktop: TVs on your tailnet in the TV chooser, a *Remote
  access* page in Settings with what works away from home and an example ACL, a keep-alive with
  the link quality in the footer ("via Tailscale · 38 ms"), LIVE starting at Saver quality.
  Android: add a TV by its Tailscale address. See [docs/tailscale.md](docs/tailscale.md).
- Desktop: a **Catalog** tab in the Tools window (`fling catalog`) — install free apps on the TV
  over ADB (VLC, Kodi, Jellyfin, Moonlight, LocalSend, Tailscale, Material Files, F-Droid) and
  FFmpeg on the computer, from official sources only. Every download is checked against the
  publisher's checksum or F-Droid's signed index, and every APK against the developer's signing
  key; the tab shows what is already on the TV and opens or removes it.

## [0.4.0] - 2026-11-25

Settings and themes, a much bigger remote, playlists and slideshows, a Tools window for adb and
scrcpy, and signed releases with a guard on Windows. Android casts files from the phone.

### Added

- Windows: **signed releases** and **fling-guard**. Every release carries `SHA256SUMS.txt` with a
  minisign signature made with the Fling release key — see
  [SECURITY.md → Is my copy the real Fling?](SECURITY.md#is-my-copy-the-real-fling). The guard
  starts with Fling, checks the installed files against a signed list, lets only listed or
  trusted programs run as Fling's children, and stops a child that keeps 30% of the CPU for 90 s.
- Desktop: **Settings** window (gear in the panel's corner, the tray menu, `fling settings`):
  Appearance, General, Remote, Casting and **About** (`fling about`) with version, credits,
  licenses, an optional update check and "Copy details" for bug reports.
- Desktop: **11 themes** (6 dark, 5 light) and 11 accent colours, with a live preview on hover;
  "As the system" picks a day and a night theme and follows the system accent colour too.
- Desktop: **TV chooser window** — "Choose" (and *Find TVs…* in the tray) searches at once with
  an animation, lists TVs as cards (model, address, paired, recently seen) and adds a TV by IP;
  TVs added by hand can be removed.
- Desktop remote: **modes** under the app grid — Arrows, Touchpad, Numbers (digits, channels,
  input, guide) and Media (prev / next, stop, subtitles, audio track, colour keys).
- Desktop remote: **favourite apps** per TV — pin the app that is open, any app installed on the
  TV or a package by name; reorder, rename, restore the default set.
- Desktop remote: **scenes** — steps such as turn on, open an app, set the volume, press a key,
  wait, turn off; run from the panel, the tray or `fling scene "Name"`.
- Desktop remote: **sleep timer** with a one-minute warning, explicit Turn on / Turn off, and
  `fling sleep-timer N`, `fling tv-on`, `fling tv-off`.
- Desktop remote: optional **keys in any app** (Ctrl+Alt+Shift + arrows, Enter…) and the
  keyboard's media keys for the TV; both off by default.
- Desktop media: mov, opus and image links cast directly; webp / tiff / heic and very large photos
  are converted; avi, wmv, ts and similar play in the TV's own player over ADB.
- Desktop media: **queue** — several files, folders and m3u / m3u8 / pls playlists, with shuffle
  and repeat; `fling play`, `fling next`, `fling prev`.
- Desktop media: **photo slideshow** from a folder with an interval (`fling slideshow`).
- Desktop media: **subtitles** next to a video (or in `Subs\`) are found automatically, chosen in
  the menu or dropped on a playing film; SRT in Windows-1251 and ASS work.
- Desktop media: links with `?t=` / `#t=` start at that point; long videos **resume** where you
  stopped; **recent casts** in "Open on TV…"; playback speed 0.5×–2×.
- Desktop: **Tools** window (tray menu, the ADB badge, `fling tools`) finds adb and scrcpy already
  on the computer (PATH, Android SDK, WinGet, Scoop, Chocolatey, Homebrew…), lets you choose a copy
  and installs or updates them with progress and cancel; downloads are checked against the
  publisher's checksums.
- Browser extension: right-click to cast a page, link, video or audio, **"Cast from this
  moment"**, and type the selected text on the TV.
- Browser extension: **timestamps** in YouTube, Twitch, Vimeo and `#t=` links start the TV there.
- Browser extension: new **shortcuts** (cast from this moment, play / pause, ±30 s, TV volume)
  that you can assign in the browser.
- Browser extension: previous / next for YouTube, click the progress bar to seek, "Cast from the
  beginning" next to Resume, **recent casts**; the options page is split into sections.
- Android: cast **photos, videos and music from the phone** — Share → "Cast to TV" from Gallery or a
  file manager (several files play as a queue), "Open with", or "File from this phone" in the Link
  card. Fling serves them over Wi-Fi with seeking; photos are sent upright and sized for the TV
  (HEIC included); music shows its tags and cover.
- Android: a **playback notification** with lock-screen controls while something plays on the TV
  (pause, ±30 s, previous/next for a queue, stop); the **phone's volume keys** can drive the TV
  through it.
- Android: **sleep timer** in the remote (15 min to 2 h) — turns the TV off even with Fling closed,
  and never turns on a TV that is already off.
- Android: **Settings** (gear in the header): theme (system, light, dark, black AMOLED), accent
  colour incl. **Material You** wallpaper colours on Android 12+, with a live preview; switches for
  the notification, the volume keys and "Keep the screen on"; language, updates.

### Changed

- Desktop: "Appearance" moved from the tray menu into Settings.
- Desktop: Turn on / Turn off never toggles a slow TV back: POWER is sent only when the TV has just
  reported the opposite state.
- Desktop: redrawn keyboard and Home icons — a thin outline instead of a solid block.
- Android: no app logo inside the app; the header title lines up with the cards.

### Fixed

- Android: update check no longer crashes on a long numeric version; backups and device transfer
  exclude the pairing key; YouTube links are recognised only on youtube.com; the mic no longer
  races its own release; artwork cache is bounded.

### Security

- Network paths (`\server\share`, `file://host`) are refused for casting, also inside playlists
  and dropped folders.
- The local bridge can be limited to given extension IDs (`"bridge_extension_ids"` in
  `fling.json`).

## [0.3.3] - 2026-11-24

The desktop app (Windows above all) grows a LIVE section; Android and macOS are rebuilt
from the same code as 0.3.2.

### Added

- Desktop (Windows): **LIVE** — "Remote | ● LIVE" at the top of the panel. LIVE grows the panel
  into the TV's screen, live: the video edge to edge, one row of icon buttons under it (back,
  home, play, volume, power, a d-pad flyout), sizes S / M / L and full screen. Click the picture
  and the mouse becomes a real pointer on the TV; move it past the picture's edge (or press Alt)
  and it comes back. The mouse can also tap or just watch, the keyboard can go to the TV or stay
  on the PC, and "Sound on PC" brings the TV's sound to the computer (Android 11+).
- Desktop: LIVE watches how the picture is doing — the network delay to the TV, lost packets and
  skipped frames, as a coloured dot in the header — and says so when the picture may lag. Quality:
  auto / sharp / smooth / saver; auto steps down by itself. No extra buffering (lowest latency).
- Desktop: "Cursor on the TV (no picture)" — only the pointer, in a small window.
- Desktop: ADB console — commands on the selected TV with live output, quick commands, history and
  Stop; commands that may delete data or restart the TV ask first; pulled files land in Downloads.
- Desktop: ADB works as a fallback remote — keys go as key events when the TV isn't paired.
- Desktop: send files to the TV — drop them on LIVE or the ADB console, `fling send`, or Explorer's
  Send to → "Fling — to the TV": APKs install, a video / song / picture plays (copied over ADB when
  the TV can't fetch it), anything else lands in the TV's Download folder.
- Desktop: "Appearance" in the tray menu — dark, light or as the system, and the accent colour.
- Desktop: the "keyboard captured" strip has a Release / Capture button (remembered) and a tooltip
  that lists the keys that go to the TV.
- Desktop: `fling screen`, `fling mouse`, `fling adb`, `fling log`, `fling send`,
  `fling install-extension`.
- Windows: the setup ships scrcpy (LIVE), so nothing is downloaded on first use. "Install the
  extension…" adds the browser extension to Chrome or Edge by itself, with the manual steps as a
  fallback.
- NOTICE and THIRD-PARTY-NOTICES.md; the setup puts them, LICENSE and CREDITS.md next to Fling.

### Changed

- Desktop: what's playing comes from one lasting Cast connection the TV pushes its status to,
  instead of starting catt every 2 seconds (in the setup build, a second Fling.exe each time).
- Desktop: clearer keyboard and Home icons; hints and errors are grey instead of orange; the credit
  line wraps instead of hiding behind the language flag.
- LICENSE names the copyright holder of the port; source files carry SPDX headers.

## [0.3.2] - 2026-11-23

Includes the macOS update below (Russian / English, WASD, TV volume slider, no keychain prompts).

### Fixed

- Android: the app crashed on Android 8–12 when adding a TV by IP, sharing a YouTube link or
  looking up what's playing over ADB.
- Android: no crash when Back or a dark-mode switch lands during a TV status update.
- Desktop: key presses right after the TV wakes no longer fail with "TV closed the connection" —
  one TV-remote connection at a time.
- Desktop: a locked `fling.json` or an error in a button handler no longer closes Fling; Add TV
  by IP rejects digits such as "²" instead of crashing.
- Desktop (Windows): Cyrillic titles and TV names from catt are no longer garbled.
- Windows: the `fling` command works for user folders with spaces and when run with no arguments.

### Security

- Desktop: the browser bridge only casts web (http/https) links, not local or network files;
  artwork is fetched over http/https only; seek requests are bounded.
- Android: TV keys and the paired-remote certificate are kept out of backups; oversized
  remote-protocol frames are rejected.

### Changed

- Credit line names orfixe as the porter in the apps, the extension, the installer and macOS.

## macOS update - 2026-11-23

The macOS files in the [0.3.1] release were replaced; Windows, Android and the extensions are
unchanged.

### Added

- macOS: Russian / English like the Windows build — follows the system language; *Language* row in
  the panel and the right-click menu switches it and relaunches Fling.
- macOS: the keyboard button types on the TV live (letters appear as you type, Return runs the
  search) or sends on Return (right-click to choose); paste the clipboard on the TV with the
  clipboard button or ⌘V.
- macOS: W A S D as an alternative to the arrow keys (E = OK, Q = Back), picked with a small
  arrows / WASD switch under the d-pad; a compact key guide below it follows the switch.
- macOS: TV volume slider from the level the TV reports (from the Windows build) — percent of the
  TV's own scale, a bubble while dragging, the speaker mutes; TVs that don't report volume keep the
  − / mute / + keys.
- macOS: the small ⌨ badge beside the TV power key turns keyboard capture on / off (on by default).

### Changed

- macOS: built on the author's current Fling with the author's d-pad layout (the round pad is gone);
  the bright "keyboard captured" strip is now a quiet badge.

### Fixed

- macOS: Fling kept asking for access to a key in the keychain ("Always Allow" didn't stick). The
  TV remote's identity now stays in memory, loaded from Fling's own file — no keychain, no prompts.
  Pairing is kept.
- macOS: the pairing code field only took the English layout; the Russian one works now
  (ф и с в у а → A–F), as on Windows.
- macOS: the build failed with Command Line Tools on macOS 27 (SwiftUI macro plugin missing); it
  now falls back to the macOS 26 SDK and finds the binary in either build folder.
- macOS: signed with a local "Fling Port Local" identity when the Mac has one, so the signature no
  longer changes with every build.

## [0.3.1] - 2026-11-22

### Added

- Desktop: install an APK on the TV over ADB — Android badge → *Install APK…*, the same button in
  Connect TV, `fling install-apk app.apk`, or right-click an `.apk` in Explorer → *Install on TV (Fling)*
  (Windows). Several files at once install one split app. Clear messages for the usual failures
  (other signature, newer version installed, wrong processor, no space).
- Android: Fling checks for a newer release (quietly once a day, or *Version … · Check for updates*
  at the bottom), downloads `Fling.apk` and opens Android's own install screen; it goes over the
  old app, pairing and settings stay. While the repository is private, GitHub needs your own
  read-only token, which Fling asks for once and keeps only on the phone.
- Windows: a real setup, `Fling-Setup-<version>.exe` (Inno Setup): per-user install without admin
  rights, Start menu, optional desktop icon and autostart, the `.apk` menu and the `fling` command,
  uninstall from Settings → Apps.

### Changed

- Desktop: the d-pad is a round pad like on a TV remote — the four arrows sit at the same
  distance from OK, the whole quarter of the ring presses that arrow (hold to repeat), and
  Back / Home sit below its sides.
- Desktop: a strip at the top of the panel says when the keyboard is captured for the TV
  (Esc releases it); it hides while a text field is open.
- Windows (installed from source): Fling runs as `Fling.exe` with its own name and icon, so Task
  Manager lists "Fling" as one process instead of two "Python" ones.
- macOS: the same round d-pad and "keyboard captured" strip; Esc closes the panel.
- Desktop: TV volume as a slider with the TV's own level (the TV reports it over the remote
  session, no polling); the speaker icon mutes. TVs that don't report a volume keep the
  − / mute / + keys. The laptop's own volume keys no longer drive the TV.
- Desktop: the volume shows in percent; while you drag, a bubble above the slider shows the
  level. Works on TVs whose scale isn't 0–100.
- Desktop: shorter button labels ("Settings", "Reboot", "Turn on" instead of "… TV"), and the
  keyboard hint under the d-pad is gone — each button's tooltip names its key.

### Fixed

- Windows installer: Fling is stopped before catt is updated. Updating catt while Fling was
  running could fail and leave casting without catt; a rerun now repairs that.

## [0.3.0] - 2026-11-22

### Added

- Desktop: the laptop keyboard works as a TV remote — arrow keys (hold to scroll through menus),
  WASD, Enter, Backspace, numpad and media keys; WASD also works on a Russian layout.
  On Windows this works while the panel is open, even though Windows keeps the keyboard on
  the browser: arrows, Enter = OK, Backspace = Back, Home, +/− volume, Space, Esc closes the
  panel, Shift+←/→ seeks. The matching button in the panel lights up. Ctrl / Alt / Win
  shortcuts are left alone, and a text field gets the keyboard while it is open.
- Desktop: the keyboard icon opens a field for typing on the TV.
- Desktop: an Android badge shows whether ADB is connected. Once the TV allows debugging,
  Connect TV offers everyday tools: wake, sleep, home, screenshot, settings, apps,
  force-stop, reboot, disconnect. The Android button in the panel opens the same menu.
- macOS: a private build of Fling with the keyboard icon, installed from Terminal
  (`macos/install.sh`) so macOS doesn't quarantine it.
- macOS: the Mac keyboard drives the TV while the panel is open — arrows, Return = OK,
  Delete = Back, Home, +/− volume, Space, Shift+←/→ seeks; the matching key lights up.

### Fixed

- The TV no longer gets a flood of "Allow debugging?" prompts: Fling waits before retrying,
  doesn't connect by itself when Connect TV opens, and uses IPv4 only.
- Connect TV accepts a typed IP and a wireless-debugging port other than 5555 (or `IP:port`).
- If `adb` is missing, Connect TV shows where to download platform-tools.
- Fewer windows on top of each other: help doesn't open by itself, and Connect TV and the guide
  don't both stay open.

### Changed

- Connect TV and the extension options no longer show the YouTube-code and Bluetooth rows or the
  unused notification / port settings. Notifications and start-at-login stay in the tray menu.

## [0.2.0] - 2026-11-21

### Added

- **Windows port** (Windows 10 1809+ / 11, x64; ARM64 through emulation): the same tray panel,
  Connect TV window, remote, voice search and guide as on Linux. A standalone `Fling.exe`
  (catt and yt-dlp bundled) or an install from source with `windows\install.cmd`, both without
  admin rights. Start menu entry, `fling` command, start at login, Windows notifications.
- Windows: system-wide **Win+Shift+C**; if another app owns it, Ctrl+Alt+Shift+C, and the panel
  shows which one works.
- **Browser extension** for Chrome, Edge, Brave, Opera, Vivaldi, Yandex, Firefox and Safari,
  built from one source (`extension/build.py`): a popup remote, *Cast this tab* that resumes at
  the page's position, the page's own stream for sites yt-dlp can't open, *Cast link / video /
  page* in the right-click menu, Alt+Shift+C, pausing the page after casting, English and Russian.
- A local bridge on `127.0.0.1:47613` between the extension and the app
  (`desktop/fling_bridge.py`). It accepts browser extensions and local tools only (Host and
  Origin checks, a required `X-Fling` header). With it the panel's *Cast this tab* works with
  any browser, not just Firefox.
- A notification when the TV moves to another video or track. The bell in the panel, the tray
  menu and the extension settings turn it on (green) or off (red).
- Panel: a compact view (artwork and playback keys, labels in tooltips), a **?** button for the
  guide, a small language flag at the bottom, icons for every row, clearer labels
  (*Pair with TV* with a green TV-plus icon, *Cast copied link*, *Take screenshot*, *Select* next to the TV's name). The Connect TV window, the TV menu and screenshot messages are now translated into English too.
- Android: short tips on first launch, one at a time over the real screen (a spotlight and a
  small card with the system's Material motion) instead of a long help page; the full guide is
  one tap away. Choose between several TVs, add or remove TVs by IP.
- Android: `Fling.apk` 0.2.0 (version code 2). It is signed with a new key, so a phone with
  0.1.0 has to uninstall the old app first and pair the TV remote again.
- `android/build.sh` also works on Windows (Git Bash) and creates the debug key when missing.
- Linux: choose between several TVs from the panel footer, the tray menu and the Connect TV
  window; find TVs again; add a TV by IP address; identical names are told apart by address;
  paired TVs are marked. Built-in "How to use" guide (`fling help`, panel, tray menu).
- Step-by-step Windows guide in English and Russian (`docs/install-windows*.md`) and a Russian
  README.

### Fixed

- A TV added by IP now has to be a real address (each number 0–255). Asking the TV for its name closes the connection afterwards. On Android, removing the only TV also disconnects from it.

### Changed

- The desktop app moved to `desktop/` and is shared by Linux and Windows; every OS-specific
  call goes through `desktop/fling_platform.py`. Linux behaviour, paths and pairing are unchanged.
- Voice search on Windows records through `sounddevice` and resamples any device format
  (44.1/48 kHz, stereo or 4-channel array mics) to the TV's 8 kHz mono.
- The panel drops its transparent rounded corners in Remote Desktop sessions and without
  desktop composition (`"solid_panel"` in `fling.json` overrides).
- Missing English texts in the panel (TV screenshot, How to use, Connect TV, the footer).
- Linux: on battery, no background polling while the panel is closed; the
  Bluetooth remote service starts only when you ask for it.
- Linux: switching TVs resets now-playing and remote state for the new TV.
- Linux: background polling every 10 s instead of 2 s, using the cheap ADB read;
  `catt` is only polled for a live Cast session ADB can't see (≈10% of a CPU
  core saved while the panel is closed).

## [0.1.0] - 2026-11-21

### Added

#### Linux (KDE Plasma)

- Tray icon with a popover-style panel modelled on the macOS Fling panel:
  artwork, title, progress, play/pause, ±30 s, a debounced volume slider,
  stop, and a device footer with a switcher.
- Casting of the current Firefox tab (read from the session store) and of
  clipboard links through [catt](https://github.com/skorokithakis/catt);
  global **Meta+Shift+C** shortcut casts the current tab.
- Real now-playing: title, artist, position and play state read from the TV
  over ADB (`dumpsys media_session`), with artwork and duration looked up
  on YouTube.
- Optional YouTube "Link with TV code" for the exact video and position in
  the YouTube TV app, plus next / previous video.
- Detection of the frozen Cast session that native YouTube on Google TV
  reports: stale artwork is hidden and pause / seek are sent as remote keys.
- TV remote over the Android TV Remote v2 protocol: one-time code pairing
  (on-screen 0–9 / A–F keys, Cyrillic layout auto-mapped), power, app
  launcher, d-pad with Back / Home, volume, mute, typing and voice search;
  scrolling over the panel moves the d-pad.
- The laptop as a **Bluetooth LE remote** (HID over GATT, "Fling Remote")
  for when the network remote isn't paired.
- **Connect TV** window: one button finds the TV on the local network,
  pairs the remote, connects ADB and shows what still needs a tap on the TV.
- TV screenshots over ADB, saved to `~/Pictures/Fling`; black DRM-protected
  frames are detected and explained.
- English / Russian interface, switchable from the panel.
- Terminal remote `fling-tui`, installer / uninstaller `install.sh`.

#### Android

- Plain-Java app (Android 8.0+, no Google Play Services, no Gradle) with the
  same panel: now playing, link card, TV remote, device footer.
- Share a link to Fling and it plays on the TV; the last five links can be
  re-sent with one tap.
- Built-in Cast v2, Android TV Remote v2 and ADB clients: real now-playing
  and artwork straight from the TV, screenshots to `Pictures/Fling`.
- Phone volume keys control the TV while the app is open; touchpad mode
  (swipe = d-pad, tap = OK, long press = Back); Quick Settings tile
  "Pause on TV".
- English / Russian interface (RU | EN switch, follows the system by default).

#### Both

- Authorship line "Fling by Damion Rashford & Tatiana · unofficial port by orfixe",
  linking to the original repository.

### Security

- Release clean-up: the APK's manual-IP hint now shows an example address
  instead of a real one, and the TV's name is hidden in the screenshots.
