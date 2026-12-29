"""Draws made-up comic pages to practise on, each with its perfect version at twice (and four times) the size.

Everything is drawn here, so the right answer is known exactly and no one's artwork is involved: slanted and bundled lines,
crates in perspective, hair, balloons with text, panel borders, black areas, screentones, hatching, soft colour.
"""
import glob
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

from page import SS, damage

NAMES = ("comic", "comicbd", "comicz", "arial", "arialbd", "ariali", "times", "timesbd", "georgia", "trebuc", "trebucbd", "verdana", "impact", "calibri",
         "calibrib", "cambriab", "segoepr", "segoeprb", "segoesc", "Inkfree", "Gabriola", "YuGothB", "YuGothM", "msgothic", "malgun", "malgunbd", "simsun", "msyh")
FILES = [f for n in NAMES for f in glob.glob(os.path.join(os.environ.get("WINDIR", "C:/Windows"), "Fonts", n + ".tt*"))]
KANA = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをんアイウエオカキクケコサシスセソタチツテトナニヌネノ人大小中日月火水木金土上下左右山川田口手目耳心気生死私君何今時夢"
EAST = ("YuGoth", "msgothic", "simsun", "msyh")


class Drawing:
    def __init__(self, rng, size):
        self.r, self.size, self.n = rng, size, size * SS
        self.colour = rng.random() < 0.35
        self.dark = not self.colour and rng.random() < 0.12
        self.tint = rng.normal(0, 14, 3) if self.colour else np.zeros(3)
        paper = 255 if rng.random() < 0.72 else rng.uniform(150, 250)
        if self.colour and rng.random() < 0.8:
            k = int(rng.integers(2, 7))
            base = rng.uniform(90, 255, 3)
            self.im = Image.fromarray(np.clip(base + rng.normal(0, 32, (k, k, 3)), 0, 255).astype(np.uint8)).resize((self.n,) * 2, Image.BICUBIC)
        else:
            self.im = Image.new("RGB" if self.colour else "L", (self.n,) * 2, self.paint(paper))
        self.d = ImageDraw.Draw(self.im)

    # numbers and colours
    def u(self, a, b):
        return float(self.r.uniform(a, b))

    def lu(self, a, b):
        return float(np.exp(self.r.uniform(np.log(a), np.log(b))))

    def paint(self, v):
        return tuple(int(c) for c in np.clip(v + self.tint, 0, 255)) if self.colour else int(np.clip(v, 0, 255))

    def ink(self):
        p = self.r.random()
        return self.paint(self.u(0, 22) if p < 0.8 else self.u(30, 150))

    def fill(self):
        if self.colour:
            return tuple(int(c) for c in np.clip(self.u(60, 245) + self.r.normal(0, 38, 3), 0, 255))
        return int(self.r.choice([255, 255, 0, int(self.u(60, 235))]))

    def pen(self):
        return self.lu(0.65, 4.2)

    def slant(self):
        p = self.r.random()
        axis = self.r.integers(0, 4) * np.pi / 2
        if p < 0.5:
            return axis + np.deg2rad(self.lu(1, 24)) * self.r.choice([-1, 1])
        return self.u(0, 2 * np.pi) if p < 0.85 else axis

    def spot(self):
        return self.r.uniform(-0.05, 1.05, 2) * self.n

    def line(self, a, b, w, ink):
        self.d.line([tuple(a), tuple(b)], fill=ink, width=max(1, round(w * SS)))

    def stroke(self, pts, w, ink, taper):
        t = np.gradient(pts, axis=0)
        t /= np.maximum(np.hypot(t[:, 0], t[:, 1]), 1e-6)[:, None]
        s = np.linspace(0, 1, len(pts))
        half = w * SS / 2 * {"both": np.sin(np.pi * s) ** 0.6, "end": (1 - s) ** 0.7, "none": np.ones_like(s)}[taper]
        off = np.stack([-t[:, 1], t[:, 0]], 1) * half[:, None]
        self.d.polygon([tuple(p) for p in np.concatenate([pts + off, (pts - off)[::-1]])], fill=ink)

    def curve(self, p0, a, length, bend, k=28):
        s = np.linspace(0, 1, k)[:, None]
        p1 = p0 + length * 0.5 * np.array([np.cos(a), np.sin(a)])
        p2 = p0 + length * np.array([np.cos(a + bend), np.sin(a + bend)])
        return (1 - s) ** 2 * p0 + 2 * s * (1 - s) * p1 + s ** 2 * p2

    def blob(self, c, radius):
        t = np.linspace(0, 2 * np.pi, 72, endpoint=False)
        rad = np.ones_like(t)
        for k in range(1, 5):
            rad += self.r.normal(0, 0.16 / k) * np.cos(k * t + self.u(0, 6.3))
        return c + (np.maximum(rad, 0.2) * radius)[:, None] * np.stack([np.cos(t) * self.u(0.5, 1), np.sin(t)], 1)

    # things to draw
    def bundle(self):
        a, w, ink = self.slant(), self.pen(), self.ink()
        gap = max(w * 1.7, self.lu(2.5, 34)) * SS
        k, c, fan = int(self.r.integers(1, 15)), self.spot(), self.r.normal(0, 0.02) if self.r.random() < 0.35 else 0
        for i in range(k):
            b = a + fan * (i - k / 2)
            t, v = np.array([np.cos(b), np.sin(b)]), np.array([-np.sin(b), np.cos(b)])
            m = c + v * gap * (i - k / 2 + self.r.normal(0, 0.05))
            self.line(m - t * self.lu(12, 260) * SS, m + t * self.lu(12, 260) * SS, w * self.u(0.85, 1.15), ink)

    def crate(self):
        c, w, ink = self.spot(), self.pen(), self.ink()
        a, b = np.deg2rad(self.u(2, 45)), np.deg2rad(self.u(135, 178))
        e = [np.array([np.cos(a), np.sin(a)]) * self.lu(15, 130) * SS, np.array([np.cos(b), np.sin(b)]) * self.lu(15, 130) * SS,
             np.array([self.r.normal(0, 0.03), 1]) * self.lu(12, 110) * SS]
        for face in ((np.zeros(2), e[0], e[0] + e[1], e[1]), (e[0], e[0] + e[2], e[0] + e[1] + e[2], e[0] + e[1]), (e[1], e[1] + e[2], e[0] + e[1] + e[2], e[0] + e[1])):
            f = [tuple(c + p) for p in face]
            if self.r.random() < 0.8:
                self.d.polygon(f, fill=self.paint(255) if self.r.random() < 0.7 else self.fill())
            for p, q in zip(f, f[1:] + f[:1]):
                self.line(p, q, w, ink)

    def hair(self):
        c, a, ink = self.spot(), self.u(0, 6.3), self.ink()
        bend, length, taper = self.u(-1.3, 1.3), self.lu(30, 220) * SS, str(self.r.choice(["both", "end", "none"]))
        for _ in range(int(self.r.integers(4, 38))):
            self.stroke(self.curve(c + self.r.normal(0, 16 * SS, 2), a + self.r.normal(0, 0.1), length * self.u(0.6, 1.2), bend + self.r.normal(0, 0.15)), self.lu(0.6, 3), ink, taper)

    def speed(self):
        c, ink, far = self.spot(), self.ink(), self.n * 1.5
        near = self.u(20, 90) * SS
        for a in self.r.uniform(0, 2 * np.pi, int(self.r.integers(20, 130))):
            t = np.array([np.cos(a), np.sin(a)])
            self.stroke(np.linspace(c + t * far, c + t * near * self.u(0.7, 1.5), 3), self.lu(0.8, 7), ink, "end")

    def shape(self):
        p = [tuple(q) for q in self.blob(self.spot(), self.lu(10, 110) * SS)]
        self.d.polygon(p, fill=self.fill())
        if self.r.random() < 0.85:
            self.d.line(p + p[:2], fill=self.ink(), width=max(1, round(self.pen() * SS)), joint="curve")

    def mask(self):
        m = Image.new("L", (self.n,) * 2, 0)
        ImageDraw.Draw(m).polygon([tuple(q) for q in self.blob(self.spot(), self.lu(35, 170) * SS)], fill=255)
        return m

    def tone(self):
        pitch, phi = self.lu(2.2, 8) * SS, np.deg2rad(45 if self.r.random() < 0.7 else self.u(0, 90))
        x = np.arange(self.n, dtype=np.float32) * 2 * np.pi / pitch
        co, si = np.cos(phi), np.sin(phi)
        wave = lambda p, q: np.outer(np.cos(q * x), np.cos(p * x)) - np.outer(np.sin(q * x), np.sin(p * x))
        dots = wave(co, si) + (wave(-si, co) if self.r.random() < 0.85 else 0)
        level = self.u(-1.1, 1.1)
        if self.r.random() < 0.4:
            level = level + np.linspace(-1, 1, self.n, dtype=np.float32).reshape((-1, 1) if self.r.random() < 0.5 else (1, -1)) * self.u(0.2, 1)
        on = Image.fromarray(((dots > level) * np.uint8(255)))
        if self.r.random() < 0.75:
            on = Image.composite(on, Image.new("L", on.size, 0), self.mask())
        self.im.paste(self.ink(), mask=on)

    def hatch(self):
        a, w, gap, ink = self.slant(), self.lu(0.5, 1.4), self.lu(2.2, 8) * SS, self.ink()
        layer = Image.new("L", (self.n,) * 2, 0)
        d, c = ImageDraw.Draw(layer), np.array([self.n / 2] * 2)
        for b in (a, a + self.u(0.6, 1.5))[: int(self.r.integers(1, 3))]:
            t, v = np.array([np.cos(b), np.sin(b)]), np.array([-np.sin(b), np.cos(b)])
            for o in np.arange(-self.n * 0.75, self.n * 0.75, gap):
                m = c + v * (o + self.r.normal(0, gap * 0.05))
                d.line([tuple(m - t * self.n), tuple(m + t * self.n)], fill=255, width=max(1, round(w * SS)))
        self.im.paste(ink, mask=Image.composite(layer, Image.new("L", layer.size, 0), self.mask()))

    def soft(self):
        m = self.mask().resize((64, 64), Image.BOX).filter(ImageFilter.GaussianBlur(self.u(1, 6))).resize((self.n,) * 2, Image.BICUBIC)
        self.im.paste(self.fill(), mask=m.point([int(v * 0.8) for v in range(256)]))

    def words(self, at, size, ink, width):
        if not FILES:
            return
        f = str(self.r.choice(FILES))
        east = any(k in f for k in EAST) and self.r.random() < 0.6
        font = ImageFont.truetype(f, max(8, round(size * SS)))
        abc = KANA if east else "ABCDEFGHIJKLMNOPRSTUVWY" if self.r.random() < 0.65 else "abcdefghijklmnoprstuvwxyzABCDEFGHJKLMNRST0123456789"
        text = "\n".join(" ".join("".join(self.r.choice(list(abc), int(self.r.integers(1, 8)))) for _ in range(int(self.r.integers(1, 4)))) + str(self.r.choice(["", "", "!", "?", "...", ","])) for _ in range(width))
        turn = self.r.normal(0, 9) if self.r.random() < 0.25 else 0
        if not turn:
            self.d.multiline_text(tuple(at), text, font=font, fill=ink, anchor="mm", align="center", spacing=size * SS * 0.2)
            return
        layer = Image.new("L", (self.n,) * 2, 0)
        ImageDraw.Draw(layer).multiline_text((self.n / 2,) * 2, text, font=font, fill=255, anchor="mm", align="center")
        self.im.paste(ink, tuple(int(v - self.n / 2) for v in at), layer.rotate(turn, Image.BICUBIC))

    def text(self):
        self.words(self.spot(), self.lu(8, 60), self.ink() if self.r.random() < 0.85 else self.paint(255), int(self.r.integers(1, 5)))

    def balloon(self):
        c, rx, ry = self.spot(), self.lu(22, 90) * SS, self.lu(22, 90) * SS
        self.d.ellipse((c[0] - rx, c[1] - ry, c[0] + rx, c[1] + ry), fill=self.paint(255), outline=self.ink(), width=max(1, round(self.lu(0.8, 3) * SS)))
        self.words(c, self.lu(8, 20), self.paint(self.u(0, 20)), int(self.r.integers(1, 6)))

    def border(self):
        a = self.r.integers(0, 2) * np.pi / 2 + (np.deg2rad(self.r.normal(0, 9)) if self.r.random() < 0.4 else 0)
        t, v, c = np.array([np.cos(a), np.sin(a)]), np.array([-np.sin(a), np.cos(a)]), self.spot()
        g, w, far = self.lu(4, 24) * SS / 2, self.lu(0.9, 3.6), self.n * 1.5
        self.d.polygon([tuple(c + t * far * i + v * g * j) for i, j in ((-1, -1), (1, -1), (1, 1), (-1, 1))], fill=self.paint(255))
        for j in (-1, 1):
            self.line(c - t * far + v * g * j, c + t * far + v * g * j, w, self.paint(self.u(0, 12)))

    PARTS = (("bundle", 24), ("crate", 14), ("hair", 14), ("shape", 14), ("balloon", 9), ("text", 8), ("border", 7), ("tone", 5), ("hatch", 4), ("speed", 3), ("soft", 3))

    def draw(self):
        names, weight = zip(*self.PARTS)
        p = np.array(weight, float) * (1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 6 if self.colour else 1)
        for name in self.r.choice(names, int(self.r.integers(3, 11)), p=p / p.sum()):
            getattr(self, name)()
        return self.im.point([255 - v for v in range(256)]) if self.dark else self.im


def sample(seed, size=256, four=False):
    """A damaged page (size), its perfect version at 2x, and the grey one at 4x when asked: arrays of bytes."""
    rng = np.random.default_rng(seed)
    big = Drawing(rng, size).draw()
    page, levels = damage(rng, big, size)
    if levels:  # raised contrast is how the page is meant to look; only the stairs it leaves on edges are damage
        lo, hi = levels
        big = big.point([int(np.clip((v / 255 - lo) / (hi - lo), 0, 1) * 255 + 0.5) for v in range(256)] * len(big.getbands()))
    two = big.resize((2 * size,) * 2, Image.BILINEAR)
    return (np.asarray(page.convert("RGB")), np.asarray(two.convert("RGB")), np.asarray(big.convert("L").resize((4 * size,) * 2, Image.BILINEAR)) if four else None)
