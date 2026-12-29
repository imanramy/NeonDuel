"""Find the cyan (host) and magenta (guest) paddle centres in a Neon Duel screenshot.

Usage: python tools/measure_paddle.py shot.png [shot2.png ...]
Prints the paddle centre in pixels plus the arena x it maps to (arena is 100 units wide,
drawn edge-to-edge on a portrait phone: x_arena = x_px / (width / 100)).
"""
import os
import sys
from PIL import Image


def centroid(img, want, y0, y1, tol=60):
    px = img.load()
    w, h = img.size
    xs = ys = n = 0
    for y in range(int(y0), int(y1), 2):
        for x in range(0, w, 2):
            r, g, b = px[x, y][:3]
            if abs(r - want[0]) < tol and abs(g - want[1]) < tol and abs(b - want[2]) < tol:
                xs += x
                ys += y
                n += 1
    if n == 0:
        return None
    return xs / n, ys / n, n


for path in sys.argv[1:]:
    img = Image.open(path).convert("RGB")
    w, h = img.size
    # host view: cyan paddle lives in the lower part of the arena, magenta in the upper part.
    # guest view is mirrored vertically (FLIP=1): magenta is the guest's own paddle, at the bottom.
    flip = os.environ.get("FLIP") == "1"
    cyan = centroid(img, (53, 240, 255), h * (0.05 if flip else 0.62), h * (0.38 if flip else 0.95))
    mag = centroid(img, (255, 63, 164), h * (0.62 if flip else 0.05), h * (0.95 if flip else 0.38))
    print(f"{path}  size={w}x{h}")
    if cyan:
        print(f"  cyan(host)    x={cyan[0]:7.1f}px  y={cyan[1]:7.1f}px  "
              f"arena_x={cyan[0] / (w / 100.0):6.2f}  (px={cyan[2]})")
    else:
        print("  cyan(host)    not found")
    if mag:
        print(f"  magenta(guest) x={mag[0]:7.1f}px  y={mag[1]:7.1f}px  "
              f"arena_x={mag[0] / (w / 100.0):6.2f}  (px={mag[2]})")
    else:
        print("  magenta(guest) not found")
