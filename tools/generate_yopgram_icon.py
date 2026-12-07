#!/usr/bin/env python3
"""Render the original Yopgram dark launcher mark into legacy Android mipmaps."""

from pathlib import Path
import math
import struct
import zlib


ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "TMessagesProj/src/main/res"
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
SUPERSAMPLE = 4


def png_chunk(kind: bytes, data: bytes) -> bytes:
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)


def save_png(path: Path, size: int, pixels: bytearray) -> None:
    rows = b"".join(b"\0" + pixels[y * size * 4:(y + 1) * size * 4] for y in range(size))
    header = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + png_chunk(b"IHDR", header) + png_chunk(b"IDAT", zlib.compress(rows, 9)) + png_chunk(b"IEND", b""))


def distance_to_segment(x: float, y: float, x1: float, y1: float, x2: float, y2: float) -> float:
    dx, dy = x2 - x1, y2 - y1
    t = max(0.0, min(1.0, ((x - x1) * dx + (y - y1) * dy) / (dx * dx + dy * dy)))
    return math.hypot(x - (x1 + t * dx), y - (y1 + t * dy))


def mix(a: int, b: int, t: float) -> int:
    return round(a + (b - a) * max(0.0, min(1.0, t)))


def render(size: int, circular: bool) -> bytearray:
    hi = size * SUPERSAMPLE
    raw = bytearray(hi * hi * 4)
    arms = ((0.32, 0.35, 0.5, 0.52), (0.68, 0.35, 0.5, 0.52), (0.5, 0.52, 0.5, 0.69))
    for py in range(hi):
        y = (py + 0.5) / hi
        for px in range(hi):
            x = (px + 0.5) / hi
            dx, dy = x - 0.5, y - 0.5
            radius = math.hypot(dx, dy)
            i = (py * hi + px) * 4
            if radius > (0.475 if circular else 0.5):
                continue
            t = max(0.0, min(1.0, (x + y - 0.15) / 1.7))
            r = mix(17, 36, t)
            g = mix(24, 23, t)
            b = mix(39, 63, t)
            if abs(radius - 0.37) < 0.012:
                r, g, b = 67, 103, 168
            if any(distance_to_segment(x, y, *line) < 0.043 for line in arms):
                r, g, b = 98, 217, 255
            if math.hypot(x - 0.68, y - 0.69) < 0.052:
                r, g, b = 138, 123, 255
            alpha = 255 if not circular or radius <= 0.45 else round(255 * max(0.0, (0.475 - radius) / 0.025))
            raw[i:i + 4] = bytes((r, g, b, alpha))

    # Box-filter the supersampled image for clean edges without third-party packages.
    result = bytearray(size * size * 4)
    samples = SUPERSAMPLE * SUPERSAMPLE
    for y in range(size):
        for x in range(size):
            sums = [0, 0, 0, 0]
            for sy in range(SUPERSAMPLE):
                for sx in range(SUPERSAMPLE):
                    source = (((y * SUPERSAMPLE + sy) * hi) + x * SUPERSAMPLE + sx) * 4
                    for channel in range(4):
                        sums[channel] += raw[source + channel]
            target = (y * size + x) * 4
            result[target:target + 4] = bytes(round(value / samples) for value in sums)
    return result


def main() -> None:
    for density, size in DENSITIES.items():
        directory = RES / f"mipmap-{density}"
        icon = render(size, circular=True)
        save_png(directory / "ic_launcher.png", size, icon)
        save_png(directory / "ic_launcher_round.png", size, icon)


if __name__ == "__main__":
    main()
