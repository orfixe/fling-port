# SPDX-License-Identifier: MIT
"""Fling Agent's report parsing and the catalog's choice of build for old / 32-bit TVs."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_tvagent as AG  # noqa: E402


class AgentRows(unittest.TestCase):
    def test_content_query_rows(self):
        out = ("Row: 0 key=agent, value=app\n"
               "Row: 1 key=sdk, value=34\n"
               "Row: 2 key=abis, value=arm64-v8a,armeabi-v7a,armeabi\n"
               "Row: 3 key=problem, value=disk_low\t312 MB\n"
               "Row: 4 key=problem, value=wifi_weak\t-81 dBm\n"
               "Row: 5 key=fixed, value=low_power_standby_enabled=0\n")
        r = AG.parse_rows(out)
        self.assertEqual(r["kv"]["sdk"], "34")
        self.assertEqual(r["kv"]["abis"], "arm64-v8a,armeabi-v7a,armeabi")
        self.assertEqual(r["problems"], [("disk_low", "312 MB"), ("wifi_weak", "-81 dBm")])
        self.assertEqual(r["fixed"], ["low_power_standby_enabled=0"])

    def test_dex_lines(self):
        r = AG.parse_rows("agent\tadb\nsdk\t21\nproblem\tnet_standby_off\tlow_power_standby_enabled=1\n")
        self.assertEqual(r["kv"]["sdk"], "21")
        self.assertEqual(r["problems"], [("net_standby_off", "low_power_standby_enabled=1")])

    def test_describe(self):
        self.assertIn("312 MB", AG.describe("disk_low", "312 MB"))
        self.assertEqual(AG.describe("unknown_code", ""), "unknown_code")
        for code in AG.FIXABLE:
            self.assertIn(code, AG.PROBLEMS)


class CatalogBuilds(unittest.TestCase):
    def setUp(self):
        import fling_catalog as C
        self.C = C

    def test_own_processor_before_universal(self):
        have = {"": "app-universal.apk", "armeabi-v7a": "app-v7a.apk", "arm64-v8a": "app-arm64.apk"}
        self.assertEqual(self.C._pick_abi(["armeabi-v7a"], have), "armeabi-v7a")     # 32-bit userspace TV
        self.assertEqual(self.C._pick_abi(["arm64-v8a", "armeabi-v7a"], have), "arm64-v8a")
        self.assertEqual(self.C._pick_abi(["x86"], have), "")                          # no x86 build: universal
        self.assertIsNone(self.C._pick_abi(["x86", self.C.NO_UNIVERSAL], have))
        self.assertEqual(self.C._pick_abi(["armeabi-v7a"], {"": "a.apk"}), "")

    def test_fdroid_respects_old_android(self):
        entry = {"versions": {
            "new": {"manifest": {"versionCode": 30, "usesSdk": {"minSdkVersion": 26}, "nativecode": []}},
            "old": {"manifest": {"versionCode": 20, "usesSdk": {"minSdkVersion": 21}, "nativecode": []}},
        }}
        v, abi = self.C.fdroid_pick(entry, ["armeabi-v7a"], sdk=23)
        self.assertEqual(v["manifest"]["versionCode"], 20)
        v, abi = self.C.fdroid_pick(entry, ["armeabi-v7a"], sdk=34)
        self.assertEqual(v["manifest"]["versionCode"], 30)
        with self.assertRaises(Exception):
            self.C.fdroid_pick(entry, ["armeabi-v7a"], sdk=19)


if __name__ == "__main__":
    unittest.main()
