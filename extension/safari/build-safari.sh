#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
# Build the Safari version of the Flingport extension (run on a Mac with Xcode 15+).
#
#   ./extension/safari/build-safari.sh
#
# 1. builds extension/dist/safari with build.py
# 2. wraps it into an Xcode project (Safari extensions ship inside a small macOS app)
# 3. builds that app unsigned into extension/dist/safari-app/
#
# Then: open the app once, Safari → Settings → Advanced → "Show features for web
# developers", Develop → "Allow Unsigned Extensions", Settings → Extensions → enable Flingport.
# The extension needs the Flingport desktop app (python desktop/fling_app.py) running on the Mac.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
EXT="$HERE/.."
python3 "$EXT/build.py" safari
OUT="$EXT/dist/safari-xcode"
rm -rf "$OUT"
xcrun safari-web-extension-converter "$EXT/dist/safari" \
  --project-location "$OUT" --app-name "Flingport" \
  --bundle-identifier "io.github.orfixe.fling" \
  --macos-only --swift --no-open --no-prompt --force
cd "$OUT/Fling"
xcodebuild -scheme "Fling" -configuration Release \
  CODE_SIGN_IDENTITY="-" CODE_SIGNING_REQUIRED=NO \
  -derivedDataPath "$EXT/dist/safari-build" build | tail -3
mkdir -p "$EXT/dist/safari-app"
cp -R "$EXT/dist/safari-build/Build/Products/Release/Fling.app" "$EXT/dist/safari-app/"
echo "==> $EXT/dist/safari-app/Fling.app"
