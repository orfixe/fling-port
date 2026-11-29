# SPDX-License-Identifier: MIT
"""fling_cec: reading `dumpsys hdmi_control` and what differs from the profile."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_cec as CEC  # noqa: E402

GOOD = """device type from getCecLocalDeviceTypes: 4
mIsCecAvailable: true
  hdmi_cec_enabled (int): 1 (default: 1) [modifiable]
  hdmi_cec_version (int): 6 (default: 6) [modifiable]
  routing_control (int): 1 (default: 1) [modifiable]
  power_control_mode (string): broadcast (default: broadcast) [modifiable]
  volume_control_enabled (int): 0 (default: 1) [modifiable]
  tv_wake_on_one_touch_play (int): 1 (default: 1) [modifiable]
  tv_send_standby_on_sleep (int): 1 (default: 1) [modifiable]
  set_menu_language (int): 0 (default: 0) [modifiable]
    CEC: logical_address: 0x00 device_type: 0 cec_version: 5 vendor_id: 240 display_name: TV power_status: 0
    CEC: logical_address: 0x04 device_type: 4 cec_version: 5 vendor_id: 1877008 display_name: Box power_status: 0
"""


class Profile(unittest.TestCase):
    def test_good_box_needs_nothing(self):
        st = CEC.parse(GOOD)
        self.assertTrue(st["playback"])
        self.assertEqual(st["tv_vendor"], CEC.SAMSUNG)
        self.assertEqual(CEC.wanted(st), [])

    def test_reset_box_gets_profile_back(self):
        bad = GOOD.replace("tv_send_standby_on_sleep (int): 1", "tv_send_standby_on_sleep (int): 0") \
                  .replace("volume_control_enabled (int): 0", "volume_control_enabled (int): 1")
        names = [w[0] for w in CEC.wanted(CEC.parse(bad))]
        self.assertEqual(sorted(names), ["tv_send_standby_on_sleep", "volume_control_enabled"])

    def test_not_samsung_volume_left_alone(self):
        lg = GOOD.replace("vendor_id: 240 display_name: TV", "vendor_id: 57489 display_name: TV") \
                 .replace("volume_control_enabled (int): 0", "volume_control_enabled (int): 1")
        self.assertEqual(CEC.wanted(CEC.parse(lg)), [])

    def test_tv_set_untouched(self):
        tv = GOOD.replace("getCecLocalDeviceTypes: 4", "getCecLocalDeviceTypes: 0") \
                 .replace("tv_send_standby_on_sleep (int): 1", "tv_send_standby_on_sleep (int): 0")
        self.assertEqual(CEC.wanted(CEC.parse(tv)), [])

    def test_old_android_uses_global_settings(self):
        old = "device type from getCecLocalDeviceTypes: 4\nmIsCecAvailable: true\n"
        w = CEC.wanted(CEC.parse(old))
        self.assertTrue(w and all(x[2] for x in w))


if __name__ == "__main__":
    unittest.main()
