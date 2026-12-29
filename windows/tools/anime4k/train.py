"""Teaches Anime4K's Restore and Upscale (M) to draw slanted lines without stairs: same networks, new numbers.

    python train.py <folder with the upstream GLSL> <work folder> [--pages 3000] [--steps 40000] ...

Both networks learn together, as the app runs them (Restore, then Upscale), on pages `draw.py` makes up. Part of every step
upscales the result once more with Upscale alone, which is what the app does for 4x. Needs PyTorch; a CUDA card makes it
minutes instead of hours. Stops and goes on where it was: everything is kept in the work folder.
"""
import argparse
import json
import math
import os
import time
from concurrent.futures import ProcessPoolExecutor

import numpy as np
import torch
import torch.nn.functional as F

import draw
import wobble
from net import REACH, Net, count

EDGE = 2 * REACH + 1  # page pixels at a crop's rim that would need to see past it


class Clamp(torch.autograd.Function):
    """Cuts to 0..1 as the shaders do; a value outside still learns when the loss wants it back inside."""

    @staticmethod
    def forward(ctx, v):
        ctx.save_for_backward(v)
        return v.clamp(0, 1)

    @staticmethod
    def backward(ctx, g):
        v, = ctx.saved_tensors
        return g * ~(((v > 1) & (g < 0)) | ((v < 0) & (g > 0)))


def _sample(a):
    return draw.sample(*a)


def pages(folder, first, n, size, four, workers):
    """n made-up pages from seed `first` on, drawn once and kept: page, 2x, and the first `four` at 4x in grey."""
    name = os.path.join(folder, f"pages-{first}-{n}-{size}-{four}.npz")
    if not os.path.exists(name):
        t = time.time()
        with ProcessPoolExecutor(workers) as pool:
            got = list(pool.map(_sample, [(first + i, size, i < four) for i in range(n)], chunksize=8))
        np.savez(name + ".part.npz", lr=np.stack([g[0] for g in got]), two=np.stack([g[1] for g in got]),
                 four=np.stack([g[2] for g in got[:four]]) if four else np.zeros((0, 4, 4), np.uint8))
        os.replace(name + ".part.npz", name)
        print(f"drew {n} pages in {time.time() - t:.0f} s", flush=True)
    z = np.load(name)
    return torch.from_numpy(z["lr"]).permute(0, 3, 1, 2), torch.from_numpy(z["two"]).permute(0, 3, 1, 2), torch.from_numpy(z["four"])[:, None]


def crops(data, batch, crop, upto=None):
    """Random pieces of random pages, turned and mirrored in all eight ways."""
    n, size = upto or len(data[0]), data[0].shape[-1]
    i, x, y = torch.randint(n, (batch,)).tolist(), torch.randint(size - crop + 1, (batch,)).tolist(), torch.randint(size - crop + 1, (batch,)).tolist()
    out = []
    for k, d in enumerate(data):
        s = 2 ** k
        out.append(torch.stack([d[a, :, s * v:s * (v + crop), s * u:s * (u + crop)] for a, u, v in zip(i, x, y)]).float() / 255)
    hue = torch.randperm(3).tolist()

    def turn(v):
        if v.shape[1] == 3:
            v = v[:, hue]
        return torch.cat([(p.transpose(2, 3) if t & 4 else p).flip([d for b, d in ((1, 2), (2, 3)) if t & b]) for t, p in enumerate(v.chunk(8))])

    return [turn(v) for v in out]


def difference(out, want, slope, focus):
    """How far a picture is off: the pixels and their steps to the next one, counted more where there are edges."""
    grey = want.mean(1, keepdim=True)
    near = F.max_pool2d(grey, 5, 1, 2) + F.max_pool2d(-grey, 5, 1, 2)  # the contrast around each pixel
    w = (1 + focus * near) / (1 + focus * near.mean())
    e = out - want
    off = (torch.sqrt(e * e + 1e-5) * w).mean()
    dx, dy = e[..., 1:] - e[..., :-1], e[..., 1:, :] - e[..., :-1, :]
    return off + slope * ((dx.abs() * w[..., 1:]).mean() + (dy.abs() * w[..., 1:, :]).mean())


class Run:
    """One attempt: the two networks, how they learn, and a running average of their numbers, which is what counts."""

    def __init__(self, glsl, dev, name, lr=2e-3, slope=0.5, focus=3.0, fresh=False, again=0.25, seed=0):
        self.name, self.lr, self.slope, self.focus, self.again = name, lr, slope, focus, again
        torch.manual_seed(seed)
        self.nets = [Net(os.path.join(glsl, f)).to(dev) for f in ("Anime4K_Restore_CNN_M.glsl", "Anime4K_Upscale_CNN_x2_M.glsl")]
        if fresh:
            for n in self.nets:
                for w, b in zip(n.w, n.b):
                    torch.nn.init.normal_(w, 0, (2 / (w.shape[1] * w.shape[2] * w.shape[3])) ** 0.5 * (0.1 if w.shape[-1] == 1 else 1))
                    torch.nn.init.zeros_(b)
        self.params = [p for n in self.nets for p in n.parameters()]
        self.mean = [p.detach().clone() for p in self.params]
        self.opt = torch.optim.Adam(self.params, lr=lr, betas=(0.9, 0.99))

    def up(self, x):
        return self.nets[1](self.nets[0](x, "zero", Clamp.apply), "zero", Clamp.apply)

    def step(self, data, big, at, warm):
        for g in self.opt.param_groups:
            g["lr"] = self.lr * min(1, warm) * (0.01 + 0.99 * 0.5 * (1 + math.cos(math.pi * at)))
        cut = lambda v, m: v[..., m:-m, m:-m]
        x, two = data
        loss = difference(cut(self.up(x), 2 * EDGE), cut(two, 2 * EDGE), self.slope, self.focus)
        if self.again:  # 4x: Upscale alone, over its own result
            x, two, four = big
            half = len(x) // 2
            with torch.no_grad():
                once = torch.cat([self.up(x[:half]), two[half:]])
            m = 2 * EDGE + REACH + 1
            twice = self.nets[1](once, "zero", Clamp.apply).mean(1, keepdim=True)
            loss = loss + self.again * difference(cut(twice, 2 * m), cut(four, 2 * m), self.slope, self.focus)
        self.opt.zero_grad(set_to_none=True)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(self.params, 1.0)
        self.opt.step()
        keep = min(0.999, 1 - 1 / (10 + self.opt.state[self.params[0]]["step"].item()))
        torch._foreach_lerp_(self.mean, [p.detach() for p in self.params], 1 - keep)
        return loss.detach()

    def averaged(self):
        """The two networks with the averaged numbers, on the processor."""
        out, k = [], 0
        for n in self.nets:
            m = Net.__new__(Net)
            torch.nn.Module.__init__(m)
            m.text, m.upscale = n.text, n.upscale
            m.w = torch.nn.ParameterList([torch.nn.Parameter(v.detach().cpu().clone()) for v in self.mean[k:k + len(n.w)]])
            m.b = torch.nn.ParameterList([torch.nn.Parameter(v.detach().cpu().clone()) for v in self.mean[k + len(n.w):k + 2 * len(n.w)]])
            k += 2 * len(n.w)
            out.append(m)
        return out

    def state(self):
        return dict(params=[p.detach() for p in self.params], mean=self.mean, opt=self.opt.state_dict())

    def load(self, s):
        with torch.no_grad():
            for p, q in zip(self.params, s["params"]):
                p.copy_(q)
        self.mean = [m.to(self.params[0].device) for m in s["mean"]]
        self.opt.load_state_dict(s["opt"])


@torch.no_grad()
def judge(nets, test):
    """Error on pages never trained on, in 1/255, and the wobble of slanted lines on the usual page and the one with stairs."""
    f = lambda x: nets[1](nets[0](x))
    cut = 2 * EDGE
    off = (torch.cat([f(x[None].float() / 255) for x in test[0]]) * 255 - test[1])[..., cut:-cut, cut:-cut].abs().mean().item()
    line = []
    for kind in ("clean", "usual", "stairs"):
        x, where = wobble.chart(kind)
        line.append(wobble.measure(f(x), where).mean(0))
    return off, line


def told(name, off, line):
    return f"{name:14s} off {off:5.2f} | edge " + " ".join(f"{l[0]:4.0f}" for l in line) + " | beads " + " ".join(f"{l[1]:4.1f}" for l in line) + " | soft " + " ".join(f"{l[2]:.2f}" for l in line)


NOTE = ("Comicly: the numbers below were trained again (windows/tools/anime4k/train.py) so that slanted lines come out without",
        "stairs. The network is Anime4K's own, unchanged:")

if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("glsl"), a.add_argument("work")
    for n, v in dict(pages=3000, size=256, four=400, steps=40000, batch=64, crop=96, every=2000, threads=6, first=1000).items():
        a.add_argument("--" + n, type=int, default=v)
    a.add_argument("--minutes", type=float, default=1e9)
    a.add_argument("--runs", default='[{"name": "a"}]', help="attempts that learn side by side on the same pages (see Run)")
    o = a.parse_args()
    os.makedirs(o.work, exist_ok=True)
    torch.set_num_threads(o.threads)
    dev = "cuda" if torch.cuda.is_available() else "cpu"
    data = pages(o.work, o.first, o.pages, o.size, o.four, o.threads)
    test = [v[:, :, :v.shape[-1] // 2, :v.shape[-1] // 2] for v in pages(o.work, 0, 24, 256, 0, o.threads)[:2]]
    data = [d.to(dev) for d in data]
    runs = [Run(o.glsl, dev, **r) for r in json.loads(o.runs)]
    print(f"{dev}, {len(runs)} attempts, {count(*runs[0].nets)} numbers each, {o.pages} pages", flush=True)
    print(told("before", *judge([Net(os.path.join(o.glsl, f)) for f in ("Anime4K_Restore_CNN_M.glsl", "Anime4K_Upscale_CNN_x2_M.glsl")], test)), flush=True)
    kept, at = os.path.join(o.work, "state.pt"), 0
    if os.path.exists(kept):
        s = torch.load(kept, map_location=dev, weights_only=True)
        if s["names"] == [r.name for r in runs] and s["steps"] == o.steps:
            at = s["at"]
            for r, q in zip(runs, s["runs"]):
                r.load(q)
            print("going on from step", at, flush=True)
    t, begin, total = time.time(), at, torch.zeros(len(runs), device=dev)
    while at < o.steps and time.time() - t < o.minutes * 60:
        small, big = crops(data[:2], o.batch, o.crop), crops([data[0], data[1], data[2]], max(8, o.batch // 4), o.crop, o.four)
        for k, r in enumerate(runs):
            total[k] += r.step(small, big, at / o.steps, (at + 1) / 300)
        at += 1
        if at % o.every == 0 or at == o.steps:
            print(f"step {at}, {(time.time() - t) / (at - begin) * 1000:.0f} ms a step, loss " + " ".join(f"{v:.4f}" for v in (total / o.every).tolist()), flush=True)
            total.zero_()
            for r in runs:
                nets = r.averaged()
                print("  " + told(r.name, *judge(nets, test)), flush=True)
                for n, f in zip(nets, ("Restore", "Upscale")):
                    with open(os.path.join(o.work, f"{r.name}_{f}.glsl"), "w", encoding="utf-8", newline="\n") as g:
                        g.write(n.glsl(NOTE))
            torch.save(dict(names=[r.name for r in runs], steps=o.steps, at=at, runs=[r.state() for r in runs]), kept + ".part")
            os.replace(kept + ".part", kept)
