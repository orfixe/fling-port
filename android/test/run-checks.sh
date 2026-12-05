#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
#
# Runs the Android code's plain-JVM checks (no device, no Android SDK): each one is compiled
# with only the sources it needs, as its header says. Prints one "CHECKS <name> <run> <failed>"
# line per check and the total; exits non-zero when any check fails or doesn't run.
# Needs JDK 17+. CI: .github/workflows/tests.yml.
set -uo pipefail
cd "$(dirname "$0")/.."
out=build/check
rm -rf "$out"; mkdir -p "$out"

run() {   # run <class> <sources…>
    local cls=$1; shift
    if ! javac -nowarn -encoding UTF-8 -d "$out/$cls" "$@" 2>&1; then
        echo "CHECKS $cls 0 compile-error"; return 1
    fi
    java -ea -Dfile.encoding=UTF-8 -cp "$out/$cls" "app.fling.$cls" | grep -E "^(CHECKS|FAIL)"
}

S=src/app/fling
{
    run AudioChainCheck $S/AudioChain.java test/AudioChainCheck.java
    run CastAuthCheck  $S/CastAuth.java $S/Proto.java test/jvm/L.java test/CastAuthCheck.java
    run CustomKeysCheck $S/CustomKeys.java $S/SamsungProto.java $S/WebOsProto.java test/CustomKeysCheck.java
    run IrCheck        $S/IrProto.java test/IrCheck.java
    run LayoutCheck    $S/RemoteLayout.java test/LayoutCheck.java
    run NetTvCheck     $S/WebOsProto.java $S/NetTvProto.java test/NetTvCheck.java
    run SamsungCheck   $S/WebOsProto.java $S/SamsungProto.java test/SamsungCheck.java
    run ScrcpyCheck    $S/ScrcpyProto.java test/ScrcpyCheck.java
    run TvAudioCheck   $S/WebOsProto.java $S/NetTvProto.java $S/TvAudioProto.java test/TvAudioCheck.java
    run WebOsCheck     $S/WebOsProto.java test/WebOsCheck.java
} | tee "$out/result.txt"

awk '/^CHECKS/ { n++; total += $3; if ($4 != "0") bad++ }
     END { printf "android checks: %d programs, %d checks, %d with failures\n", n, total, bad; exit (n == 10 && bad == 0) ? 0 : 1 }' "$out/result.txt"
