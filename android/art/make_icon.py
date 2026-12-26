"""Builds the app's icon resources from icon-source.png.

    python android/art/make_icon.py

icon-source.png is the artwork as supplied: the glowing X on a dark rounded
square, on white, with "GRAB X" under it. A launcher icon can't use it as it
is: Android cuts every icon to its own shape (circle, squircle...), so baked-in
corners and white show as a white frame, and the text would be clipped (and
repeats the app name the launcher already prints). So this:

1. fits a smooth curve to the square's dark gradient (mean error ~2/255),
2. paints that gradient over the corners, the border and the text, and
   extends it past the square, giving a full-bleed 108dp canvas,
3. keeps the art inside Android's 66dp safe circle, so no mask clips it.

It also draws a one-colour silhouette of the mark (X bar, ribbon, down arrow)
for Android 13+ themed icons and the notification icon; deriving that from the
glowing art came out as mush at 24px.

Needs Pillow and NumPy.
"""
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "app", "src", "main", "res")
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

# Measured on icon-source.png (1024px): the dark square spans 101..923 with
# corner radius ~150, the art is centred on (512, 505), the text sits in 817..877.
SQUARE = (101, 100, 923, 923)
RADIUS = 150
INSET = 45  # stay clear of the square's bright border and its glow
TEXT_BAND = (788, 900)
ART_CENTRE = (512, 505)
CANVAS = 1260  # source px per 108dp: puts the art's tips inside the 66dp circle


def full_bleed():
    a = np.asarray(Image.open(os.path.join(HERE, "icon-source.png")).convert("RGB")).astype(float)
    h, w, _ = a.shape
    yy, xx = np.mgrid[0:h, 0:w]

    # Background-only pixels: inside the square, dark, away from the art and the text.
    calm = (xx > 146) & (xx < 878) & (yy > 145) & (yy < 878) & (a.max(2) < 80)
    calm &= ~((xx > 200) & (xx < 830) & (yy > 240) & (yy < 780))
    calm &= ~((yy > 800) & (yy < 890))

    def feats(x, y):  # quadratic: smooth enough to extrapolate past the square
        x = (x - 512) / 400.0
        y = (y - 512) / 400.0
        return np.stack([np.ones_like(x), x, y, x * x, x * y, y * y], -1)

    coef = [np.linalg.lstsq(feats(xx[calm], yy[calm]), a[..., c][calm], rcond=None)[0] for c in range(3)]

    oy, ox = np.mgrid[0:CANVAS, 0:CANVAS]
    sx = ox - CANVAS / 2 + ART_CENTRE[0]
    sy = oy - CANVAS / 2 + ART_CENTRE[1]
    model = np.clip(np.stack([feats(sx, sy) @ coef[c] for c in range(3)], -1), 0, 255)

    keep = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(keep)
    x0, y0, x1, y1 = SQUARE
    d.rounded_rectangle([x0 + INSET, y0 + INSET, x1 - INSET, y1 - INSET], radius=RADIUS - INSET, fill=255)
    d.rectangle([0, TEXT_BAND[0], w, TEXT_BAND[1]], fill=0)
    keep = np.asarray(keep.filter(ImageFilter.GaussianBlur(12))).astype(float) / 255

    src = np.zeros((CANVAS, CANVAS, 3))
    k = np.zeros((CANVAS, CANVAS))
    ix, iy = sx.astype(int), sy.astype(int)
    ok = (ix >= 0) & (ix < w) & (iy >= 0) & (iy < h)
    src[ok] = a[iy[ok], ix[ok]]
    k[ok] = keep[iy[ok], ix[ok]]
    out = k[..., None] * src + (1 - k[..., None]) * model
    return Image.fromarray(out.round().astype(np.uint8)), model


def silhouette(gap=2.2, s=10):
    """The mark in one colour on a 108-unit grid, s px per unit."""
    n = 108 * s

    def bez(p0, p1, p2, p3, steps=200):
        t = np.linspace(0, 1, steps)[:, None]
        p = [np.array(q, float) for q in (p0, p1, p2, p3)]
        return (1 - t) ** 3 * p[0] + 3 * (1 - t) ** 2 * t * p[1] + 3 * (1 - t) * t * t * p[2] + t ** 3 * p[3]

    def stroke(d, pts, width, fill):
        r = width * s / 2
        for x, y in pts:
            d.ellipse([x * s - r, y * s - r, x * s + r, y * s + r], fill=fill)

    def outline(d, pts, g):
        """Clears an even margin of g units around a polygon."""
        p = [(x * s, y * s) for x, y in pts]
        d.polygon(p, fill=0)
        d.line(p + p[:1], fill=0, width=round(2 * g * s))
        for x, y in p:
            d.ellipse([x - g * s, y - g * s, x + g * s, y + g * s], fill=0)

    ribbon = np.vstack([
        bez((33, 71), (35, 58), (56, 44), (64, 36)),
        bez((64, 36), (71, 29), (80, 33), (77, 42)),
        bez((77, 42), (75, 48), (66, 50), (61, 50)),
    ])
    arrow = [(50, 50), (59, 50), (59, 60), (66.5, 60), (54.5, 73), (42.5, 60), (50, 60)]

    im = Image.new("L", (n, n), 0)
    d = ImageDraw.Draw(im)
    d.polygon([(x * s, y * s) for x, y in [(31, 33), (42, 33), (78, 76), (67, 76)]], fill=255)  # X bar
    stroke(d, ribbon, 9 + 2 * gap, 0)
    stroke(d, ribbon, 9, 255)
    outline(d, arrow, gap)
    d.rectangle([60 * s, 55 * s, 65 * s, 59.5 * s], fill=0)  # a crumb of the bar left between ribbon and arrow
    d.polygon([(x * s, y * s) for x, y in arrow], fill=255)
    return im


def white_alpha(mask):
    rgba = Image.new("RGBA", mask.size, (255, 255, 255, 0))
    rgba.putalpha(mask)
    return rgba


def save(im, folder, name, **kw):
    path = os.path.join(RES, folder)
    os.makedirs(path, exist_ok=True)
    im.save(os.path.join(path, name), "WEBP", **kw)


def main():
    art, model = full_bleed()
    mono = silhouette()

    for density, scale in DENSITIES.items():
        px = round(108 * scale)
        save(art.resize((px, px), Image.LANCZOS), "mipmap-" + density, "ic_launcher_foreground.webp", quality=92, method=6)
        save(white_alpha(mono.resize((px, px), Image.LANCZOS)), "mipmap-" + density, "ic_launcher_monochrome.webp", lossless=True)
        # Notification: the silhouette's 58-unit square around the mark, as 24dp.
        note = round(24 * scale)
        crop = mono.crop((26 * 10, 25 * 10, 84 * 10, 83 * 10))
        save(white_alpha(crop.resize((note, note), Image.LANCZOS)), "drawable-" + density, "ic_note.webp", lossless=True)

    # In-app logo: the part of the icon a launcher shows (the middle 72dp).
    v = round(CANVAS * 72 / 108)
    o = (CANVAS - v) // 2
    save(art.crop((o, o, o + v, o + v)).resize((192, 192), Image.LANCZOS), "drawable-nodpi", "ic_logo.webp", quality=92, method=6)

    # Background layer colour: the canvas's mean, behind the opaque foreground.
    r, g, b = (int(c) for c in model.reshape(-1, 3).mean(0).round())
    print("background #%02X%02X%02X" % (r, g, b))


if __name__ == "__main__":
    main()
