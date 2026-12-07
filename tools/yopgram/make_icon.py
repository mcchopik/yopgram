# SPDX-License-Identifier: GPL-3.0-or-later
"""Wrap the original Android launcher PNGs in a Windows ICO container.

No resampling or visual changes: all density variants retain their original bytes.
"""
from pathlib import Path
import struct

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "Telegram/Resources/yopgram/branding"
images = []
for path in sorted(SOURCE.glob("white-*.png")):
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"Not a PNG: {path}")
    width, height = struct.unpack(">II", data[16:24])
    if not (0 < width <= 256 and 0 < height <= 256):
        raise ValueError(f"Unsupported icon dimensions: {path}")
    images.append((width, height, data))
if not images:
    raise ValueError("No launcher PNGs found")
images.sort(key=lambda image: image[0])
offset = 6 + 16 * len(images)
header = bytearray(struct.pack("<HHH", 0, 1, len(images)))
for width, height, data in images:
    header.extend(struct.pack("<BBBBHHII", width % 256, height % 256,
                              0, 0, 1, 32, len(data), offset))
    offset += len(data)
(ROOT / "Telegram/Resources/art/icon256.ico").write_bytes(
    header + b"".join(image[2] for image in images))
print("Windows icon rebuilt from current Android white launcher PNGs.")
