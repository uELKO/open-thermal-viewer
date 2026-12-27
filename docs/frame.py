#!/usr/bin/env python3
"""Puts the pictures from ./preview.sh into a neutral phone frame and writes docs/images/.

Needs: pip install pillow cairocffi. Run ./preview.sh Roboto.ttf en first.
"""
import math
from pathlib import Path

import cairocffi as cairo
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs/images"
STATUS, NAV, BEZEL, RIM, BUTTON = 92, 56, 26, 9, 9   # px at the 1080 px wide preview
SCREEN_RADIUS = 96
APP_BG, BODY, METAL, METAL_EDGE = (0x0E, 0x11, 0x14), (0x05, 0x06, 0x07), (0x9A, 0xA3, 0xAC), (0x5D, 0x66, 0x6F)


def rounded(c, x, y, w, h, r):
    c.new_sub_path()
    c.arc(x + w - r, y + r, r, -math.pi / 2, 0)
    c.arc(x + w - r, y + h - r, r, 0, math.pi / 2)
    c.arc(x + r, y + h - r, r, math.pi / 2, math.pi)
    c.arc(x + r, y + r, r, math.pi, 3 * math.pi / 2)
    c.close_path()


def rgb(c, col):
    c.set_source_rgb(*(v / 255 for v in col))


def surface(im):
    data = bytearray(im.convert("RGBA").tobytes("raw", "BGRa"))
    return cairo.ImageSurface.create_for_data(data, cairo.FORMAT_ARGB32, *im.size)


def to_image(s):
    return Image.frombuffer("RGBA", (s.get_width(), s.get_height()), bytes(s.get_data()), "raw", "BGRa", s.get_stride(), 1)


def phone(im):
    """im: portrait app window. Adds the system bar areas, bezel, metal rim, side buttons and camera hole."""
    sw, sh = im.width, im.height + STATUS + NAV
    edge = BEZEL + RIM
    w, h = sw + 2 * edge + 2 * BUTTON, sh + 2 * edge
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, w, h)
    c = cairo.Context(s)
    x = BUTTON
    rgb(c, METAL_EDGE)
    for top, length in ((520, 250), (850, 150)):
        rounded(c, w - 2 * BUTTON, top, 2 * BUTTON, length, 6)
        c.fill()
    rgb(c, METAL)
    rounded(c, x, 0, w - 2 * x, h, SCREEN_RADIUS + edge)
    c.fill()
    rgb(c, BODY)
    rounded(c, x + RIM, RIM, w - 2 * (x + RIM), h - 2 * RIM, SCREEN_RADIUS + BEZEL)
    c.fill()
    c.save()
    rounded(c, x + edge, edge, sw, sh, SCREEN_RADIUS)
    c.clip()
    rgb(c, APP_BG)
    c.paint()
    c.set_source_surface(surface(im), x + edge, edge + STATUS)
    c.paint()
    c.restore()
    rgb(c, (0, 0, 0))
    c.arc(w / 2, edge + STATUS / 2, 21, 0, 2 * math.pi)
    c.fill()
    rgb(c, (0x7A, 0x84, 0x8D))                          # gesture bar
    rounded(c, w / 2 - 170, h - edge - NAV / 2 - 4, 340, 8, 4)
    c.fill()
    return to_image(s)


def bordered(im, r=14, b=2):
    """Thin rounded outline for pictures that are not screenshots."""
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, im.width + 2 * b, im.height + 2 * b)
    c = cairo.Context(s)
    rgb(c, METAL)
    rounded(c, 0, 0, s.get_width(), s.get_height(), r + b)
    c.fill()
    rounded(c, b, b, im.width, im.height, r)
    c.clip()
    c.set_source_surface(surface(im), b, b)
    c.paint()
    return to_image(s)


def fit(im, height):
    return im.resize((round(im.width * height / im.height), height), Image.LANCZOS)


def main():
    ui = lambda name: Image.open(ROOT / f"build/ui_{name}.png").convert("RGB")
    phones = [fit(phone(ui(n)), 1100) for n in ("1_portrait", "6_palettes_portrait", "7_options_portrait")]
    gap = 48
    row = Image.new("RGBA", (sum(p.width for p in phones) + gap * (len(phones) - 1), 1100))
    x = 0
    for p in phones:
        row.paste(p, (x, 0))
        x += p.width + gap
    row.save(OUT / "portrait.png")

    side = phone(ui("3_landscape_manual").rotate(90, expand=True)).rotate(-90, expand=True)
    side.resize((1500, round(side.height * 1500 / side.width)), Image.LANCZOS).save(OUT / "landscape.png")

    bordered(Image.open(ROOT / "docs/example-instrument-original.png").convert("RGB")).save(OUT / "example-instrument.png")


if __name__ == "__main__":
    main()
