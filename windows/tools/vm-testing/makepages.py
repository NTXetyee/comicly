"""Writes detailed pages the size of a real chapter (1450 x 2062, JPEG) for stripscroll.ps1 -Pages.
Usage: python makepages.py <folder> [count]"""
import sys, os
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

out, count = sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 12
os.makedirs(out, exist_ok=True)
W = 1450
for n in range(count):
    rng = np.random.default_rng(n)
    H = [2062, 2062, 1990, 2130][n % 4]
    im = Image.new("L", (W, H), 245)
    d = ImageDraw.Draw(im)
    for p in range(5):
        y0, y1 = p * H // 5 + 12, (p + 1) * H // 5 - 12
        d.rectangle([30, y0, W - 30, y1], fill=int(rng.integers(120, 240)), outline=0, width=5)
        for _ in range(220):  # hatching and shapes
            x, y = rng.integers(40, W - 40), rng.integers(y0, y1)
            dx, dy = rng.integers(-160, 160, 2)
            d.line([x, y, x + dx, min(max(y + dy, y0), y1)], fill=int(rng.integers(0, 90)), width=int(rng.integers(1, 5)))
    a = np.asarray(im.filter(ImageFilter.GaussianBlur(0.6))).astype(np.float32)
    yy, xx = np.mgrid[0:H, 0:W]
    a -= 45 * (((xx + yy) % 6 < 3) & ((xx - yy) % 6 < 3)) * (a > 100)  # screentone
    a += rng.normal(0, 5, a.shape)
    rgb = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)).convert("RGB")
    ImageDraw.Draw(rgb).rectangle([40, 40, 260, 110], fill=(159, 193, 49))
    ImageDraw.Draw(rgb).text((60, 60), f"PAGE {n + 1}", fill=(0, 0, 0), font_size=40)
    rgb.save(os.path.join(out, f"{n + 1:04}.jpg"), quality=90)
