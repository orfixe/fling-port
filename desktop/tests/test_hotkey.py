import os
import sys
import threading
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_platform as P


class Parse(unittest.TestCase):
    def test_default_and_spare(self):
        self.assertEqual(P.hotkey_parse("Win+Shift+C"), (8 | 4, 0x43))
        self.assertEqual(P.hotkey_parse("ctrl+alt+shift+c"), (2 | 1 | 4, 0x43))

    def test_keys(self):
        self.assertEqual(P.hotkey_parse("Alt+7"), (1, 0x37))
        self.assertEqual(P.hotkey_parse("Ctrl+F5"), (2, 0x74))
        self.assertEqual(P.hotkey_parse("F9"), (0, 0x78))

    def test_rejected(self):
        for t in ("", None, "Shift+C", "C", "Win+Shift+Ж", "Hyper+C", "Ctrl+F25", "Ctrl+Space"):
            self.assertIsNone(P.hotkey_parse(t), t)

    def test_bad_setting_means_default(self):
        for bad in (None, "", 5, True, ["Win+Shift+C"]):
            self.assertEqual(P.GlobalHotkey(lambda: None, bad).wanted, P.GlobalHotkey.DEFAULT)

    def test_label_round_trip(self):
        for t in ("Win+Shift+C", "Ctrl+Alt+Shift+C", "Win+Ctrl+9", "Alt+F12", "F1"):
            self.assertEqual(P.hotkey_label(*P.hotkey_parse(t)), t)
        self.assertEqual(P.hotkey_label(*P.hotkey_parse("shift+win+c")), "Win+Shift+C")


@unittest.skipUnless(P.IS_WIN, "RegisterHotKey is Windows only")
class Register(unittest.TestCase):
    def test_restart_frees_the_old_key(self):
        hk = P.GlobalHotkey(lambda: None, "Ctrl+Alt+Shift+F11")
        try:
            self.assertEqual(hk.start(), "Ctrl+Alt+Shift+F11")
            self.assertEqual(hk.restart("Ctrl+Alt+Shift+F12"), "Ctrl+Alt+Shift+F12")
            other = P.GlobalHotkey(lambda: None, "Ctrl+Alt+Shift+F11")
            self.assertEqual(other.start(), "Ctrl+Alt+Shift+F11")      # free again after restart
            other.stop()
        finally:
            hk.stop()

    def test_taken_key_falls_back(self):
        first = P.GlobalHotkey(lambda: None, "Ctrl+Alt+Shift+F10")
        second = P.GlobalHotkey(lambda: None, "Ctrl+Alt+Shift+F10")
        try:
            self.assertEqual(first.start(), "Ctrl+Alt+Shift+F10")
            got = second.start()
            if got is None:
                self.skipTest("Win+Shift+C and Ctrl+Alt+Shift+C are taken here (Flingport running?)")
            self.assertIn(got, (P.GlobalHotkey.DEFAULT, P.GlobalHotkey.SPARE))
        finally:
            second.stop()
            first.stop()


if __name__ == "__main__":
    unittest.main()
