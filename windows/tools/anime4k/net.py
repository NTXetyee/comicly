"""Anime4K's Restore CNN (M) and Upscale CNN x2 (M) as PyTorch networks, read from and written to the upstream GLSL.

The GLSL is the exchange format: `anime4k_to_hlsl.py` turns it into the app's shaders, and mpv can run it too. Only the
numbers change here; passes, layers and channel counts stay as they are upstream (about 4,100 weights for both).
"""
import re

import torch
import torch.nn as nn
import torch.nn.functional as F

MAT = re.compile(r"mat4\(([^()]*)\) \* (go?_\d+)(?:\((-?[\d.]+), (-?[\d.]+)\))?;")
BIAS = re.compile(r"result \+= vec4\(([^()]*)\);")
REACH = 7  # input pixels each network sees to every side


def _passes(text):
    """The convolution passes' line ranges, in order."""
    lines = text.splitlines()
    starts = [i for i, l in enumerate(lines) if l.startswith("//!DESC")] + [len(lines)]
    return lines, [(a, b) for a, b in zip(starts, starts[1:]) if any("mat4(" in l for l in lines[a:b])]


class Net(nn.Module):
    """One of the two networks: seven 3x3 layers of 4 channels, each read as (max(x, 0), max(-x, 0)), then a 1x1 layer over all."""

    def __init__(self, path):
        super().__init__()
        with open(path, encoding="utf-8") as f:
            self.text = f.read()
        self.upscale = "Depth-to-Space" in self.text
        lines, passes = _passes(self.text)
        self.w, self.b = nn.ParameterList(), nn.ParameterList()
        for k, (a, b) in enumerate(passes):
            last = k == len(passes) - 1
            groups = 14 if last else 1 if k == 0 else 2
            w = torch.zeros(4, 4 * groups, 1 if last else 3, 1 if last else 3)
            bias = torch.zeros(4)
            for line in lines[a:b]:
                if m := MAT.search(line):
                    g, dx, dy = int(m[2].split("_")[1]), int(float(m[3] or 0)), int(float(m[4] or 0))
                    c = 0 if last else 1
                    # mat4 lists its columns: column i holds what input channel i adds to the four outputs.
                    w[:, 4 * g:4 * g + 4, dy + c, dx + c] = torch.tensor([float(v) for v in m[1].split(",")]).view(4, 4).T
                elif m := BIAS.search(line):
                    bias = torch.tensor([float(v) for v in m[1].split(",")])
            self.w.append(nn.Parameter(w))
            self.b.append(nn.Parameter(bias))

    def features(self, x, pad="replicate"):
        x = torch.cat([x, torch.ones_like(x[:, :1])], 1)
        kept = []
        for w, b in zip(self.w[:-1], self.b[:-1]):
            y = F.conv2d(F.pad(x, (1, 1, 1, 1), mode="replicate"), w, b) if pad == "replicate" else F.conv2d(x, w, b, padding=1)
            x = torch.cat([y.clamp(min=0), (-y).clamp(min=0)], 1)
            kept.append(x)
        return F.conv2d(torch.cat(kept, 1), self.w[-1], self.b[-1])

    def forward(self, x, pad="replicate", clamp=lambda v: v.clamp(0, 1)):
        y = self.features(x, pad)
        if self.upscale:
            return clamp(F.interpolate(x, scale_factor=2, mode="bilinear", align_corners=False) + F.pixel_shuffle(y, 2))
        return clamp(x + y[:, :3])

    def glsl(self, note):
        """The upstream file with this network's numbers in it."""
        lines, passes = _passes(self.text)
        for k, (a, b) in enumerate(passes):
            w, bias = self.w[k].detach().cpu().double(), self.b[k].detach().cpu().double()
            c = 0 if w.shape[-1] == 1 else 1
            num = lambda v: format(float(v), ".8g") if "." in format(float(v), ".8g") or "e" in format(float(v), ".8g") else format(float(v), ".8g") + ".0"
            for i in range(a, b):
                if m := MAT.search(lines[i]):
                    g, dx, dy = int(m[2].split("_")[1]), int(float(m[3] or 0)), int(float(m[4] or 0))
                    n = w[:, 4 * g:4 * g + 4, dy + c, dx + c].T.reshape(-1)
                    lines[i] = lines[i][:m.start(1)] + ", ".join(map(num, n)) + lines[i][m.end(1):]
                elif m := BIAS.search(lines[i]):
                    lines[i] = lines[i][:m.start(1)] + ", ".join(map(num, bias)) + lines[i][m.end(1):]
        return "\n".join([f"// {n}" for n in note] + lines) + "\n"


def count(*nets):
    """Weights that do something: the page's alpha is always 1, and Restore's fourth output isn't used."""
    return sum(p.numel() for n in nets for p in n.parameters())
