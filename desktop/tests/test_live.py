# SPDX-License-Identifier: MIT
"""fling_live: the codec probe, the codec choice and the scrcpy flags.
Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_live as LV  # noqa: E402


def entry(name, soft, hw, vendor=0):
    return (f'  Encoder "{name}" supports\n    aliases: []\n    attributes: 0x0: [\n      encoder: 1,\n'
            f"      vendor: {vendor},\n      software-only: {soft},\n      hw-accelerated: {hw} ]\n"
            f'    owner: "x"\n')


DECODERS = ("Decoder infos by media types:\n=============================\n\n"
            "Media type 'video/avc':\n" + entry("c2.amlogic.avc.decoder", 0, 1, 1).replace("Encoder", "Decoder"))

# a 4K Android TV box: H.264 only in software (+ its OMX alias that claims software-only 0),
# H.265 in hardware
BOX = (DECODERS + "\nEncoder infos by media types:\n=============================\n\n"
       "Media type 'audio/opus':\n" + entry("c2.android.opus.encoder", 1, 0) +
       "\nMedia type 'video/avc':\n" + entry("c2.android.avc.encoder", 1, 0) +
       entry("OMX.google.h264.encoder", 0, 0) +
       "\nMedia type 'video/hevc':\n" + entry("c2.amlogic.hevc.encoder", 0, 1, 1) +
       "\nMedia type 'video/x-vnd.on2.vp8':\n" + entry("c2.android.vp8.encoder", 1, 0))

# a TV with a hardware H.264 encoder listed after the software one
HW264 = ("Encoder infos by media types:\n\nMedia type 'video/avc':\n" + entry("c2.android.avc.encoder", 1, 0) +
         entry("c2.mtk.avc.encoder", 0, 1, 1) + "\nMedia type 'video/hevc':\n" + entry("c2.mtk.hevc.encoder", 0, 1, 1))


class Parse(unittest.TestCase):
    def test_box(self):
        self.assertEqual(LV.parse_encoders(BOX), {"h264": False, "h265": True})

    def test_hw_h264(self):
        self.assertEqual(LV.parse_encoders(HW264), {"h264": True, "h265": True})

    def test_decoders_are_not_encoders(self):
        self.assertEqual(LV.parse_encoders(DECODERS), {})

    def test_nothing(self):
        self.assertEqual(LV.parse_encoders(""), {})
        self.assertEqual(LV.parse_encoders(None), {})

    def test_old_android_without_flags(self):
        # no attributes block: the name decides
        t = 'Encoder infos by media types:\nMedia type \'video/avc\':\n  Encoder "OMX.qcom.video.encoder.avc" supports\n'
        self.assertEqual(LV.parse_encoders(t), {"h264": True})
        t = 'Encoder infos by media types:\nMedia type \'video/avc\':\n  Encoder "OMX.google.h264.encoder" supports\n'
        self.assertEqual(LV.parse_encoders(t), {"h264": False})


class Choose(unittest.TestCase):
    def test_choice(self):
        self.assertEqual(LV.choose({"h264": True, "h265": True}), ("h264", True))
        self.assertEqual(LV.choose({"h264": False, "h265": True}), ("h265", True))
        self.assertEqual(LV.choose({"h264": False}), ("h264", False))
        self.assertEqual(LV.choose({}), ("h264", None))
        self.assertEqual(LV.choose(None), ("h264", None))


class Flags(unittest.TestCase):
    def test_auto_hw(self):
        self.assertEqual(LV.video_flags("auto", "h265", True),
                         ["--max-size=1280", "--max-fps=60", "--video-bit-rate=6M", "--video-buffer=0",
                          "--video-codec=h265"])

    def test_h264_has_no_codec_flag(self):
        self.assertNotIn("--video-codec=h264", LV.video_flags("auto", "h264", True))

    def test_software_encoder_is_kept_small(self):
        self.assertIn("--max-size=800", LV.video_flags("auto", "h264", False))
        self.assertIn("--max-size=800", LV.video_flags("smooth", "h264", False))
        self.assertIn("--max-size=1920", LV.video_flags("clear", "h264", False))   # asked for sharpness
        self.assertIn("--max-size=1280", LV.video_flags("auto", "h264", None))     # unknown: as before

    def test_unknown_quality(self):
        self.assertEqual(LV.video_flags("nope"), LV.video_flags("auto"))


class Failed(unittest.TestCase):
    def test_encoder_failed(self):
        self.assertTrue(LV.encoder_failed("[server] ERROR: Capture/encoding error: "
                                          "android.media.MediaCodec$CodecException:"))
        self.assertFalse(LV.encoder_failed("ERROR: Could not connect to the device"))
        self.assertFalse(LV.encoder_failed(None))


if __name__ == "__main__":
    unittest.main()
