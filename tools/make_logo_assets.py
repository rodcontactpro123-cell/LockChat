"""Derives Android logo assets from the OFFICIAL source image (tools/lockchat_logo_source.png) without redrawing it.
Outer black background -> transparent (flood fill), bubble/shield/eye pixels are copied untouched.
Run: python3 tools/make_logo_assets.py   (needs pillow, numpy, scipy)"""
import numpy as np
from PIL import Image
from scipy import ndimage as ndi
import os

SRC = os.path.join(os.path.dirname(__file__), "lockchat_logo_source.png")
RES = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")
rgb = Image.open(SRC).convert("RGB")
a = np.asarray(rgb).astype(np.float32)
lum = a.mean(axis=2)

dark = lum < 128
lab, _ = ndi.label(dark)
outer = lab == lab[0, 0]                     # background connected to the corner (shield interior is not reached)
ring = ndi.binary_dilation(outer, iterations=3) & ~outer
alpha = np.where(outer, 0.0, 255.0)
alpha[ring] = np.clip(lum[ring] / 248.0, 0, 1) * 255.0   # anti-aliased edge: white over black => alpha = luminance
out = a.copy()
out[ring] = 255.0                             # edge pixels are pure white bubble at partial alpha
rgba = np.dstack([out, alpha]).astype(np.uint8)
mark = Image.fromarray(rgba, "RGBA")
ys, xs = np.where(alpha > 0)
box = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
mark = mark.crop(box)
side = max(mark.size); pad = int(side * 0.04)
sq = Image.new("RGBA", (side + 2 * pad,) * 2, (0, 0, 0, 0))
sq.paste(mark, ((sq.width - mark.width) // 2, (sq.height - mark.height) // 2))
sq.resize((1024, 1024), Image.LANCZOS).save(f"{RES}/drawable-nodpi/lockchat_mark.png", optimize=True)

def layer(scale, mono=False):               # adaptive-icon layer: 108dp canvas, mark inside the 66% safe zone
    S = 1024; canvas = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    m = sq.resize((int(S * scale),) * 2, Image.LANCZOS)
    if mono:                                 # themed icon: opaque where the mark is white, transparent where it is black
        arr = np.asarray(m).astype(np.float32)
        l = arr[..., :3].mean(axis=2) / 255.0
        arr[..., :3] = 255; arr[..., 3] = arr[..., 3] * l
        m = Image.fromarray(arr.astype(np.uint8), "RGBA")
    canvas.paste(m, ((S - m.width) // 2, (S - m.height) // 2), m)
    return canvas
layer(0.58).save(f"{RES}/drawable-nodpi/ic_launcher_foreground.png", optimize=True)
layer(0.58, mono=True).save(f"{RES}/drawable-nodpi/ic_launcher_monochrome.png", optimize=True)

# legacy (pre-API-26) icon: official rounded-square artwork as supplied
src_icon = Image.open(SRC).convert("RGBA")
for d, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    im = src_icon.resize((px, px), Image.LANCZOS)
    im.save(f"{RES}/mipmap-{d}/ic_launcher.png"); im.save(f"{RES}/mipmap-{d}/ic_launcher_round.png")
print("mark", sq.size, "bbox", box)
