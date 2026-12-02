# SPDX-License-Identifier: MIT
"""fling_tvaudio without a TV or a box: CEC vendor parsing, which TV, the volume backends
(fakes in place of fling_nettv's), Roku keys only, the HDMI-CEC fallback (once, never on a
Samsung). Nothing on the network is contacted.

    python -m unittest discover -s desktop/tests
"""
import os
import subprocess
import sys
import time
import unittest
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

from PyQt6.QtCore import QCoreApplication  # noqa: E402

import fling_nettv as NT  # noqa: E402
import fling_samsung as SV  # noqa: E402
import fling_tvaudio as TA  # noqa: E402

_APP = QCoreApplication.instance() or QCoreApplication([])


def dumpsys(vendor, name="TV"):
    return (f"  HdmiDeviceInfo: CEC: logical_address: 0x00 device_type: 0 cec_version: 5 "
            f"vendor_id: {vendor} display_name: {name} power_status: 0\n"
            "  HdmiDeviceInfo: CEC: logical_address: 0x04 device_type: 4 vendor_id: 0 display_name: Mi\n")


class FakeBackend:
    def __init__(self, kind, can_read=True, can_set=True, level=20, set_ok=True):
        self.kind, self.can_read, self.can_set = kind, can_read, can_set
        self.level, self.set_ok = level, set_ok
        self.keys, self.sets, self.reads = [], [], 0

    def read(self, tv, conf):
        self.reads += 1
        return (self.level, False) if self.can_read else None

    def set(self, tv, conf, level):
        self.sets.append(level)
        if self.set_ok:
            self.level = level
        return self.set_ok

    def key(self, tv, conf, code):
        self.keys.append(code)
        if code == 24:
            self.level += 1
        elif code == 25:
            self.level -= 1
        return True


class Signal:
    def __init__(self):
        self.n = 0

    def emit(self, *a):
        self.n += 1


class FakeState:
    def __init__(self, conf, devices, box):
        self.conf, self.devices, self.device = conf, devices, box
        self.online = {}
        self.changed = Signal()
        self.panel_visible = lambda: True
        self.tv_volume = {"level": 7, "max": 15}
        self.tv_paired = True
        self.errors = []

    def adb_ok(self):
        return True

    def _set(self, **kw):
        self.errors.append(kw.get("last_error"))


class FakeF:
    def __init__(self, answers=None):
        self.cmds = []
        self.saved = 0
        self.answers = answers or {}

    def adb_cmd(self, ip, args, timeout=20):
        self.cmds.append((ip, list(args)))
        out = self.answers.get(args[1] if len(args) > 1 else "", "")
        return subprocess.CompletedProcess(args, 0, out, "")

    def save_conf(self, conf):
        self.saved += 1


BOX = {"name": "Mi TV Stick", "ip": "192.0.2.10", "kind": "android"}
SAMSUNG = {"name": "[TV] Samsung Q80 (55)", "ip": "192.0.2.20", "mac": "aa:aa:aa:aa:aa:01", "kind": "samsung"}
LG = {"name": "LG webOS TV", "ip": "192.0.2.50", "mac": "bb:bb:bb:bb:bb:02", "kind": "webos"}
ROKU = {"name": "TCL Roku TV", "ip": "192.0.2.60", "kind": "roku"}


class ParseTest(unittest.TestCase):
    def test_vendors(self):
        self.assertEqual(TA.cec_tv_vendor(dumpsys(240)), 0x0000F0)           # Samsung
        self.assertEqual(TA.cec_tv_vendor(dumpsys(0xE091)), 0x00E091)        # LG
        self.assertEqual(TA.cec_tv_vendor(dumpsys(0x080046)), 0x080046)      # Sony
        self.assertEqual(TA.cec_tv_vendor(dumpsys(0x00903E)), 0x00903E)      # Philips
        self.assertEqual(TA.cec_tv_vendor(dumpsys("0x8045")), 0x008045)      # Panasonic, hex
        self.assertIsNone(TA.cec_tv_vendor(dumpsys(0xFFFFFF)))               # the TV gave none
        self.assertIsNone(TA.cec_tv_vendor("no cec here"))
        self.assertEqual(TA.cec_tv_name(dumpsys(240, "Samsung TV")), "Samsung TV")

    def test_kinds(self):
        self.assertEqual(TA.vendor_kind(240), "samsung")
        self.assertEqual(TA.vendor_kind(0x00E091), "webos")
        self.assertEqual(TA.vendor_kind(0x080046), "upnp")
        self.assertEqual(TA.vendor_kind(0x00903E), "philips")
        self.assertEqual(TA.vendor_kind(0x008045), "viera")
        self.assertIsNone(TA.vendor_kind(0x123456))
        self.assertIsNone(TA.vendor_kind(None))
        with mock.patch.object(NT, "vendor_kind", lambda v: "roku" if v == 0x123456 else "upnp", create=True):
            self.assertEqual(TA.vendor_kind(0x123456), "roku")
            self.assertEqual(TA.vendor_kind(240), "samsung")                  # always this file's path


class ChoiceTest(unittest.TestCase):
    def conf(self):
        return {"samsung": {"tokens": {SAMSUNG["mac"]: "tok"}, "webos_keys": {LG["ip"]: "key"}, "tvs": []}}

    def test_known(self):
        devs = [SAMSUNG, LG, ROKU, BOX, dict(LG, ip="192.0.2.51", mac="x")]
        got = TA.known_tvs(devs, self.conf())
        self.assertEqual([c["ip"] for c in got], [SAMSUNG["ip"], LG["ip"], ROKU["ip"]])   # LG without a key: no
        conf = {"samsung": {"tokens": {}, "webos_keys": {}}}
        self.assertEqual([c["kind"] for c in TA.known_tvs(devs, conf)], ["roku"])

    def test_fitting_and_pick(self):
        cands = TA.known_tvs([SAMSUNG, LG, ROKU], self.conf()) + [{"ip": "192.0.2.70", "kind": "upnp"}]
        self.assertEqual([c["kind"] for c in TA.fitting(cands, "samsung", 240)], ["samsung"])
        self.assertEqual([c["kind"] for c in TA.fitting(cands, "webos", 0xE091)], ["webos"])
        self.assertEqual([c["kind"] for c in TA.fitting(cands, "upnp", 0x080046)], ["roku", "upnp"])
        self.assertEqual([c["kind"] for c in TA.fitting(cands, None, 0x123456)], ["roku", "upnp"])
        self.assertEqual([c["kind"] for c in TA.fitting(cands, None, None)], ["samsung"])   # no CEC: as before
        two = TA.fitting(cands, "upnp", 0x080046)
        self.assertIsNone(TA.pick(two, {}, set(), None))                       # two fit: the user picks
        self.assertEqual(TA.pick(two, {"192.0.2.70": True}, set(), None)["kind"], "upnp")
        self.assertEqual(TA.pick(two[:1], {}, set(), None)["kind"], "roku")


class WalkTest(unittest.TestCase):
    def test_set_directly(self):
        be = FakeBackend("webos")
        self.assertEqual(TA.walk(be, LG, {}, lambda: 35, sleep=lambda _s: None), (35, 35))
        self.assertEqual(be.sets, [35])
        self.assertEqual(be.keys, [])

    def test_keys_when_set_refused(self):
        be = FakeBackend("philips", set_ok=False, level=10)
        self.assertEqual(TA.walk(be, LG, {}, lambda: 13, sleep=lambda _s: None), (13, 13))
        self.assertEqual(be.keys, [24, 24, 24])
        be = FakeBackend("viera", can_set=False, level=10)
        self.assertEqual(TA.walk(be, LG, {}, lambda: 8, sleep=lambda _s: None), (8, 8))
        self.assertEqual(be.keys, [25, 25])

    def test_no_read(self):
        be = FakeBackend("roku", can_read=False, can_set=False)
        self.assertEqual(TA.walk(be, ROKU, {}, lambda: 50, sleep=lambda _s: None), (None, 50))
        self.assertEqual(be.keys, [])


class CecTest(unittest.TestCase):
    def test_offered(self):
        for vendor in (0x00E091, 0x080046, 0x00903E, 0x008045, 0x123456, None):   # LG, Sony, Philips, Panasonic, any, unnamed
            self.assertTrue(TA.cec_offered(vendor), vendor)
        self.assertFalse(TA.cec_offered(240))                # a Samsung alone ignores CEC volume
        self.assertTrue(TA.cec_offered(240, audio_system=True))   # with a receiver the keys go to the receiver
        with mock.patch.object(NT, "vendor_kind", lambda v: "samsung", create=True):
            self.assertFalse(TA.cec_offered(0x00E091))

    def test_the_bus_as_the_box_sees_it(self):
        tv = "    CEC: logical_address: 0x00 device_type: 0 cec_version: 5 vendor_id: 57489 display_name: LG TV power_status: 0 physical_address: 0x0000 port_id: -1\n"
        box = "    CEC: logical_address: 0x04 device_type: 4 cec_version: 5 vendor_id: 1877008 display_name: Box power_status: 0 physical_address: 0x1000 port_id: 0\n"
        avr = "    CEC: logical_address: 0x05 device_type: 5 cec_version: 5 vendor_id: 0x0009B0 display_name: AV Receiver power_status: 0 physical_address: 0x1000 port_id: 1\n"
        self.assertIsNone(TA.cec_audio_system(tv + box))
        self.assertIsNone(TA.cec_audio_system(""))
        self.assertEqual(TA.cec_audio_system(tv + box + avr + "  mSystemAudioActivated: true\n"),
                         {"name": "AV Receiver", "vendor": 0x0009B0, "active": True})
        self.assertEqual(TA.cec_audio_system("  mSystemAudioActivated: false\n" + avr)["active"], False)
        self.assertEqual(TA.cec_tv_vendor(tv + box + avr), 57489)          # the TV is still read next to it
        self.assertEqual(TA.cec_tv_name(tv + box + avr), "LG TV")

    def test_forwarding_is_what_the_box_says(self):
        def box(setting, legacy=""):
            def adb(args):
                out = setting if "cec_setting" in args else legacy
                return subprocess.CompletedProcess(args, 0, out, "")
            return adb
        self.assertIs(TA.cec_forwarding(box("volume_control_enabled = 1\n")), True)
        self.assertIs(TA.cec_forwarding(box("volume_control_enabled = 0\n")), False)
        self.assertIs(TA.cec_forwarding(box("Unknown command", "1\n")), True)      # Android 11 and older
        self.assertIs(TA.cec_forwarding(box("Unknown command", "0\n")), False)
        self.assertIsNone(TA.cec_forwarding(box("", "null\n")))

        def cec_off(args):                                   # forwarding "1" kept while HDMI-CEC itself is off
            out = "hdmi_cec_enabled = 0\n" if "hdmi_cec_enabled" in args else "volume_control_enabled = 1\n"
            return subprocess.CompletedProcess(args, 0, out, "")
        self.assertIs(TA.cec_forwarding(cec_off), False)

    def test_a_receivers_name_is_plain_text(self):
        avr = '    CEC: logical_address: 0x05 device_type: 5 vendor_id: 1 display_name: <b>Bar</b>&amp;"x" power_status: 0\n'
        self.assertEqual(TA.cec_audio_system(avr)["name"], "bBarbampx")

        def broken(args):
            raise OSError("adb is gone")
        self.assertIsNone(TA.cec_forwarding(broken))

    def test_enable_commands(self):
        calls = []

        def adb(args):
            calls.append(args)
            out = "Unknown command: cec_setting" if "cec_setting" in args else ""
            return subprocess.CompletedProcess(args, 0, out, "")
        self.assertTrue(TA.enable_cec_volume(adb))
        self.assertEqual(calls[0][1:4], ["cmd", "hdmi_control", "cec_setting"])
        self.assertEqual(calls[1][1:4], ["settings", "put", "global"])


class TvAudioTest(unittest.TestCase):
    def make(self, devices, vendor, conf=None):
        conf = conf if conf is not None else {"samsung": {"tokens": {SAMSUNG["mac"]: "tok"},
                                                          "webos_keys": {LG["ip"]: "key"}, "tvs": []}}
        s = FakeState(conf, devices, dict(BOX))
        self.F = FakeF()
        p = mock.patch.object(SV, "F", self.F)
        p.start()
        self.addCleanup(p.stop)
        tva = TA.TvAudio(s)
        tva._poll.stop()
        tva.bridge.run = lambda work, cb: cb(SV._safe(work))
        tva._serial = lambda work, cb: cb(SV._safe(work))
        tva._cec[BOX["ip"]] = vendor                        # no `dumpsys` on a box
        tva._cec_at[BOX["ip"]] = time.monotonic()
        tva._box_at = time.monotonic()                      # no box volume read over ADB
        # keep it until the test ends: a test that makes two would let the first be collected,
        # and Qt deletes its timers with it before this cleanup runs
        self.__dict__.setdefault("_alive", []).append(tva)
        self.addCleanup(tva._box_timer.stop)
        s.tva = tva
        return tva, s

    def backends(self, **kinds):
        fakes = {k: v for k, v in kinds.items()}
        p = mock.patch.object(NT, "volume_backend", lambda kind: fakes.get(kind), create=True)
        p.start()
        self.addCleanup(p.stop)
        p2 = mock.patch.object(NT, "upnp_renderer", lambda ip, timeout=2.5: None, create=True)
        p2.start()
        self.addCleanup(p2.stop)
        return fakes

    def test_samsung_box_stays_samsung(self):
        self.backends(webos=FakeBackend("webos"))
        tva, s = self.make([SAMSUNG, LG], 240)
        t = tva.tv()
        self.assertEqual((t["ip"], t["kind"]), (SAMSUNG["ip"], "samsung"))
        self.assertIs(TA.backend("samsung"), TA.SAMSUNG)
        self.assertEqual(tva.mode(), "net")
        # no known Samsung: never the LG, and never CEC forwarding
        tva, s = self.make([LG], 240)
        with mock.patch.object(tva, "_discover"):
            for _ in range(3):
                tva._tick()
        self.assertIsNone(tva.tv())
        self.assertFalse(any("hdmi_control" in " ".join(a) or "settings" in a for _ip, a in self.F.cmds))
        self.assertNotEqual(tva.mode(), "cec")
        tva._discover = lambda: None                         # no search of the real network from a test
        tva.set_pref("cec")                                  # even when asked for: not behind a Samsung alone
        self.assertFalse(any("volume_control_enabled" in a for _ip, a in self.F.cmds))
        self.assertFalse(tva.cec_on())
        self.assertFalse(tva.cec_offered())
        tva._avr[BOX["ip"]] = {"name": "Soundbar", "vendor": None, "active": True}
        self.assertTrue(tva.cec_offered())                   # a soundbar on the bus: the keys go to it
        tva.set_pref("cec")
        self.assertTrue(any(a[-2:] == ["volume_control_enabled", "1"] for _ip, a in self.F.cmds))
        self.assertTrue(tva.cec_on())

    def test_the_probe_reads_any_box(self):
        self.backends()
        tva, s = self.make([], None)
        del tva._cec[BOX["ip"]]                              # as on a box never asked
        del tva._cec_at[BOX["ip"]]
        self.F.answers["dumpsys hdmi_control | grep -E -m16 'logical_address|mSystemAudioActivated'"] = (
            "  mSystemAudioActivated: true\n"
            "    CEC: logical_address: 0x00 device_type: 0 cec_version: 5 vendor_id: 524358 display_name: BRAVIA power_status: 0\n"
            "    CEC: logical_address: 0x05 device_type: 5 cec_version: 5 vendor_id: 2480 display_name: Receiver power_status: 0\n")
        self.F.answers["cmd"] = "volume_control_enabled = 1\n"
        tva._probe_cec(BOX["ip"])
        self.assertEqual(tva._vendor(), 524358)              # Sony
        self.assertEqual(tva.audio_system(), {"name": "Receiver", "vendor": 2480, "active": True})
        self.assertTrue(tva.cec_on())                        # the box already forwards: no slider, the keys
        self.assertEqual(tva.mode(), "cec")
        self.assertEqual([a for _ip, a in self.F.cmds if "set" in a], [])      # read only: nothing was changed
        # a minute later the box says something else (forwarding switched off in its own Settings)
        self.F.answers["cmd"] = "volume_control_enabled = 0\n"
        tva._probe_cec(BOX["ip"])
        self.assertTrue(tva.cec_on())                        # not asked again within the minute
        tva._cec_at[BOX["ip"]] -= 61
        tva._probe_cec(BOX["ip"])
        self.assertFalse(tva.cec_on())
        self.assertIsNotNone(tva.box_volume())               # its slider is back

    def test_a_probe_that_started_before_the_choice_doesnt_undo_it(self):
        self.backends()
        tva, s = self.make([], 0x00E091)
        waiting = []
        run = tva.bridge.run
        tva.bridge.run = lambda work, cb: waiting.append((work, cb))
        tva._cec_at[BOX["ip"]] = -1e9
        tva._probe_cec(BOX["ip"])                            # reads "off"…
        tva.bridge.run = run
        tva.set_pref("cec")                                  # …the person turns it on meanwhile
        self.assertTrue(tva.cec_on())
        work, cb = waiting[0]
        self.F.answers["cmd"] = "volume_control_enabled = 0\n"
        cb(TA.SV._safe(lambda: ("    CEC: logical_address: 0x00 vendor_id: 57489 display_name: LG\n", False)))
        self.assertTrue(tva.cec_on())                        # the older read doesn't win

    def test_another_choice_made_while_cec_is_switching_on(self):
        self.backends()
        tva, s = self.make([], 0x00E091)
        waiting = []
        run = tva.bridge.run
        tva.bridge.run = lambda work, cb: waiting.append((work, cb))
        tva.set_pref("cec")
        tva.bridge.run = run
        tva.set_pref("off")                                  # before the box answered
        work, cb = waiting[0]
        cb(TA.SV._safe(work))                                # the enable lands now
        self.assertIn(["volume_control_enabled", "0"], [a[-2:] for a in self.cec_cmds()])
        self.assertFalse(tva.cec_on())

    def test_samsung_without_nettv_backends(self):
        with mock.patch.object(NT, "volume_backend", None, create=True):
            tva, s = self.make([SAMSUNG, LG], 240)
            self.assertEqual(tva.tv()["kind"], "samsung")

    def test_lg_dispatch(self):
        fakes = self.backends(webos=FakeBackend("webos", level=30))
        tva, s = self.make([SAMSUNG, LG], 0x00E091)
        tva._tick()
        self.assertEqual(tva.tv()["ip"], LG["ip"])
        self.assertTrue(tva.active())
        self.assertEqual(tva.volume()["level"], 30)
        self.assertTrue(tva.key(24))
        self.assertEqual(fakes["webos"].keys, [24])
        tva.set_level(44)
        self.assertEqual(fakes["webos"].sets, [44])
        self.assertEqual(tva.level, 44)
        self.assertIsNone(tva.want)

    def test_roku_keys_only(self):
        fakes = self.backends(roku=FakeBackend("roku", can_read=False, can_set=False))
        tva, s = self.make([ROKU], 0x123456)                # a maker with no kind: Roku fits
        tva._tick()
        self.assertEqual(tva.tv()["kind"], "roku")
        self.assertEqual(tva.mode(), "keys")
        self.assertTrue(tva.keys_only())
        self.assertFalse(tva.active())                      # no TV slider
        self.assertIsNotNone(tva.box_volume())              # the box's slider stays
        for code in (24, 164, 25):
            self.assertTrue(tva.key(code))
        self.assertEqual(fakes["roku"].keys, [24, 164, 25])

    def cec_cmds(self):
        return [a for _ip, a in self.F.cmds if ("set" in a or "put" in a)
                and ("volume_control_enabled" in a or "hdmi_control_volume_control_enabled" in a)]

    def test_cec_is_never_turned_on_by_itself(self):
        self.backends()                                      # no LG known, nothing on the network
        tva, s = self.make([SAMSUNG], 0x00E091)
        for _ in range(5):
            tva._tick()
        self.assertEqual(self.cec_cmds(), [])                # however long no TV turns up
        self.assertFalse(tva.cec_on())
        self.assertIsNone(tva.mode())                        # the box's own volume
        self.assertIsNotNone(tva.box_volume())

    def test_cec_when_the_person_chooses_it(self):
        self.backends()
        tva, s = self.make([SAMSUNG], 0x00E091)
        tva.set_pref("cec")
        self.assertEqual([a[-2:] for a in self.cec_cmds()], [["volume_control_enabled", "1"]])
        self.assertTrue(tva.cec_on())
        self.assertEqual(tva.mode(), "cec")
        self.assertTrue(tva.keys_only())
        self.assertIsNone(tva.tv())
        self.assertFalse(tva.key(24))                        # the box gets the key, forwards it
        self.assertIsNone(tva.box_volume())                  # its keys move the TV now: no slider
        tva2, _s = self.make([SAMSUNG], 0x00E091, conf=s.conf)   # Flingport restarted: the choice stands, nothing is sent
        tva2._tick()
        self.assertEqual(self.cec_cmds(), [])
        self.assertEqual(tva2.mode(), "cec")
        self.F.cmds.clear()
        tva2.set_pref(None)                                  # Auto again: what Flingport turned on goes off
        self.assertEqual(self.cec_cmds()[0][-2:], ["volume_control_enabled", "0"])
        self.assertFalse(tva2.cec_on())
        self.assertIsNotNone(tva2.box_volume())

    def test_a_box_that_forwards_by_its_own_setting_has_no_slider(self):
        self.backends()
        tva, s = self.make([SAMSUNG], 0x00E091)
        tva._fwd[BOX["ip"]] = True                           # read from the box, not set by Flingport
        self.assertTrue(tva.cec_on())
        self.assertEqual(tva.mode(), "cec")
        self.assertIsNone(tva.box_volume())
        tva.set_pref(None)                                   # Auto doesn't undo a setting that isn't Flingport's
        self.assertEqual(self.cec_cmds(), [])
        tva.set_pref("off")                                  # "the box's own volume" does
        self.assertEqual(self.cec_cmds()[0][-2:], ["volume_control_enabled", "0"])
        self.assertFalse(tva.cec_on())

    def test_a_level_that_doesnt_move_asks_the_box_again(self):
        self.backends()
        tva, s = self.make([SAMSUNG], 0x00E091)
        self.F.answers["cmd"] = "volume is 15 in range [0..15]"          # keys go out, the level stays
        tva.box_level, tva.box_max = 15, 15
        with mock.patch.object(TA.time, "sleep", lambda _s: None):
            tva.box_want = 9
            tva._send_box()
        self.assertNotIn(BOX["ip"], tva._cec)                # the next tick reads the box's CEC setting
        self.assertIsNotNone(tva.box_volume())               # and nothing is hidden on a guess

    def test_sony_renderer(self):
        fakes = self.backends(upnp=FakeBackend("upnp", level=12))
        with mock.patch.object(NT, "upnp_renderer", lambda ip, timeout=2.5: {"control": f"http://{ip}/rc", "max": 100},
                               create=True), \
                mock.patch.object(TA, "_ssdp_renderers", lambda near, timeout=2.5: ["192.0.2.77"]):
            tva, s = self.make([], 0x080046)
            tva._tick()                                      # the scan (its result comes later in the app)
            tva._tick()                                      # the level
        t = tva.tv()
        self.assertEqual((t["ip"], t["kind"], t["control"]), ("192.0.2.77", "upnp", "http://192.0.2.77/rc"))
        self.assertEqual(tva.mode(), "net")
        self.assertEqual(tva.volume()["level"], 12)
        self.assertEqual(self.F.cmds, [])                    # a network way: no CEC forwarding
        self.assertIn("192.0.2.77", [c["ip"] for c in tva.candidates()])


if __name__ == "__main__":
    unittest.main()
