# SPDX-License-Identifier: MIT
"""fling_fastkeys without a TV: a fake adb (run/popen) and a socket pair in place of the forward.
Run: python -m unittest discover -s desktop/tests"""
import io
import os
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_fastkeys as FK  # noqa: E402


def wait(cond, t=5.0):
    end = time.monotonic() + t
    while time.monotonic() < end:
        if cond():
            return True
        time.sleep(0.01)
    return False


class FakeProc:
    def __init__(self):
        self.stdout = io.BytesIO(b"")
        self.rc = None

    def poll(self):
        return self.rc

    def wait(self, timeout=None):
        self.rc = 0
        return 0

    def kill(self):
        self.rc = -9


class FakeAdb:
    """Answers the few adb calls FastKeys makes; records them."""
    def __init__(self, remote_size=None, forward_ok=True):
        self.calls, self.remote_size, self.forward_ok = [], remote_size, forward_ok
        self.procs = []

    def run(self, cmd, **kw):
        self.calls.append(cmd[3:])
        args = cmd[3:]
        out, rc = "", 0
        if args[:1] == ["shell"] and args[1].startswith("stat"):
            out = f"{self.remote_size}\n" if self.remote_size else ""
            rc = 0 if self.remote_size else 1
        elif args[:2] == ["forward", "tcp:0"]:
            out, rc = ("51234\n", 0) if self.forward_ok else ("", 1)
        return subprocess.CompletedProcess(cmd, rc, out, "")

    def popen(self, cmd, **kw):
        self.calls.append(cmd[3:])
        p = FakeProc()
        self.procs.append(p)
        return p


class Msg(unittest.TestCase):
    def test_key_msg(self):
        m = FK.key_msg(FK.KEY_DOWN, 22, 3, 1)
        self.assertEqual(len(m), 14)
        self.assertEqual(m, bytes([0, 0]) + struct.pack(">III", 22, 3, 1))
        self.assertEqual(FK.key_msg(FK.KEY_UP, 164)[:2], b"\x00\x01")

    def test_press_is_down_then_up(self):
        m = FK.press_msg(19)
        self.assertEqual(m, FK.key_msg(0, 19) + FK.key_msg(1, 19))

    def test_command(self):
        c = FK.server_command("5.0.1", 0x1abc)
        self.assertIn("CLASSPATH=/data/local/tmp/fling-scrcpy-server-5.0.1.jar app_process /", c)
        self.assertIn("com.genymobile.scrcpy.Server 5.0.1 scid=00001abc", c)
        for opt in ("tunnel_forward=true", "video=false", "audio=false", "control=true",
                    "send_device_meta=false", "send_dummy_byte=true"):
            self.assertIn(opt, c)


class Session(unittest.TestCase):
    def setUp(self):
        fd, self.jar = tempfile.mkstemp()
        os.write(fd, b"x" * 1234)
        os.close(fd)
        self.tv, self.pc = socket.socketpair()
        self.fallback = []

    def tearDown(self):
        os.remove(self.jar)
        for s in (self.tv, self.pc):
            try:
                s.close()
            except OSError:
                pass

    def make(self, adb, connect=None, server=True):
        def dial(addr, timeout):
            self.assertEqual(addr, ("127.0.0.1", 51234))
            self.tv.sendall(b"\x00")                      # the server's dummy byte
            return self.pc
        return FK.FastKeys("10.0.0.5", adb=lambda: "adb", serial=lambda: "10.0.0.5:5555",
                           server=(lambda: (self.jar, "5.0.1")) if server else (lambda: None),
                           run=adb.run, popen=adb.popen, fallback=self.fallback.append,
                           log=lambda m: None, connect=connect or dial)

    def read(self, n):
        self.tv.settimeout(3)
        b = b""
        while len(b) < n:
            b += self.tv.recv(n - len(b))
        return b

    def test_first_press_falls_back_then_fast(self):
        adb = FakeAdb()
        fk = self.make(adb)
        self.assertFalse(fk.press(23))                   # not up yet: the caller sends it the old way
        self.assertTrue(wait(lambda: fk.ready))
        self.assertTrue(fk.press(23))
        self.assertTrue(fk.press(20))
        self.assertEqual(self.read(56), FK.press_msg(23) + FK.press_msg(20))
        pushed = [c for c in adb.calls if c[:1] == ["push"]]
        self.assertEqual(pushed, [["push", self.jar, "/data/local/tmp/fling-scrcpy-server-5.0.1.jar"]])
        shell = [c for c in adb.calls if c[:1] == ["shell"] and "app_process" in c[1]]
        self.assertEqual(len(shell), 1)
        fk.stop(2)
        self.assertIn(["forward", "--remove", "tcp:51234"], adb.calls)
        self.assertFalse(fk.press(23))
        self.assertEqual(self.fallback, [])

    def test_no_push_when_same_size(self):
        adb = FakeAdb(remote_size=1234)
        fk = self.make(adb)
        fk.start()
        self.assertTrue(wait(lambda: fk.ready))
        self.assertFalse([c for c in adb.calls if c[:1] == ["push"]])
        fk.stop(2)

    def test_no_server_backs_off(self):
        adb = FakeAdb()
        fk = self.make(adb, server=False)
        self.assertFalse(fk.press(23))
        self.assertTrue(wait(lambda: fk._fails == 1))
        self.assertFalse(fk.press(23))                   # within the backoff: no new attempt
        time.sleep(0.1)
        self.assertEqual(fk._fails, 1)
        self.assertFalse(adb.calls)

    def test_forward_failure(self):
        adb = FakeAdb(forward_ok=False)
        fk = self.make(adb)
        fk.start()
        self.assertTrue(wait(lambda: fk._fails == 1))
        self.assertFalse(fk.ready)
        self.assertFalse(adb.procs)

    def test_tv_closes_session(self):
        adb = FakeAdb()
        fk = self.make(adb)
        fk.start()
        self.assertTrue(wait(lambda: fk.ready))
        self.tv.close()                                  # the server on the TV is gone
        self.assertTrue(wait(lambda: not fk.ready))
        self.assertTrue(wait(lambda: ["forward", "--remove", "tcp:51234"] in adb.calls))
        self.assertFalse(fk.press(23))                   # the next press starts a new session

    def test_send_failure_hands_key_to_fallback(self):
        adb = FakeAdb()
        fk = self.make(adb)
        fk.start()
        self.assertTrue(wait(lambda: fk.ready))

        class Broken:
            def sendall(self, b):
                raise OSError("broken pipe")

            def shutdown(self, how):
                pass

            def close(self):
                pass
        fk._sock = Broken()
        self.assertTrue(fk.press(66))
        self.assertTrue(wait(lambda: self.fallback == [66]))
        self.assertTrue(wait(lambda: not fk.ready))

    def test_idle_teardown(self):
        adb = FakeAdb()
        fk = self.make(adb)
        fk._idle = 0.5
        fk.start()
        self.assertTrue(wait(lambda: fk.ready))
        self.assertTrue(wait(lambda: not fk.ready, 4))
        # the forward is removed a moment after the session stops being ready: wait for it
        self.assertTrue(wait(lambda: ["forward", "--remove", "tcp:51234"] in adb.calls, 4), adb.calls)

    def test_dummy_byte_retry(self):
        """adb forward accepts before the server listens: EOF first, then the real server."""
        adb = FakeAdb()
        tries = []

        def dial(addr, timeout):
            tries.append(1)
            if len(tries) < 3:
                a, b = socket.socketpair()
                a.close()                                # EOF: nobody there yet
                return b
            self.tv.sendall(b"\x00")
            return self.pc
        fk = self.make(adb, connect=dial)
        fk.start()
        self.assertTrue(wait(lambda: fk.ready))
        self.assertEqual(len(tries), 3)
        fk.stop(2)


class Mouse(unittest.TestCase):
    """The TV's mouse over the same control session (UHID, as the Android app's ScrcpyProto)."""

    def test_messages(self):
        c = FK.uhid_create(FK.MOUSE_ID, "Flingport Mouse", FK.HID_MOUSE)
        self.assertEqual(c[:8], bytes([12, 0, 3, 0, 0, 0, 0, 15]))
        self.assertEqual(c[8:23], b"Flingport Mouse")
        self.assertEqual(int.from_bytes(c[23:25], "big"), len(FK.HID_MOUSE))
        self.assertEqual(c[25:], FK.HID_MOUSE)
        self.assertEqual(FK.uhid_input(3, FK.mouse_report(FK.LEFT, 300, -5, 1)),
                         bytes([13, 0, 3, 0, 5, 1, 127, 0xFB, 1, 0]))
        self.assertEqual(FK.uhid_destroy(3), bytes([14, 0, 3]))


if __name__ == "__main__":
    unittest.main()
