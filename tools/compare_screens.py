#!/usr/bin/env python3
"""Build side-by-side comparison sheets: design reference on the left, app screenshot on the right.

Usage (from the repository root):
    uv run --with pillow python tools/compare_screens.py

Reads design/Phone/Pxx-*.png and docs/screens/Pxx-*.png and writes docs/screens/compare/Pxx-*.png. The onboarding screen (P01) is compared even though the
app screen is a native welcome rather than the web install page.
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent

BG = (12, 17, 24)
LABEL = (245, 248, 250)
MINT = (138, 240, 211)
SECONDARY = (180, 193, 205)


def font(size: int) -> ImageFont.ImageFont:
    for candidate in (
        "/System/Library/Fonts/Helvetica.ttc",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        "/usr/share/fonts/TTF/DejaVuSans-Bold.ttf",
    ):
        try:
            return ImageFont.truetype(candidate, size)
        except OSError:
            continue
    return ImageFont.load_default()


def sheet(ref: Path, app: Path, out: Path, scale: float) -> None:
    a = Image.open(ref).convert("RGB")
    b = Image.open(app).convert("RGB")
    w = int(1170 * scale)
    h = int(2532 * scale)
    a = a.resize((w, h), Image.LANCZOS)
    b = b.resize((w, h), Image.LANCZOS)
    gap, head = int(60 * scale), int(150 * scale)
    canvas = Image.new("RGB", (w * 2 + gap * 3, h + head + gap), BG)
    d = ImageDraw.Draw(canvas)
    big, small = font(int(64 * scale)), font(int(44 * scale))
    d.text((gap, int(30 * scale)), ref.stem.split("-")[0], fill=MINT, font=big)
    d.text((gap, int(95 * scale)), f"Reference  ·  design/Phone/{ref.name}", fill=SECONDARY, font=small)
    d.text((gap * 2 + w, int(95 * scale)), f"App  ·  docs/screens/{app.name}", fill=SECONDARY, font=small)
    canvas.paste(a, (gap, head))
    canvas.paste(b, (gap * 2 + w, head))
    out.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(out, optimize=True)


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--design", type=Path, default=ROOT / "design" / "Phone")
    p.add_argument("--screens", type=Path, default=ROOT / "docs" / "screens")
    p.add_argument("--out", type=Path, default=None)
    p.add_argument("--scale", type=float, default=0.5, help="size of each phone relative to 1170x2532")
    p.add_argument("only", nargs="*", help="screen ids to build, e.g. P05 P09")
    args = p.parse_args()
    out = args.out or args.screens / "compare"
    refs = {f.stem.split("-")[0]: f for f in sorted(args.design.glob("P??-*.png"))}
    made = 0
    for app in sorted(args.screens.glob("P??-*.png")):
        sid = app.stem.split("-")[0]
        if args.only and sid not in args.only:
            continue
        ref = refs.get(sid)
        if ref is None:
            print(f"{sid}: no reference, skipped", file=sys.stderr)
            continue
        sheet(ref, app, out / app.name, args.scale)
        made += 1
    print(f"{made} sheet(s) in {out}")
    return 0 if made else 1


if __name__ == "__main__":
    sys.exit(main())
