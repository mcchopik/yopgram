#!/usr/bin/env python3
"""Build both launcher choices from the supplied artwork (requires Pillow)."""

import argparse
from pathlib import Path

from PIL import Image, ImageDraw, ImageOps

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "TMessagesProj/src/main/res"
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--white", type=Path, default=RES / "drawable-nodpi/yopgram_launcher_white.png")
    parser.add_argument("--cyan", type=Path, default=RES / "drawable-nodpi/yopgram_launcher_cyan.png")
    args = parser.parse_args()
    for source, name, launchers in (
        (args.white, "white", ("ic_launcher", "ic_launcher_round", "ic_launcher_sa")),
        (args.cyan, "cyan", ("icon_4_launcher", "icon_4_launcher_round", "icon_4_launcher_sa")),
    ):
        with Image.open(source) as original:
            artwork = ImageOps.fit(original.convert("RGB"), (1024, 1024), method=Image.Resampling.LANCZOS)
        destination = RES / "drawable-nodpi" / f"yopgram_launcher_{name}.png"
        destination.parent.mkdir(exist_ok=True)
        artwork.save(destination, optimize=True)
        for density, size in DENSITIES.items():
            icon = artwork.resize((size, size), Image.Resampling.LANCZOS).convert("RGBA")
            mask = Image.new("L", (size * 4, size * 4))
            ImageDraw.Draw(mask).ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
            icon.putalpha(mask.resize((size, size), Image.Resampling.LANCZOS))
            for launcher in launchers:
                icon.save(RES / f"mipmap-{density}" / f"{launcher}.png", optimize=True)


if __name__ == "__main__":
    main()
