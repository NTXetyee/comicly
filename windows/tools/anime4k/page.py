"""What happens to a drawing before a reader gets it: scanned, shrunk (often badly), contrast raised, sharpened, compressed."""
import io

import numpy as np
from PIL import Image, ImageFilter

SS = 8  # drawings are made this many times larger than the page


def point_shrink(im, size, middle, kind):
    """Shrinks as simple tools do, without averaging enough: slanted lines get stairs."""
    mid = im.resize((max(size, round(size * middle)),) * 2, Image.BOX)
    k = mid.width / size
    # AFFINE samples at the output pixels' centres, reading only the pixels right around each
    return mid.transform((size, size), Image.AFFINE, (k, 0, 0, 0, k, 0), resample=kind)


def damage(rng, big, size, hard=None):
    """A drawing (SS times the size) as the page a source serves. `hard` fixes the recipe for the measurement."""
    r = rng.random
    blur = 0 if hard is not None else (r() < 0.25) * rng.uniform(0.1, 0.45)
    if blur:
        big = big.filter(ImageFilter.GaussianBlur(blur * SS))
    how = hard["shrink"] if hard is not None else rng.choice(["box", "cubic", "lanczos", "tent", "point"], p=[0.2, 0.25, 0.15, 0.08, 0.32])
    if how == "point":
        middle = hard["middle"] if hard is not None else rng.uniform(1.15, 3.2)
        page = point_shrink(big, size, middle, Image.BILINEAR if hard is not None or r() < 0.6 else Image.BICUBIC)
    else:
        page = big.resize((size, size), {"box": Image.BOX, "cubic": Image.BICUBIC, "lanczos": Image.LANCZOS, "tent": Image.BILINEAR}[how])
    if hard is not None:
        sharp, levels, jpeg = hard["sharp"], hard["levels"], hard["jpeg"]
    else:
        sharp = rng.uniform(20, 130) if r() < 0.35 else 0
        levels = (rng.uniform(0, 0.28), rng.uniform(0.74, 1)) if r() < 0.5 else None
        jpeg = rng.integers(62, 98) if r() < 0.8 else None
    if sharp:
        page = page.filter(ImageFilter.UnsharpMask(0.8 if hard is not None else rng.uniform(0.5, 1.4), int(sharp), 0))
    if levels:
        lo, hi = levels
        page = page.point([int(np.clip((v / 255 - lo) / (hi - lo), 0, 1) * 255 + 0.5) for v in range(256)] * len(page.getbands()))
    if jpeg:
        f = io.BytesIO()
        if hard is None and r() < 0.25:
            page.save(f, "WEBP", quality=int(jpeg), method=0)
        else:
            page.save(f, "JPEG", quality=int(jpeg), subsampling=0 if page.mode == "L" else int(rng.choice([0, 2])))
        page = Image.open(io.BytesIO(f.getvalue())).convert(page.mode)
    return page, levels


HARD = {  # the measurement's three kinds of page
    "clean": dict(shrink="box", sharp=0, levels=None, jpeg=None),
    "usual": dict(shrink="cubic", sharp=60, levels=(0.12, 0.88), jpeg=88),
    "stairs": dict(shrink="point", middle=2.0, sharp=60, levels=(0.15, 0.85), jpeg=82),
}
