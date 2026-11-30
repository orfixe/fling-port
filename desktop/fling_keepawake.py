# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""Keep an Android TV box reachable while it sleeps, and wake it from the computer.

A box in standby often drops off the network after a while (Android 13+ "Low Power Standby",
Wi-Fi sleep): ADB and the network remote stop answering and only the physical remote wakes
it. Two things help, both through ADB / the network, nothing installed:

  * keep: while the box answers, switch off what turns its network off in standby
    (Low Power Standby, the Wi-Fi sleep policy). Applied each time ADB comes up, because
    some boxes put the settings back after an update. Switchable: conf["tv_keep_net"].
  * wake: when the box doesn't answer, send Wake-on-LAN to the box and to the TV it is
    plugged into (a TV that wakes on LAN switches the box on over HDMI-CEC), then wait for
    ADB to come back.

MACs are learnt from the computer's neighbour table while a TV answers and kept in
conf["macs"] {ip: mac}. No Qt here; fling_app / fling_remote drive it."""
from __future__ import annotations

import re
import sys
import time

import fling_platform as P

IS_WIN = sys.platform == "win32"

# Each is tried, a failure is fine. Checked on a Mi TV Stick (Android 14): Low Power Standby is on
# by default and cuts the network 5 s after the screen goes off (`cmd power` has no switch for it
# there, the global setting works: dumpsys shows mIsEnabled=false at once); Xiaomi boxes also go
# into suspend when asleep unless sleep_mode_mitv_go_suspend is 0 — set only where it exists.
KEEP_CMDS = (
    ["shell", "settings", "put", "global", "low_power_standby_enabled", "0"],
    ["shell", "settings", "put", "global", "wifi_sleep_policy", "2"],
    ["shell", 'v=$(settings get global sleep_mode_mitv_go_suspend); '
              '[ "$v" = "1" ] && settings put global sleep_mode_mitv_go_suspend 0; echo ok'],
)
WAKE_WAIT = 60.0          # seconds to wait for the box after Wake-on-LAN
_MAC_RX = re.compile(r"([0-9a-f]{2}(?:[-:][0-9a-f]{2}){5})", re.I)


def norm_mac(mac: str) -> str:
    h = re.sub(r"[^0-9a-f]", "", (mac or "").lower())
    return ":".join(h[i:i + 2] for i in range(0, 12, 2)) if len(h) == 12 and h != "0" * 12 else ""


def neighbour_mac(ip: str) -> str:
    """The MAC the computer last saw for `ip` on the home network, or ""."""
    if not ip or ip.count(".") != 3:
        return ""
    try:
        if IS_WIN:
            out = P.run(["arp", "-a", ip], capture_output=True, text=True, timeout=5,
                        encoding="oem", errors="replace").stdout
        else:
            out = P.run(["ip", "neigh", "show", ip], capture_output=True, text=True, timeout=5).stdout
    except Exception:
        return ""
    for line in (out or "").splitlines():
        if ip in line.split() or line.strip().startswith(ip + " "):
            m = _MAC_RX.search(line)
            if m:
                return norm_mac(m[1])
    return ""


def learn(conf: dict, ip: str) -> str:
    """Remember the MAC of a TV that answers right now; returns it ("" when unknown)."""
    mac = neighbour_mac(ip)
    if mac:
        macs = conf.setdefault("macs", {})
        if macs.get(ip) != mac:
            macs[ip] = mac
    return mac or (conf.get("macs") or {}).get(ip, "")


def keep(adb, ip: str) -> list[str]:
    """Run KEEP_CMDS through `adb(args, timeout)` → CompletedProcess-like; what worked."""
    done = []
    for args in KEEP_CMDS:
        try:
            r = adb(args, 8)
        except Exception:
            continue
        out = ((getattr(r, "stdout", "") or "") + (getattr(r, "stderr", "") or "")).lower()
        if getattr(r, "returncode", 1) == 0 and "unknown" not in out and "error" not in out \
                and "exception" not in out:
            done.append(" ".join(args[1:]))
    return done


def wake(conf: dict, box_ip: str, tv: dict | None, wol) -> list[str]:
    """Send Wake-on-LAN to the box and to the TV behind it. `wol(mac, ip)` sends the packets.
    Returns what was woken ("box", "tv"); empty when no MAC is known."""
    sent = []
    mac = (conf.get("macs") or {}).get(box_ip) or neighbour_mac(box_ip)
    if mac and wol(mac, box_ip):
        sent.append("box")
    if tv:
        tmac = tv.get("mac") or (conf.get("macs") or {}).get(tv.get("ip") or "") or neighbour_mac(tv.get("ip") or "")
        if tmac and wol(tmac, tv.get("ip")):
            sent.append("tv")
    return sent


def wait_for(probe, timeout: float = WAKE_WAIT, every: float = 3.0, stop=None) -> bool:
    """Call probe() every few seconds until it is true or the time is up."""
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if stop is not None and stop.is_set():
            return False
        try:
            if probe():
                return True
        except Exception:
            pass
        time.sleep(every)
    return False


PHRASES = [
    ("Включаю ТВ по сети…", "Turning the TV on over the network…"),
    ("ТВ включён", "The TV is on"),
    ("ТВ не проснулся по сети. Включите его пультом один раз — Flingport настроит его, чтобы он "
     "оставался на связи во сне.",
     "The TV didn't wake over the network. Turn it on with its remote once and Flingport sets it up "
     "to stay reachable while it sleeps."),
    ("Не знаю MAC-адрес приставки — включите её пультом один раз, Flingport его запомнит.",
     "I don't know the box's MAC address. Turn it on with its remote once and Flingport remembers it."),
    ("Не терять связь со спящим ТВ", "Stay connected while the TV sleeps"),
    ("Приставка не отключает сеть во сне (Android: Low Power Standby, сон Wi‑Fi, глубокий сон Xiaomi), "
     "поэтому её можно включить с компьютера или телефона. Во сне она потребляет чуть больше.",
     "The box keeps its network on while asleep (Android: Low Power Standby, Wi‑Fi sleep, Xiaomi's deep "
     "sleep), so it can be turned on from the computer or the phone. It uses a little more power asleep."),
]
