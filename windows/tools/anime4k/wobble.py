"""How jittery slanted lines come out: lines of known place and width, damaged like a page, upscaled, and measured on screen.

edge   how far each edge strays from straight, in thousandths of a page pixel (the jitter)
beads  how much the line's thickness swings along the way, in percent
soft   how wide an edge is from dark to light, in upscaled pixels (lower is sharper)
"""
import numpy as np
import torch
from PIL import Image

from page import HARD, SS, damage

SIZE, ANGLES, WIDTHS = 80, (2.5, 5, 8, 12, 17, 24, 32, 40), (0.9, 1.4, 2.2, 3.2)


def line(angle, width, shift, size=SIZE):
    """A black line on white, SS times the page's size, as hard pixels."""
    n = size * SS
    a = np.deg2rad(angle)
    nx, ny = -np.sin(a), np.cos(a)
    c = (np.arange(n) + 0.5) / SS - size / 2
    d = c[None, :] * nx + c[:, None] * ny - shift
    return Image.fromarray(np.where(np.abs(d) < width / 2, 0, 255).astype(np.uint8), "L")


def chart(kind):
    """The lines as pages, and where each is."""
    rng = np.random.default_rng(5)
    pages, where = [], []
    for i, a in enumerate(ANGLES):
        for j, w in enumerate(WIDTHS):
            # near-flat and near-upright lines, rising and falling
            angle = [a, 90 - a, -a, 90 + a][(i + j) % 4]
            shift = rng.uniform(-0.5, 0.5)
            pages.append(np.asarray(damage(rng, line(angle, w, shift), SIZE, HARD[kind])[0]))
            where.append((angle, w, shift))
    x = torch.from_numpy(np.stack(pages)).float()[:, None].repeat(1, 3, 1, 1) / 255
    return x, where


def measure(out, where, scale=2):
    """edge, beads and soft of upscaled lines, seen through the reader's enlarging (Catmull-Rom)."""
    zoom, res = 4, []
    for im, (angle, w, shift) in zip(out.mean(1).clamp(0, 1).cpu().numpy(), where):
        big = Image.fromarray(im.astype(np.float32), "F").resize((im.shape[1] * zoom, im.shape[0] * zoom), Image.BICUBIC)
        big, k = 1 - np.clip(np.asarray(big), 0, 1), scale * zoom
        a = np.deg2rad(angle)
        t, v = np.array([np.cos(a), np.sin(a)]), np.array([-np.sin(a), np.cos(a)])
        s, n = np.arange(-24, 24, 0.125), np.arange(-(w / 2 + 2.5), w / 2 + 2.5, 0.05)
        p = SIZE / 2 + s[:, None, None] * t + (n[None, :, None] + shift) * v
        px, py = p[..., 0] * k - 0.5, p[..., 1] * k - 0.5
        x0, y0 = np.floor(px).astype(int), np.floor(py).astype(int)
        fx, fy = px - x0, py - y0
        d = (big[y0, x0] * (1 - fx) + big[y0, x0 + 1] * fx) * (1 - fy) + (big[y0 + 1, x0] * (1 - fx) + big[y0 + 1, x0 + 1] * fx) * fy
        mid = np.abs(n).argmin()
        half = 0.5 * np.median(d[:, mid])
        edges = []
        for side in (slice(mid, None), slice(mid, None, -1)):
            q, m = d[:, side], np.abs(n[side])
            hit = np.argmax(q < half, axis=1)
            hit = np.maximum(hit, 1)
            r = np.arange(len(q))
            u, l = q[r, hit - 1], q[r, hit]
            edges.append(m[hit - 1] + (u - half) / np.maximum(u - l, 1e-6) * 0.05)
        thick = edges[0] + edges[1]
        prof = np.median(d[:, mid:], axis=0) / max(np.median(d[:, mid]), 1e-6)
        soft = (np.argmax(prof < 0.1) - np.argmax(prof < 0.9)) * 0.05 * scale
        res.append(((edges[0].std() + edges[1].std()) / 2 * 1000, thick.std() / thick.mean() * 100, soft))
    return np.array(res)


def table(models, kinds=tuple(HARD)):
    for kind in kinds:
        x, where = chart(kind)
        print(f"{kind}: lines at {len(ANGLES)} angles, {len(WIDTHS)} widths")
        for name, f in models.items():
            r = measure(f(x), where)
            print(f"  {name:28s} edge {r[:, 0].mean():5.0f}   beads {r[:, 1].mean():5.1f} %   soft {r[:, 2].mean():.2f}")
