"""Anime4K's Restore CNN (M) and Upscale CNN x2 (M) as PyTorch networks, read from and written to the upstream GLSL.

The GLSL is the exchange format: `anime4k_to_hlsl.py` turns it into the app's shaders, and mpv can run it too. Only the
numbers change here: the weights, and where each layer takes its nine samples. Passes, layers, channels and the number of
samples and weights stay as they are upstream (about 4,100 weights for both), so the work for the graphics card does too.
"""
import re

import torch
import torch.nn as nn
import torch.nn.functional as F

MAT = re.compile(r"mat4\(([^()]*)\) \* (go?_\d+)(?:\((-?[\d.]+), (-?[\d.]+)\))?;")
BIAS = re.compile(r"result \+= vec4\(([^()]*)\);")
UPSTREAM = ("s1",) * 7


def places(shape):
    """The nine samples of a layer, in the file's order. s2: a square with every second pixel; h1: a row; v1: a column."""
    kind, d = shape[0], int(shape[1:])
    if kind == "s":
        return [(x * d, y * d) for x in (-1, 0, 1) for y in (-1, 0, 1)]
    return [((i * d, 0) if kind == "h" else (0, i * d)) for i in range(-4, 5)]


def shape_of(spots):
    for shape in (k + str(d) for k in "shv" for d in range(1, 9)):
        if places(shape) == spots:
            return shape
    raise ValueError(f"samples at {spots}")


def _passes(text):
    """The convolution passes' line ranges, in order."""
    lines = text.splitlines()
    starts = [i for i, l in enumerate(lines) if l.startswith("//!DESC")] + [len(lines)]
    return lines, [(a, b) for a, b in zip(starts, starts[1:]) if any("mat4(" in l for l in lines[a:b])]


class Net(nn.Module):
    """One of the two networks: seven layers of 4 channels, each read as (max(x, 0), max(-x, 0)), then a 1x1 layer over all."""

    def __init__(self, path):
        super().__init__()
        with open(path, encoding="utf-8") as f:
            self.text = f.read()
        self.upscale = "Depth-to-Space" in self.text
        lines, passes = _passes(self.text)
        self.w, self.b, self.shapes = nn.ParameterList(), nn.ParameterList(), []
        for k, (a, b) in enumerate(passes):
            found = [m for l in lines[a:b] if (m := MAT.search(l))]
            groups = max(int(m[2].split("_")[1]) for m in found) + 1
            spots = [(int(float(m[3])), int(float(m[4]))) for m in found if m[3] and m[2] == "go_0"] or [(0, 0)]
            w = torch.zeros(4, 4 * groups, len(spots))
            for m in found:
                g, i = int(m[2].split("_")[1]), spots.index((int(float(m[3])), int(float(m[4])))) if m[3] else 0
                # mat4 lists its columns: column j holds what input channel j adds to the four outputs.
                w[:, 4 * g:4 * g + 4, i] = torch.tensor([float(v) for v in m[1].split(",")]).view(4, 4).T
            bias = next(m for l in lines[a:b] if (m := BIAS.search(l)))
            self.w.append(nn.Parameter(w))
            self.b.append(nn.Parameter(torch.tensor([float(v) for v in bias[1].split(",")])))
            if len(spots) > 1:
                self.shapes.append(shape_of(spots))

    @property
    def reach(self):
        """How many pixels it sees to every side."""
        return max(sum(max(abs(p[axis]) for p in places(s)) for s in self.shapes) for axis in (0, 1))

    def _layer(self, x, k, pad):
        kind, d, w = self.shapes[k][0], int(self.shapes[k][1:]), self.w[k]
        if kind == "s":
            w, r, dil = w.view(4, -1, 3, 3).transpose(2, 3), (d, d), (d, d)
        elif kind == "h":
            w, r, dil = w.unsqueeze(2), (0, 4 * d), (1, d)
        else:
            w, r, dil = w.unsqueeze(3), (4 * d, 0), (d, 1)
        if pad == "replicate":
            return F.conv2d(F.pad(x, (r[1], r[1], r[0], r[0]), mode="replicate"), w, self.b[k], dilation=dil)
        return F.conv2d(x, w, self.b[k], padding=r, dilation=dil)

    def features(self, x, pad="replicate"):
        x = torch.cat([x, torch.ones_like(x[:, :1])], 1).contiguous(memory_format=torch.channels_last)
        kept = []
        for k in range(len(self.shapes)):
            y = self._layer(x, k, pad)
            x = torch.cat([y.clamp(min=0), (-y).clamp(min=0)], 1)
            kept.append(x)
        return F.conv2d(torch.cat(kept, 1), self.w[-1].unsqueeze(3), self.b[-1])

    def forward(self, x, pad="replicate", clamp=lambda v: v.clamp(0, 1)):
        y = self.features(x, pad)
        if self.upscale:
            return clamp(F.interpolate(x, scale_factor=2, mode="bilinear", align_corners=False) + F.pixel_shuffle(y, 2))
        return clamp(x + y[:, :3])

    def glsl(self, note):
        """The upstream file with this network's numbers in it."""
        lines, passes = _passes(self.text)

        def num(v):
            s = format(float(v), ".8g")
            return s if "." in s or "e" in s else s + ".0"

        for k, (a, b) in enumerate(passes):
            w, bias = self.w[k].detach().cpu().double(), self.b[k].detach().cpu().double()
            spots, seen = places(self.shapes[k]) if k < len(self.shapes) else [(0, 0)], {}
            for i in range(a, b):
                if m := MAT.search(lines[i]):
                    g = int(m[2].split("_")[1])
                    j = seen[g] = seen.get(g, -1) + 1
                    at = "({}, {})".format(*map(num, spots[j])) if m[3] else ""
                    lines[i] = lines[i][:m.start()] + f"mat4({', '.join(map(num, w[:, 4 * g:4 * g + 4, j].T.reshape(-1)))}) * {m[2]}{at};" + lines[i][m.end():]
                elif m := BIAS.search(lines[i]):
                    lines[i] = lines[i][:m.start(1)] + ", ".join(map(num, bias)) + lines[i][m.end(1):]
        return "\n".join([f"// {n}" for n in note] + [l for l in lines if not l.startswith("// Comicly")]) + "\n"


def count(*nets):
    """The numbers in the networks' matrices."""
    return sum(p.numel() for n in nets for p in n.parameters())
