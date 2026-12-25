"""Draws synthetic camera frames. No real vehicle, plate or place appears in them."""
from __future__ import annotations

import random
import time
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

COLORS = {"WHITE": (226, 229, 230), "BLACK": (38, 41, 46), "SILVER": (165, 172, 178), "GREY": (102, 109, 116), "RED": (170, 44, 40),
          "BLUE": (42, 84, 148), "GREEN": (46, 108, 78), "YELLOW": (214, 170, 48), "BROWN": (112, 82, 60), "UNKNOWN": (130, 136, 140)}
# Roof and body outlines on a 200 x 90 grid, wheels at y = 78.
SHAPES = {
    "SEDAN": ([(8, 52), (40, 46), (66, 22), (126, 20), (156, 44), (190, 50), (193, 74), (8, 74)], [(58, 44), (72, 27), (94, 26), (94, 44)], [(100, 44), (100, 26), (123, 26), (143, 44)], (46, 154)),
    "HATCHBACK": ([(16, 52), (46, 46), (72, 20), (150, 18), (172, 44), (180, 52), (180, 74), (16, 74)], [(62, 44), (78, 26), (104, 25), (104, 44)], [(110, 44), (110, 25), (145, 25), (158, 44)], (50, 148)),
    "SUV": ([(10, 48), (44, 42), (64, 12), (168, 10), (184, 42), (190, 50), (190, 74), (10, 74)], [(58, 40), (72, 18), (104, 17), (104, 40)], [(110, 40), (110, 17), (160, 17), (172, 40)], (46, 154)),
    "PICKUP": ([(8, 48), (42, 42), (62, 14), (108, 13), (116, 40), (192, 40), (192, 72), (8, 72)], [(56, 40), (70, 20), (82, 20), (82, 40)], [(88, 40), (88, 20), (103, 20), (109, 40)], (44, 158)),
    "VAN": ([(10, 46), (34, 14), (184, 10), (190, 20), (190, 74), (10, 74)], [(26, 40), (42, 20), (72, 19), (72, 40)], [(80, 40), (80, 19), (176, 17), (176, 40)], (42, 156)),
}
W, H, S = 960, 600, 3.6


def _font(size: int):
    try:
        return ImageFont.load_default(size)
    except TypeError:  # older Pillow
        return ImageFont.load_default()


def draw_frame(path: Path, *, color: str, body: str, plate: str, camera: str, seen_ms: int, tight: bool, seed: int) -> None:
    rng = random.Random(seed)
    image = Image.new("RGB", (W, H), (33, 41, 47))
    d = ImageDraw.Draw(image)
    for y in range(0, 330):
        k = y / 330
        d.line([(0, y), (W, y)], fill=(int(24 + 26 * k), int(33 + 28 * k), int(42 + 28 * k)))
    for x in range(-40, W, 130):
        h = rng.randint(60, 190)
        d.rectangle([x, 330 - h, x + rng.randint(80, 120), 330], fill=(28, 36, 43))
        for _ in range(4):
            wx, wy = x + rng.randint(8, 70), 330 - rng.randint(18, max(h - 8, 20))
            d.rectangle([wx, wy, wx + 8, wy + 11], fill=(168, 142, 88))
    d.rectangle([0, 330, W, H], fill=(52, 58, 62))
    d.rectangle([0, 330, W, 342], fill=(82, 88, 90))
    for x in range(-60, W, 190):
        d.polygon([(x, 548), (x + 96, 548), (x + 84, 562), (x - 12, 562)], fill=(186, 186, 174))

    outline, glass_a, glass_b, wheels = SHAPES.get(body, SHAPES["SEDAN"])
    ox, oy = (W - 200 * S) / 2 + rng.randint(-26, 26), 210
    to = lambda pts: [(ox + x * S, oy + y * S) for x, y in pts]
    shadow = Image.new("L", (W, H), 0)
    ImageDraw.Draw(shadow).ellipse([ox + 10, oy + 74 * S, ox + 198 * S, oy + 92 * S], fill=170)
    image.paste((18, 21, 24), mask=shadow.filter(ImageFilter.GaussianBlur(14)))
    paint = COLORS.get(color, COLORS["UNKNOWN"])
    d.polygon(to(outline), fill=paint)
    lower = tuple(int(v * 0.72) for v in paint)
    d.polygon(to([(9, 62), (192, 62), (192, 74), (9, 74)]), fill=lower)
    d.polygon(to(glass_a), fill=(30, 44, 54))
    d.polygon(to(glass_b), fill=(30, 44, 54))
    d.line(to([(97, 46), (97, 72)]), fill=lower, width=4)
    for wx in wheels:
        cx, cy = ox + wx * S, oy + 75 * S
        d.ellipse([cx - 48, cy - 48, cx + 48, cy + 48], fill=(20, 22, 24))
        d.ellipse([cx - 27, cy - 27, cx + 27, cy + 27], fill=(142, 148, 152))
        d.ellipse([cx - 9, cy - 9, cx + 9, cy + 9], fill=(60, 64, 68))
    d.ellipse([ox + 12 * S, oy + 52 * S, ox + 22 * S, oy + 58 * S], fill=(250, 226, 160))
    d.rectangle([ox + 184 * S, oy + 52 * S, ox + 190 * S, oy + 58 * S], fill=(196, 52, 40))
    if plate:
        px, py = ox + 78 * S, oy + 60 * S
        d.rounded_rectangle([px, py, px + 150, py + 40], 5, fill=(240, 236, 220), outline=(30, 32, 34), width=2)
        d.text((px + 75, py + 20), plate, fill=(24, 26, 28), font=_font(26), anchor="mm")
    if tight:
        image = image.crop((int(ox) - 20, int(oy) - 10, int(ox + 205 * S), int(oy + 96 * S))).resize((W, H), Image.LANCZOS)
        d = ImageDraw.Draw(image)
    else:
        d.rectangle([ox - 12, oy + 20, ox + 200 * S, oy + 92 * S], outline=(255, 178, 56), width=4)
    noise = Image.effect_noise((W, H), 26).convert("L")
    image = Image.blend(image, Image.merge("RGB", (noise, noise, noise)), 0.07)
    d = ImageDraw.Draw(image)
    stamp = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(seen_ms / 1000))
    d.rectangle([0, 0, W, 34], fill=(12, 16, 19))
    d.text((14, 17), f"{camera}   {stamp}", fill=(232, 236, 236), font=_font(20), anchor="lm")
    d.text((W - 14, 17), "SYNTHETIC", fill=(255, 178, 56), font=_font(20), anchor="rm")
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, quality=84)
