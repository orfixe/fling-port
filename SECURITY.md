# Security

Flingport is open source: anyone can read it, build it and change it. That is a feature —
but it also means anyone can build a copy with something bad inside and call it "Flingport".
This page explains how to tell the real releases apart, what Flingport does to protect
itself on your computer, and how to report a problem.

## Report a vulnerability

Please **do not open a public issue**. Use GitHub's private reporting
(*Security → Report a vulnerability* on the repository page). You will get an answer
within a few days. Please include the version, the OS and the steps to reproduce.

## Is my copy the real Flingport?

Only files from the **Releases page of `orfixe/fling-port`** are official. Every release
carries `SHA256SUMS.txt` and its signature `SHA256SUMS.txt.minisig`, made with the
Flingport release key. The secret half of that key exists only on the maintainer's machine —
not in this repository, not in CI, not in any cloud.

Release public key (minisign / Ed25519):

```
untrusted comment: minisign public key: 2532E17649C7EA66
RWRm6sdJduEyJc2SZt5ee5tDKKaWvAoJcDttUeHJh1wve7upw8c0p5AJ
```

Check a download on **any OS** with [minisign](https://jedisct1.github.io/minisign/)
(`winget install jedisct1.minisign`, `brew install minisign`, `apt install minisign`):

```sh
minisign -Vm SHA256SUMS.txt -p fling-release.pub   # the list is genuine
sha256sum -c SHA256SUMS.txt --ignore-missing       # your file is on the list
```

or with Fling's own tool: `fling-guard verify SHA256SUMS.txt`. On a Mac, `macos/install.sh`
does this by itself before it installs anything (see below).

A copy that fails this check — or comes from anywhere else — is not Flingport, whatever it
calls itself. Forks are welcome, but they are signed with *their* key (or none), and
they must not use the Flingport release key or claim to be the official build.

## What protects you after the install (Windows)

`fling-guard.exe` (source in [`guard/`](guard/), Rust, ~0.5 MB on disk, ~2 MB of RAM)
starts together with Flingport:

1. **Signed file list.** The setup contains `fling.manifest` — the SHA-256 of *every*
   file of the install — signed with the release key. On every start the guard checks the
   signature, then compares all files in the background at low priority. A changed file,
   an added DLL or script, or a junction → Flingport is closed and you are told what changed.
   Flingport checks the guard itself against the same list before starting it.
2. **Every program Flingport starts is checked.** Flingport runs inside a Windows Job Object;
   Windows reports each new process to the guard at once. It may run only if it is
   - a file of the signed list with the same hash (adb, scrcpy…), or
   - in a folder only an administrator can write (System32, Program Files), or
   - a tool from the Tools window (adb, scrcpy) registered with its exact path and
     SHA-256 when it was installed with the publisher's checksum, found in a standard
     place (Android SDK, PATH, WinGet…) or picked by you — the same bytes only, or
   - signed by its publisher (Authenticode).

   Anything else — a miner dropped into `%TEMP%`, an unsigned helper — is stopped
   immediately and you get a warning. Processes cannot leave the job.
3. **CPU watchdog.** A process started by Flingport that keeps more than 30% of the whole
   machine for 90 s is stopped (Flingport itself is only reported, never killed).
4. Log: `%LOCALAPPDATA%\Fling\logs\guard.log`.

Builds from source (no signed list) run the same checks in **report-only** mode.

### Honest limits

- Software running as *your* Windows user can, in principle, replace all of Flingport's
  files at once, the guard included. The guard detects partial tampering, bad updates and
  programs dropped next to Flingport — it is not an antivirus. Keep Windows Defender on.
- If the release key ever leaked, signatures would no longer prove anything: the key
  would be replaced and announced on the Releases page.
- Code signing with an Authenticode certificate (SmartScreen reputation) is planned.

## What protects you after the install (macOS)

There is no separate guard process on the Mac: the checks are built into Flingport itself
(Swift, `macos/Sources/FlingKit/Guard/`) and use what macOS provides — code signatures
(Security framework), the hardened runtime and the process tree (libproc).

1. **Checked install.** `macos/install.sh` downloads `Fling` + `Info.plist` (or the zip),
   `SHA256SUMS.txt` and `SHA256SUMS.txt.minisig`, checks the signature with the release key
   above and every file's SHA-256 against the list. Anything that doesn't match → nothing is
   installed. The check uses `minisign` (installed with Homebrew when it's missing), or the
   Flingport that is already installed and verified (`Fling --verify-release`, a built-in
   minisign verifier: Ed25519 from CryptoKit, BLAKE2b in Swift). It also refuses a release
   older than the installed one. `FLING_PORT_UNVERIFIED=1` skips the check for a build you made
   yourself.
2. **Self check at every start.** The whole app bundle must pass a strict code-signature check
   (a changed, added or removed file breaks it), signed ad-hoc or by this Mac's own
   "Flingport Local" identity. A verified install carries a sealed receipt, and the SHA-256 of
   the signed program is kept in `~/Library/Application Support/Fling Port/install.plist`;
   the program on disk must still have it. A problem → you are told what is wrong and Flingport
   Port quits.
3. **Every program Flingport starts is checked first** — catt, osascript, openssl, and the
   tools added later (adb, scrcpy, tailscale, brew). The path is resolved to the real file
   (links in `~/.local/bin` or `/opt/homebrew/bin` are judged by what they point to). It may run
   only if it is
   - in a folder only an administrator can change (owned by root all the way up: `/usr/bin`,
     `/bin`, root-installed `/usr/local/bin`…), or
   - signed by Apple, a Developer ID or the Mac App Store (checked offline), or
   - a program you allowed: unsigned programs (Homebrew builds, uv's Python…) are shown with
     their path and SHA-256 and run only after you click *Allow*; Flingport remembers those
     exact bytes and asks again when they change (after `brew upgrade`). The Tools window
     registers the tools it installs the same way, with the publisher's checksum where there is
     one. List: `~/Library/Application Support/Fling Port/trusted-tools.json`.
   - Scripts: the interpreter (`#!`, also `/usr/bin/env python3`) passes the same rules, and the
     script file itself must be in an admin-only folder or allowed by its hash — `catt` (a
     Python script from uv) is allowed together with its Python.

   Unsigned code in a temporary folder (`/tmp`, `/var/folders`, `~/Downloads`, caches, the
   Trash, other volumes) is refused outright. Every 5 s Flingport also looks at all processes
   below it: one started *by* its programs that these rules refuse is stopped (except below an
   installer run such as `brew install`).
4. **CPU watchdog.** A process started by Flingport that keeps more than 30% of the whole
   machine (all cores) busy for 90 s is stopped and you are told. Flingport itself is never
   stopped.
5. **Hardened runtime.** The app is signed with `--options runtime`: no code injection through
   `DYLD_*` variables, no unsigned libraries, no debugger attach. Only two exceptions are
   granted: the microphone (voice search) and Apple Events (reading the browser's tab).
6. Log: `~/Library/Logs/Fling Port/guard.log` (1 MB, two older files kept).

Builds from source (`./macos/build.sh`, no verified receipt) run the same checks in
**report-only** mode: everything is logged, nothing is refused or stopped
(`defaults write app.orfixe.flingport guardMode enforce` turns enforcing on).

### Honest limits (macOS)

- Software running as *your* macOS user can replace the whole app, re-sign it ad-hoc, and
  rewrite the receipt, the install record and the list of allowed programs. The checks catch
  partial tampering, bad downloads and programs dropped next to Flingport's tools — not malware
  that already owns your account. Keep macOS up to date and XProtect on.
- **No Gatekeeper, no notarization.** Those need an Apple Developer ID (a paid Apple
  account), which this port doesn't have: the app is signed ad-hoc or with a self-made local
  identity, so macOS itself vouches for nothing. That's why `install.sh` downloads with
  `curl` (no quarantine) and checks the release signature itself.
- Child processes are checked by the file they start from, not by what they load: a Python
  you allowed can run any Python code, a script's imports aren't hashed. Programs Flingport
  didn't start are not watched. Checks happen just before the start (and every 5 s for
  grandchildren), so a file swapped in between can slip through once.
- Developer-ID signatures are checked offline: a revoked certificate isn't noticed until
  macOS itself notices.
- If the release key ever leaked, signatures would no longer prove anything: the key would be
  replaced and announced on the Releases page.

## Other safeguards in the code

- The browser bridge listens on `127.0.0.1` only, accepts extension origins only
  (optionally pinned IDs), rejects DNS rebinding, and needs a custom header + JSON body.
- Only `http(s)` links are cast from outside; UNC paths are refused (no NTLM leaks).
- Downloads (scrcpy, platform-tools) use HTTPS and are checked against the publisher's
  checksums where they exist.
- Android updates go through Android's own installer, which refuses an APK signed with a
  different key.
- GitHub Actions are pinned by commit SHA; CI never holds the release key.
- Smart View (Samsung / Miracast): to send a file over DLNA, Flingport starts a small web server
  that serves only the one file you picked, under a random path, and answers only the
  IP address of the TV it was sent to; every other client gets 404. Picking another file
  replaces it; the server stops when Flingport quits.
- The Samsung network remote uses the TV's own TLS port (8002), whose certificate is
  self-signed by Samsung, so Flingport accepts that certificate for the connection to the TV's
  local address (there is nothing to verify it against). Only remote keys, typed text and
  app launches go over it; the access token the TV hands out is kept in `fling.json`.
- Mirroring uses Windows' own Cast panel; Flingport picks the TV in it through UI Automation
  only by its exact name and never when the panel already shows a connection. Display
  modes are changed only on the display that appeared after *Mirror screen*.

## The Catalog (extra modules)

The Catalog tab of the Tools window installs extra apps on the TV (VLC, Kodi, Jellyfin,
Moonlight, LocalSend, Tailscale, Material Files, F-Droid) and extra PC programs (FFmpeg).
Only the projects' own channels are used, and nothing is installed unless it passes every
check:

| Source | Where the checksum comes from |
|---|---|
| GitHub Releases | GitHub's `digest` of the uploaded asset, plus the project's checksum file where there is one — both must agree. |
| VideoLAN, Kodi (mirror networks) | `file?sha256` asked from the official host itself (`get.videolan.org`, `mirrors.kodi.tv`) with redirects refused; the file itself may come from any mirror. |
| pkgs.tailscale.com | `file.sha256` next to the APK on Tailscale's own server, redirects refused. |
| F-Droid | `entry.jar`, signed by the F-Droid repository key (fingerprint `43238d51…a9c9ccab`, pinned in the code), gives the SHA-256 of `index-v2.json`; the index gives each APK's SHA-256 and signer. An index older than one already seen is refused. |

On top of that, each APK's **signer certificate** must match the developer's key pinned in
`desktop/fling_catalog.py` (for F-Droid: the signer listed in the signed index), and its
package name must be the expected one; Android verifies the signature itself on install,
and afterwards Flingport checks that the package really is on the TV. PC programs are
registered with the guard by exact hash, like adb and scrcpy. If a developer changes keys,
the install stops with "not signed with the developer's key" until the pin is updated —
the intended, safe failure.

## Future modules

Third-party modules will have to be signed by their author, shown with the author's key
fingerprint before install, and run in a separate restricted process (Windows
AppContainer: no access to your files, LAN only unless declared) under the same guard.
Unsigned modules will not load.

## For the maintainer: releasing

```powershell
# once: create the key (asks for a password), then commit ONLY the .pub
guard\target\release\fling-sign.exe keygen
copy $env:USERPROFILE\.fling-signing\fling-release.pub security\fling-release.pub

# every release
powershell -ExecutionPolicy Bypass -File windows\build.ps1 -Official   # signs fling.manifest
guard\target\release\fling-sign.exe sign dist\SHA256SUMS.txt           # signs the release list
```

Back up `%USERPROFILE%\.fling-signing\` offline (a USB stick in a drawer). Never put the
secret key or its password into the repository, CI secrets or chat.
