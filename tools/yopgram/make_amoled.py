# SPDX-License-Identifier: GPL-3.0-or-later
"""Rebuild the bundled AMOLED theme from the pinned upstream Night palette."""
from pathlib import Path
import re
import struct
import zipfile
import zlib

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "Telegram/Resources"
COLORS = {
    "windowBg": "#000000", "menuBg": "#000000", "titleBg": "#000000",
    "titleBgActive": "#000000", "boxBg": "#000000", "historyBg": "#000000",
    "msgInBg": "#101010", "msgInBgSelected": "#202020", "msgOutBg": "#151f1e",
    "msgOutBgSelected": "#253b30", "historyComposeAreaBg": "#000000",
    "emojiPanBg": "#000000", "sideBarBg": "#000000",
}


def chunk(kind, content):
    return (struct.pack(">I", len(content)) + kind + content
            + struct.pack(">I", zlib.crc32(kind + content)))


with zipfile.ZipFile(RES / "night.tdesktop-theme") as archive:
    palette = archive.read("colors.tdesktop-theme").decode("utf-8")
for key, color in COLORS.items():
    palette = re.sub(rf"(?m)^{key}:[^;]+;", f"{key}: {color};", palette)
black_png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 6, 0, 0, 0))
             + chunk(b"IDAT", zlib.compress(b"\x00\x00\x00\x00\xff")) + chunk(b"IEND", b""))
with zipfile.ZipFile(RES / "yopgram-amoled.tdesktop-theme", "w", zipfile.ZIP_DEFLATED) as archive:
    for name, content in (("colors.tdesktop-theme", palette.encode("utf-8")), ("background.png", black_png)):
        entry = zipfile.ZipInfo(name, (2026, 12, 7, 0, 0, 0))
        entry.compress_type = zipfile.ZIP_DEFLATED
        archive.writestr(entry, content)
print("AMOLED theme regenerated.")