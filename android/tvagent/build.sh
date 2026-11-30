#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
#
# Builds tvagent/ (+ tvtool/Health.java) into assets/tv-agent.apk: Fling Agent (app.fling.tv), the
# small companion Flingport installs on the TV over ADB. Java only, no native code, so one APK runs on
# every processor (ARM 32 / 64, x86) — there is no "universal" vs per-ABI split to get wrong —
# and on Android 5.0 (API 21) and later.
#
# Signed with Flingport's release key when windows\android-key.ps1 -Agent passes it in
# (FLING_ANDROID_KS / FLING_ANDROID_KS_PASS, alias "fling"); otherwise with the local debug key
# for development only (it says so). Rebuild after changing it; the APK is committed.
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

"$BT/aapt2$exe" compile -o "$tmp/res.zip" --dir tvagent/res
"$BT/aapt2$exe" link -o "$tmp/base.apk" -I "$PLATFORM/android.jar" --manifest tvagent/AndroidManifest.xml \
    --java "$tmp/gen" "$tmp/res.zip"
javac --release 8 -nowarn -cp "$PLATFORM/android.jar" -d "$tmp/classes" \
    tvagent/*.java tvtool/Health.java "$tmp"/gen/app/fling/tv/R.java
"$BT/d8$ext" --min-api 21 --lib "$PLATFORM/android.jar" --output "$tmp" $(find "$tmp/classes" -name '*.class')
python - "$tmp/base.apk" "$tmp/classes.dex" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], "classes.dex")
PY
"$BT/zipalign$exe" -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
if [ -n "${FLING_ANDROID_KS:-}" ] && [ -n "${FLING_ANDROID_KS_PASS:-}" ]; then
    "$BT/apksigner$ext" sign --ks "$FLING_ANDROID_KS" --ks-key-alias fling \
        --ks-pass env:FLING_ANDROID_KS_PASS --key-pass env:FLING_ANDROID_KS_PASS \
        --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
        --out assets/tv-agent.apk "$tmp/aligned.apk"
    echo "signed with the Flingport release key"
else
    echo "WARNING: no release key given - signed with the local debug key (development only)" >&2
    "$BT/apksigner$ext" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
        --ks-key-alias androiddebugkey --out assets/tv-agent.apk "$tmp/aligned.apk"
fi
rm -f assets/tv-agent.apk.idsig
"$BT/apksigner$ext" verify --print-certs assets/tv-agent.apk | grep -E "Signer #1 certificate (DN|SHA-256)" || true
echo "assets/tv-agent.apk: $(wc -c < assets/tv-agent.apk) bytes"
