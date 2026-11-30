#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
#
# Builds tvkeyboard/ into assets/tv-keyboard.apk: Flingport's keyboard for the TV (draws nothing),
# installed over ADB while LIVE runs so the TV's own on-screen keyboard doesn't cover the
# picture. Rebuild after changing it; the APK is committed so a normal build needs nothing
# extra. Releases sign it with the release key; Flingport reinstalls it when the signature differs.
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
if [ ! -d "$SDK" ] && [ -n "${LOCALAPPDATA:-}" ]; then SDK="$LOCALAPPDATA/Android/Sdk"; fi
if [ -z "${JAVA_HOME:-}" ] && [ -n "${LOCALAPPDATA:-}" ] && [ -d "$LOCALAPPDATA/Android/jdk-17.0.21.1+2" ]; then
    export JAVA_HOME="$LOCALAPPDATA/Android/jdk-17.0.21.1+2"
fi
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$PATH"
PLATFORM=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
ext=""; [ -f "$BT/d8.bat" ] && ext=".bat"
exe=""; [ -f "$BT/aapt2.exe" ] && exe=".exe"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

"$BT/aapt2$exe" compile -o "$tmp/res.zip" --dir tvkeyboard/res
"$BT/aapt2$exe" link -o "$tmp/base.apk" -I "$PLATFORM/android.jar" --manifest tvkeyboard/AndroidManifest.xml "$tmp/res.zip"
javac --release 8 -nowarn -cp "$PLATFORM/android.jar" -d "$tmp/classes" tvkeyboard/FlingKeyboard.java
"$BT/d8$ext" --min-api 26 --output "$tmp" "$tmp"/classes/app/fling/keyboard/*.class
python - "$tmp/base.apk" "$tmp/classes.dex" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], "classes.dex")
PY
"$BT/zipalign$exe" -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
if [ -n "${FLING_ANDROID_KS:-}" ] && [ -n "${FLING_ANDROID_KS_PASS:-}" ]; then
    # releases: the release key (windows\android-key.ps1 -Agent builds this too)
    "$BT/apksigner$ext" sign --ks "$FLING_ANDROID_KS" --ks-key-alias fling \
        --ks-pass env:FLING_ANDROID_KS_PASS --key-pass env:FLING_ANDROID_KS_PASS \
        --out assets/tv-keyboard.apk "$tmp/aligned.apk"
    echo "signed with the Flingport release key"
else
    echo "WARNING: no release key given - signed with the local debug key (development only)" >&2
    "$BT/apksigner$ext" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
        --ks-key-alias androiddebugkey --out assets/tv-keyboard.apk "$tmp/aligned.apk"
fi
rm -f assets/tv-keyboard.apk.idsig
echo "assets/tv-keyboard.apk: $(wc -c < assets/tv-keyboard.apk) bytes"
