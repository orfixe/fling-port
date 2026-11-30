# SPDX-License-Identifier: MIT
"""The browser extension's popup on demo data, light or dark, through headless Chrome / Edge.

    python docs/screenshots/shoot_popup.py light out.png
    python docs/screenshots/shoot_popup.py dark out.png

The popup runs as a plain page with popup_demo.js in place of the browser's API; a throwaway
profile, nothing is contacted. Saved at 2x, cut to the popup's height."""
import json
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(os.path.dirname(os.path.dirname(HERE)), "extension", "src")
BROWSERS = [r"C:\Program Files\Google\Chrome\Application\chrome.exe",
            r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
            "/usr/bin/google-chrome", "/usr/bin/chromium"]


def shoot(scheme: str, out: str):
    with tempfile.TemporaryDirectory(prefix="fling-popup-") as tmp:
        page = os.path.join(tmp, "src")
        shutil.copytree(SRC, page)
        shutil.copy(os.path.join(HERE, "popup_demo.js"), page)
        with open(os.path.join(SRC, "_locales", "en", "messages.json"), encoding="utf-8") as f:
            msgs = json.load(f)
        with open(os.path.join(page, "popup.html"), encoding="utf-8") as f:
            html = f.read()
        html = html.replace('<script src="popup.js"></script>',
                            f"<script>window.DEMO_MESSAGES={json.dumps(msgs)};</script>"
                            '<script src="popup_demo.js"></script><script src="popup.js"></script>')
        with open(os.path.join(page, "demo.html"), "w", encoding="utf-8") as f:
            f.write(html)
        exe = next(b for b in BROWSERS if os.path.isfile(b))
        raw = os.path.join(tmp, "raw.png")
        subprocess.run([exe, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--no-first-run",
                        f"--user-data-dir={os.path.join(tmp, 'profile')}", "--allow-file-access-from-files",
                        "--force-device-scale-factor=2", "--window-size=320,1000", "--virtual-time-budget=3000",
                        f"--blink-settings=preferredColorScheme={0 if scheme == 'dark' else 1}",
                        f"--screenshot={raw}", "file:///" + os.path.join(page, "demo.html").replace("\\", "/")],
                       check=True, capture_output=True, timeout=60)
        from PyQt6.QtGui import QImage
        img = QImage(raw)
        bg = img.pixel(4, img.height() - 4)
        y = img.height() - 1
        while y > 0 and all(img.pixel(x, y) == bg for x in range(0, img.width(), 3)):
            y -= 1
        img.copy(0, 0, img.width(), min(img.height(), y + 24)).save(out)


if __name__ == "__main__":
    shoot(sys.argv[1], sys.argv[2])
