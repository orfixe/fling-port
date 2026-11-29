# SPDX-License-Identifier: MIT
"""LIVE picture choices that need no Qt: which video codec the TV encodes in hardware,
the scrcpy flags for a quality, and whether a failed start was the TV's encoder.

Measured on a 4K Android TV box (Android 14, 1080p UI, a moving picture):
its only H.264 encoder is software — 8 frames/s at 1280 px with all 4 cores busy, 19 at
800 px — while its hardware H.265 encoder gives 40–60 frames/s at 1280 px and about half
the key-to-picture delay. So the codec is picked per TV from what it has in hardware."""
import re

# (max size, frames/s, video bit rate). 60 frames/s where the network allows: the TV's
# encoder holds a frame or two before it sends them, so twice the frames is about half that wait.
QUALITY = {"auto": (1280, 60, "6M"), "clear": (1920, 30, "8M"),
           "smooth": (960, 60, "4M"), "saver": (960, 30, "2M")}
# A software encoder can't keep up with big frames: 800 px is the most that stays fluid.
SOFT_MAX = 800

_MIME = {"video/avc": "h264", "video/hevc": "h265"}
_SOFT_NAMES = ("omx.google.", "c2.android.")


def probe_cmd() -> list[str]:
    """`adb shell` arguments that list the TV's codecs (no push, ~0.3 s)."""
    return ["shell", "dumpsys media.player"]


def parse_encoders(text: str) -> dict:
    """{"h264": hw?, "h265": hw?} from `dumpsys media.player` — only the codecs the TV can
    encode; True when one of its encoders is hardware. {} when the text says nothing."""
    i = (text or "").find("Encoder infos")
    if i < 0:
        return {}
    out: dict = {}
    codec = name = None

    def close():
        if codec and name is not None:
            out[codec] = out.get(codec, False) or not soft[0]

    soft = [True]
    for line in text[i:].splitlines():
        m = re.match(r"\s*Media type '([^']+)'", line)
        if m:
            close()
            codec, name = _MIME.get(m.group(1)), None
            continue
        m = re.match(r'\s*Encoder "([^"]+)"', line)
        if m:
            close()
            name = m.group(1)
            # Google's encoders are software whatever the flags say (their OMX aliases say 0)
            soft = [name.lower().startswith(_SOFT_NAMES) or ".sw." in name.lower()]
            continue
        if name is not None and re.match(r"\s*software-only:\s*1", line):
            soft[0] = True
    close()
    return out


def choose(encoders: dict | None) -> tuple[str, bool | None]:
    """(codec, hardware?) for the LIVE picture: H.264 when the TV has it in hardware (every
    decoder takes it), else H.265 in hardware, else H.264 in software. None = not known."""
    e = encoders or {}
    if e.get("h264"):
        return "h264", True
    if e.get("h265"):
        return "h265", True
    if "h264" in e:
        return "h264", False
    return "h264", None


def video_flags(quality: str, codec: str = "h264", hw: bool | None = None) -> list[str]:
    """scrcpy flags for the picture. A software encoder gets at most SOFT_MAX px, except
    for "clear", which the user picks for sharpness."""
    size, fps, rate = QUALITY.get(quality, QUALITY["auto"])
    if hw is False and quality != "clear":
        size = min(size, SOFT_MAX)
    # no extra buffering anywhere: --video-buffer=0 shows each frame as soon as it's decoded
    flags = [f"--max-size={size}", f"--max-fps={fps}", f"--video-bit-rate={rate}", "--video-buffer=0"]
    if codec != "h264":
        flags.append(f"--video-codec={codec}")
    return flags


def encoder_failed(text: str) -> bool:
    """scrcpy's output says the TV's encoder refused to start or stopped."""
    tl = (text or "").lower()
    return ("capture/encoding error" in tl or "mediacodec" in tl or "codecexception" in tl
            or "illegalargument" in tl or ("encoder" in tl and "error" in tl))
