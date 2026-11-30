#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# A gamepad test screen for the TV (checks Flingport's gamepad): padtest.apk next to this script.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
export PATH="$LOCALAPPDATA/Android/jdk-17.0.21.1+2/bin:$PATH"
PLATFORM=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
"$BT/aapt2.exe" link -o "$tmp/base.apk" -I "$PLATFORM/android.jar" --manifest AndroidManifest.xml
javac --release 8 -nowarn -cp "$PLATFORM/android.jar" -d "$tmp/classes" PadTest.java Anim.java
"$BT/d8.bat" --min-api 26 --output "$tmp" "$tmp"/classes/app/fling/padtest/*.class
python - "$tmp/base.apk" "$tmp/classes.dex" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z: z.write(sys.argv[2], "classes.dex")
PY
"$BT/zipalign.exe" -f 4 "$tmp/base.apk" "$tmp/a.apk"
"$BT/apksigner.bat" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out padtest.apk "$tmp/a.apk"
rm -f padtest.apk.idsig
echo "padtest.apk: $(wc -c < padtest.apk) bytes"
