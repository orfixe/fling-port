# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""HDMI-CEC on an Android TV box: the settings that make the box and the TV behave as one.

Taken from a box where it works well (Mi TV Stick, Android 14, behind a Samsung TV). Flingport puts
these back over ADB each time ADB comes up, so a reset or an update can't undo them:

  hdmi_cec_enabled           1          CEC on
  tv_wake_on_one_touch_play  1          the box wakes → the TV turns on and switches to it
  tv_send_standby_on_sleep   1          the box sleeps → the TV goes off too
  power_control_mode         broadcast  standby goes to every device on HDMI
  routing_control            1          the TV follows the box's input
  set_menu_language          0          the TV doesn't change the box's language
  volume_control_enabled     0 on a Samsung (it ignores CEC volume, and forwarding breaks the
                             box's own volume); other makers: fling_tvaudio decides

With ADB kept alive in standby (fling_keepawake), "Turn on" from the computer wakes the box and
the box turns the TV on over CEC — no physical remote needed.

Only boxes (CEC device type 4, playback): an Android TV set (type 0) is left as it is. Android 12+
takes `cmd hdmi_control cec_setting set`; older boxes the hdmi_control_* global settings."""
from __future__ import annotations

import re

SAMSUNG = 0x0000F0
PROFILE = (
    # cec_setting name, value, the global setting on Android 11 and older (None: none)
    ("hdmi_cec_enabled", "1", "hdmi_control_enabled"),
    ("tv_wake_on_one_touch_play", "1", "hdmi_control_auto_wakeup_enabled"),
    ("tv_send_standby_on_sleep", "1", "hdmi_control_auto_device_off_enabled"),
    ("power_control_mode", "broadcast", None),
    ("routing_control", "1", None),
    ("set_menu_language", "0", None),
)
_SETTING = re.compile(r"^\s*([a-z_]+) \((?:int|string)\): (\S+)")
_TYPE = re.compile(r"getCecLocalDeviceTypes: (\d+)|mDeviceType: (\d+)")
_TV_VENDOR = re.compile(r"logical_address: 0x00 .*?vendor_id: (\d+)")

DUMPSYS = ["shell", "dumpsys hdmi_control"]


def parse(dumpsys: str) -> dict:
    """{"settings": {name: value}, "playback": bool, "cec": bool, "tv_vendor": int|None}"""
    settings = {}
    for line in (dumpsys or "").splitlines():
        m = _SETTING.match(line)
        if m:
            settings.setdefault(m[1], m[2])
    t = _TYPE.search(dumpsys or "")
    dtype = int(t[1] or t[2]) if t else None
    v = _TV_VENDOR.search(dumpsys or "")
    return {"settings": settings, "playback": dtype == 4, "cec": "mIsCecAvailable: true" in (dumpsys or ""),
            "tv_vendor": int(v[1]) if v else None}


def wanted(state: dict) -> list[tuple[str, str, str | None]]:
    """What differs from the profile on this box (empty: all good, or not a box)."""
    if not state["playback"]:
        return []
    want = list(PROFILE)
    if state["tv_vendor"] == SAMSUNG:
        want.append(("volume_control_enabled", "0", "hdmi_control_volume_control_enabled"))
    have = state["settings"]
    if not have:                         # Android 11 and older: no cec_setting list, set them all
        return [w for w in want if w[2]]
    return [w for w in want if have.get(w[0]) not in (None, w[1])]


def apply(adb) -> list[str]:
    """Read the box's CEC and put the profile back where it differs. `adb(args)` → CompletedProcess.
    Returns what changed ("name=value")."""
    r = adb(DUMPSYS)
    st = parse(r.stdout or "")
    if not st["playback"]:
        return []
    done = []
    for name, value, legacy in wanted(st):
        if st["settings"]:
            r = adb(["shell", "cmd", "hdmi_control", "cec_setting", "set", name, value])
            ok = r.returncode == 0 and not re.search(r"error|exception|unknown|invalid",
                                                     ((r.stdout or "") + (r.stderr or "")).lower())
        else:
            r = adb(["shell", "settings", "put", "global", legacy, value])
            ok = r.returncode == 0
        if ok:
            done.append(f"{name}={value}")
    return done
