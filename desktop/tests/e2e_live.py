# SPDX-License-Identifier: MIT
"""LIVE against a TV with network debugging allowed for this computer: the picture Flingport
asks the TV for really comes, at every quality, with the codec Flingport would choose.

    python desktop/tests/e2e_live.py <the TV's address[:port]>

Not a unit test. No window opens: scrcpy records a few seconds to a temporary file with the
very flags the LIVE window uses (fling_live.video_flags), and the file must hold a picture.
The TV shows nothing new; nothing on it is changed."""
from __future__ import annotations

import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
import fling_live as LV  # noqa: E402
import fling_platform as P  # noqa: E402

SECONDS = 6


def main() -> int:
    serial = next((a for a in sys.argv[1:] if not a.startswith("-")), "")
    if ":" not in serial:
        serial += ":5555"
    scrcpy, adb = P.find_scrcpy(), P.find_adb()
    if not scrcpy or not adb:
        print("scrcpy or adb isn't on this computer:", scrcpy, adb)
        return 2
    bad = 0

    def check(name, ok, detail=""):
        nonlocal bad
        bad += not ok
        print(("PASS  " if ok else "FAIL  ") + name + (f"  [{detail}]" if detail else ""), flush=True)

    r = subprocess.run([adb, "-s", serial, *LV.probe_cmd()], capture_output=True, timeout=20)
    enc = LV.parse_encoders(r.stdout.decode(errors="replace"))
    codec, hw = LV.choose(enc)
    check("the TV lists its video encoders", bool(enc), str(enc))
    check("a codec is chosen for the picture", codec in ("h264", "h265"), f"{codec}, hardware: {hw}")
    env = dict(os.environ, ADB=adb)                  # the adb whose server already runs: no second server
    with tempfile.TemporaryDirectory(prefix="fling-live-") as tmp:
        for quality in LV.QUALITY:
            out = os.path.join(tmp, quality + ".mkv")
            cmd = [scrcpy, "-s", serial, "--no-window", "--no-audio", "--no-control", f"--record={out}",
                   f"--time-limit={SECONDS}", *LV.video_flags(quality, codec, hw)]
            try:
                p = subprocess.run(cmd, capture_output=True, timeout=SECONDS + 40, env=env)
                log = (p.stdout + p.stderr).decode(errors="replace")
            except subprocess.TimeoutExpired:
                check(f"LIVE {quality}: the picture comes", False, "scrcpy didn't finish")
                continue
            size = os.path.getsize(out) if os.path.isfile(out) else 0
            ok = size > 20_000 and not LV.encoder_failed(log)
            tail = " | ".join(x.strip() for x in log.splitlines() if "ERROR" in x or "WARN" in x)[:200]
            check(f"LIVE {quality}: the picture comes", ok,
                  f"{' '.join(LV.video_flags(quality, codec, hw))} -> {size // 1024} KB" + (f" · {tail}" if tail else ""))
    print("\nall passed" if not bad else f"\n{bad} failed", flush=True)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
