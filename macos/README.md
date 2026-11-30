# Private macOS build (keyboard icon)

Port build of Flingport for macOS with the keyboard-icon `RemoteView` change, and the
Mac keyboard as the TV remote while the panel is open (`KeyRemote.swift`).
Fling is by Damion Rashford and Tatiana, see [CREDITS.md](../CREDITS.md).
This build is not affiliated with them.

## Why Safari deletes the zip

Browser downloads get a **quarantine** flag. Ad-hoc-signed apps (same as upstream
Fling without Developer ID) are often blocked or removed as “malware”. Upstream
avoids this by installing via `curl` / Terminal — we do the same.

## Install on a Mac (recommended)

```sh
curl -fsSL https://raw.githubusercontent.com/orfixe/flingport/main/macos/install.sh \
  -o /tmp/install-fling-port.sh
bash /tmp/install-fling-port.sh
```

Or from a clone:

```sh
./macos/install.sh
```

Installs to `~/Applications/Flingport.app` (until 0.8.9 `Fling Port.app`: renamed in place), re-signs locally, strips quarantine.
Nothing is installed unless the files match the release's signed `SHA256SUMS.txt`
(checked with `minisign` or an already installed, verified Flingport).
`FLING_PORT_UNVERIFIED=1` installs your own build without the check (the guard then only
reports); `FLING_PORT_FROM_DIR=<folder>` takes the release files from a folder.

## Guard

`Sources/FlingKit/Guard/` — self check at start, a check of every program Flingport starts,
CPU watchdog, `~/Library/Logs/Fling Port/guard.log`. See
[SECURITY.md → macOS](../SECURITY.md#what-protects-you-after-the-install-macos).
Code that starts programs uses `GuardedProcess.run` / `GuardedProcess.launch` (or
`SystemProcessRunner`, which is already checked); a tool installer calls
`ToolTrust.register(path:expectedSHA256:)` after installing.

```sh
Fling.app/Contents/MacOS/Fling --guard-check /opt/homebrew/bin/scrcpy   # what the guard thinks
Fling.app/Contents/MacOS/Fling --guard-selfcheck
Fling.app/Contents/MacOS/Fling --verify-release SHA256SUMS.txt Fling Info.plist
```

## What this build adds to upstream Fling

- the **browser extension** bridge (`127.0.0.1:47613`, same protocol as Windows / Linux) —
  `Sources/FlingKit/BrowserBridge.swift`, handler in `Sources/Fling/PortServices.swift`. The
  unpacked Chrome / Firefox builds of `extension/` ship in `Fling.app/Contents/Resources/extension`;
  *Settings → Casting → Show extension folder* copies them to
  `~/Library/Application Support/Fling Port/extension` to load from there
  (Chrome / Edge / Brave: Developer mode → Load unpacked; Firefox: about:debugging → Load
  Temporary Add-on). The extension talks HTTP to the app, so there is no native-messaging
  manifest to install. Safari: `extension/safari/build-safari.sh` needs full Xcode
  (`safari-web-extension-converter`), which the Command Line Tools don't have.
- **⌃⌥⌘C** casts the current tab from anywhere (Carbon hot key, no Accessibility permission);
- files / folders / m3u / pls as a **queue**, **photo slideshows**, subtitles, resume
  (`MediaFiles.swift`, `MediaQueue.swift` — one lasting `catt cast` per item);
- "Now on TV" **notifications** when the video / track changes; a **Settings** window.
- **Add TV by IP…** / **Forget a TV** in the TV chooser (Samsung, LG, Roku, Philips, Panasonic);
- the **TV helper** (asked once, Settings → General): Fling Agent and `tv-icons.dex` over ADB —
  the TV's own app names and icons on the tiles, "Add an app from the TV", **Dimming** in "⋯"
  (`TVAgent.swift`, `TVIcons.swift`, `TVHelper.swift`);
- **Optimise TV…** in the ADB block: `pm disable-user` only, Safe / Caution / Expert, Restore all
  (`TVTweaks.swift`, lists in `android/assets/tv-cleanup.json`);
- **Settings → Panel layout** (presets, block order, hidden blocks, tiles per row, key size) and
  the **pinned remote** window ("⋯" → Pin the remote).

Tests: `macos/Tests/` (swift-testing). With the Command Line Tools only (no Xcode) upstream's
XCTest suite can't build; run the port's tests against a package of `FlingKit` with
`SDKROOT=<MacOSX26.x.sdk> swift test -Xswiftc -plugin-path -Xswiftc
/Library/Developer/CommandLineTools/usr/lib/swift/host/plugins/testing`.

## Layout

- `UPSTREAM_REF` — the upstream Fling commit the build uses.
- `Sources/` — this port's files, laid over upstream `Sources/` (changed copies + new files).
- `upstream-base/` — upstream's version of each changed file, for merging a newer upstream.
- `Sources/FlingKit/Samsung/` — Smart View for Samsung TVs (remote, apps, DLNA, SSDP, Wake-on-LAN);
  see [docs/smart-view.md](../docs/smart-view.md#on-a-mac).
- `Tests/` — the port's tests (Swift Testing), laid over upstream `Tests/`.
- `Fling.entitlements` — the hardened-runtime exceptions (microphone, Apple Events).
- `update-upstream.sh [ref]` — three-way merges upstream `ref` (default `main`) into `Sources/`.

## Build on a Mac

```sh
./macos/build.sh
# → macos/dist/Fling.app.zip + Fling + Info.plist
```

CI: `.github/workflows/macos-fling.yml`.
