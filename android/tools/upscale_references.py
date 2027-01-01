"""Draws a test page and upscales it without any of the app's code, for UpscaleOutputTest.

The page has what upscalers get wrong: thin lines, a screentone, lettering-like strokes, a gradient,
flat colour, and it is larger than one tile of either model, so tile seams would show.

- animevideov3: the original ONNX model on the whole page at once, averaged down from 4x.
- Anime4K: its passes computed with NumPy from the Windows shaders' weights.

Usage (Python 3.10+, `pip install numpy pillow onnxruntime`):
    python upscale_references.py <animevideov3.onnx> <folder with pass0.hlsl …> <output folder>

The output goes to app/src/androidTest/assets/upscale/ and is committed: the whole page at 2x, and
at 3x and 4x only the part of it in SEAM, which crosses a tile border of animevideov3, to stay small.
"""

import os
import re
import sys

import numpy as np
from PIL import Image

W, H = 560, 280

# Left, top, right, bottom in page pixels. UpscaleOutputTest has the same numbers.
SEAM = (190, 190, 290, 280)


def draw():
    y, x = np.mgrid[0:H, 0:W].astype(np.float64)
    page = np.full((H, W, 3), 238.0)
    page[(x + y) % 61 < 2] = 25
    for cx, cy, step in ((120, 120, 34), (430, 150, 26)):
        r = np.hypot(x - cx, y - cy)
        page[(r < 110) & (r % step < 2)] = 15
    tone = (x > 235) & (x < 330) & (y > 20) & (y < 130)
    page[tone & (np.hypot(x % 6 - 3, y % 6 - 3) < 1.7)] = 60
    strokes = (y > 150) & (y < 185) & (x > 200) & (x < 350)
    page[strokes & ((x % 12 < 2) | ((y - 150) % 11 < 1.5))] = 10
    band = y > 225
    page[band] = np.stack([255 * x / W, 90 + 80 * y / H, 255 - 255 * x / W], -1)[band]
    page[(y > 225) & (x > 250) & (x < 262)] = (200, 30, 30)
    return page.round().astype(np.uint8)


def averaged(image, size):
    """Area average of an integer-ratio-or-not enlargement down to size (height, width)."""
    def mix(n, m):
        out = np.zeros((m, n))
        step = n / m
        for t in range(m):
            for s in range(int(t * step), min(n, int(np.ceil((t + 1) * step)))):
                out[t, s] = max(0.0, min((t + 1) * step, s + 1) - max(t * step, s)) / step
        return out

    return np.einsum("yr,rsc,xs->yxc", mix(image.shape[0], size[0]), image, mix(image.shape[1], size[1]), optimize=True)


def anime_video(onnx_path, page):
    import onnxruntime as ort

    session = ort.InferenceSession(onnx_path, providers=["CPUExecutionProvider"])
    x = (page.astype(np.float32) / 255).transpose(2, 0, 1)[None]
    return session.run(None, {"input": x})[0][0].transpose(1, 2, 0)


DEFINE = re.compile(r"^#define (go?_\d+)(?:\(x_off, y_off\))? \((max\()?(-)?at\((\w+), ")
SUM = re.compile(r"mul\((go?_\d+)(?:\(([-\d.]+), ([-\d.]+)\))?, float4x4\((.*)\)\);")
BIAS = re.compile(r"^    result \+= float4\((.*)\);$")


def numbers(text):
    return np.array([float(v) for v in text.split(",")])


def anime4k_twice(folder, page, restore):
    """One 2x run on 8-bit RGB, 8-bit RGB out. Without Restore, Upscale reads the page itself."""
    h, w = page.shape[:2]
    rgba = np.concatenate([page / 255.0, np.ones((h, w, 1))], -1)
    textures = {"MAIN": rgba, "RESTORED": rgba}
    with open(os.path.join(folder, "passes.txt"), encoding="utf-8") as f:
        passes = [line.split() for line in f if line.strip()]
    if not restore:
        passes = passes[[p[1] for p in passes].index("RESTORED") + 1:]
    for name, save, *_ in passes[:-1]:
        inputs, result = {}, np.zeros((h, w, 4))
        with open(os.path.join(folder, name), encoding="utf-8") as f:
            for line in f.read().splitlines():
                if m := DEFINE.match(line):
                    inputs[m.group(1)] = (m.group(4), -1 if m.group(3) else 1, bool(m.group(2)))
                elif m := SUM.search(line):
                    texture, sign, relu = inputs[m.group(1)]
                    dx, dy = (int(float(m.group(i))) if m.group(i) else 0 for i in (2, 3))
                    rows = np.clip(np.arange(h) + dy, 0, h - 1)
                    cols = np.clip(np.arange(w) + dx, 0, w - 1)
                    v = sign * textures[texture][rows][:, cols]
                    result += (np.maximum(v, 0) if relu else v) @ numbers(m.group(4)).reshape(4, 4)
                elif m := BIAS.match(line):
                    result += numbers(m.group(1))
        if save == "RESTORED":
            result = np.clip(np.concatenate([result[..., :3] + rgba[..., :3], np.ones((h, w, 1))], -1), 0, 1)
        textures[save] = result
    last = textures[passes[-1][3]]
    detail = last.reshape(h, w, 2, 2).transpose(0, 2, 1, 3).reshape(2 * h, 2 * w)

    def bilinear(n):
        s = (np.arange(2 * n) + 0.5) * 0.5 - 0.5
        b = np.floor(s).astype(int)
        return np.clip(b, 0, n - 1), np.clip(b + 1, 0, n - 1), s - b

    y0, y1, fy = bilinear(h)
    x0, x1, fx = bilinear(w)
    fx, fy = fx[None, :, None], fy[:, None, None]
    m = textures["RESTORED"][..., :3]
    smooth = (m[y0][:, x0] * (1 - fx) + m[y0][:, x1] * fx) * (1 - fy) + (m[y1][:, x0] * (1 - fx) + m[y1][:, x1] * fx) * fy
    return to_bytes(smooth + detail[..., None])


def to_bytes(unit):
    return np.clip(np.floor(unit * 255 + 0.5), 0, 255).astype(np.uint8)


def main():
    onnx_path, shaders, out_dir = sys.argv[1:4]
    os.makedirs(out_dir, exist_ok=True)

    def save(name, image):
        Image.fromarray(image).save(os.path.join(out_dir, name), lossless=True, quality=100, method=6)

    def seam(image, scale):
        left, top, right, bottom = (v * scale for v in SEAM)
        return image[top:bottom, left:right]

    page = draw()
    save("page.webp", page)
    four = anime_video(onnx_path, page)
    save("animevideov3_x2.webp", to_bytes(averaged(four, (H * 2, W * 2))))
    for scale in (3, 4):
        save(f"animevideov3_x{scale}.webp", seam(to_bytes(averaged(four, (H * scale, W * scale))), scale))
    twice = anime4k_twice(shaders, page, restore=True)
    save("anime4k_x2.webp", twice)
    four = anime4k_twice(shaders, twice, restore=False)
    save("anime4k_x3.webp", seam(to_bytes(averaged(four / 255.0, (H * 3, W * 3))), 3))
    save("anime4k_x4.webp", seam(four, 4))


if __name__ == "__main__":
    main()
