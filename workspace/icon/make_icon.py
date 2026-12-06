"""Writes the bunnypod icon files from one set of shapes drawn in a 512 x 512 space.

Run from the repo root: python3 workspace/icon/make_icon.py
Then render the PNGs:
  rsvg-convert -w 512 -h 512 workspace/icon/bunnypod-icon.svg -o fastlane/metadata/android/en-GB/images/icon.png
"""
import math
import os

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
WHITE = "#FFFFFF"
LAVENDER = "#B9ABFF"
BG_START = "#1E3A8A"
BG_END = "#5B21B6"
EAR_BASE_Y = 246
BAND_WIDTH = 38
# Moves the drawing down so it sits in the middle of the square.
SHIFT_Y = 8
# An adaptive icon is 108 dp wide and launchers may crop it to the middle 66 dp circle.
# The drawing reaches 222 units from its centre, so this scale keeps it inside that circle.
ADAPTIVE_SCALE = 0.148


def num(v):
    return f"{v:.2f}".rstrip("0").rstrip(".")


def rotate(p, deg, pivot):
    a = math.radians(deg)
    x, y = p[0] - pivot[0], p[1] - pivot[1]
    return pivot[0] + x * math.cos(a) - y * math.sin(a), pivot[1] + x * math.sin(a) + y * math.cos(a)


def curves(points):
    out = "M" + num(points[0][0]) + "," + num(points[0][1])
    for i in range(1, len(points), 3):
        out += " C" + " ".join(num(x) + "," + num(y) for x, y in points[i:i + 3])
    return out + " Z"


def outer_ear(cx, deg):
    yb, yt, w, wb = EAR_BASE_Y, EAR_BASE_Y - 192, 45, 18
    h = yb - yt
    pts = [(cx - wb, yb), (cx - w * 1.1, yb - 0.38 * h), (cx - w * 1.3, yt), (cx, yt),
           (cx + w * 1.3, yt), (cx + w * 1.1, yb - 0.38 * h), (cx + wb, yb)]
    return curves([rotate(p, deg, (cx, EAR_BASE_Y)) for p in pts])


def inner_ear(cx, deg):
    yb, yt, w = EAR_BASE_Y - 50, EAR_BASE_Y - 167, 20
    ym = yt + 0.34 * (yb - yt)
    pts = [(cx, yb), (cx - 0.42 * w, yb), (cx - w, ym + 0.5 * (yb - ym)), (cx - w, ym),
           (cx - w, ym - 0.552 * (ym - yt)), (cx - 0.552 * w, yt), (cx, yt),
           (cx + 0.552 * w, yt), (cx + w, ym - 0.552 * (ym - yt)), (cx + w, ym),
           (cx + w, ym + 0.5 * (yb - ym)), (cx + 0.42 * w, yb), (cx, yb)]
    return curves([rotate(p, deg, (cx, EAR_BASE_Y)) for p in pts])


def pill(cx, y, w, h):
    r, x = w / 2, cx - w / 2
    return (f"M{num(x)},{num(y + r)} A{num(r)},{num(r)} 0 0 1 {num(x + w)},{num(y + r)} V{num(y + h - r)} "
            f"A{num(r)},{num(r)} 0 0 1 {num(x)},{num(y + h - r)} Z")


EARS = [outer_ear(222, -23), outer_ear(290, 23)]
INNER_EARS = [inner_ear(222, -23), inner_ear(290, 23)]
BAND = "M144,346 A112,112 0 0 1 368,346"
CUPS = [pill(144, 316, 80, 114), pill(368, 316, 80, 114)]
PADS = [pill(144, 340, 30, 66), pill(368, 340, 30, 66)]


def write(path, text):
    with open(os.path.join(ROOT, path), "w") as fh:
        fh.write(text)


def svg():
    shapes = "".join(f'<path d="{d}" fill="{WHITE}"/>' for d in EARS)
    shapes += f'<path d="{BAND}" fill="none" stroke="{WHITE}" stroke-width="{BAND_WIDTH}"/>'
    shapes += "".join(f'<path d="{d}" fill="{WHITE}"/>' for d in CUPS)
    shapes += "".join(f'<path d="{d}" fill="{LAVENDER}"/>' for d in INNER_EARS + PADS)
    return ('<svg viewBox="0 0 512 512" xmlns="http://www.w3.org/2000/svg">\n'
            f'<defs><linearGradient id="bg" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="{BG_START}"/>'
            f'<stop offset="1" stop-color="{BG_END}"/></linearGradient></defs>\n'
            '<rect width="512" height="512" fill="url(#bg)"/>\n'
            f'<g transform="translate(0 {SHIFT_Y})">{shapes}</g>\n</svg>\n')


def vector(body):
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    xmlns:aapt="http://schemas.android.com/aapt"\n'
            '    android:width="108dp"\n    android:height="108dp"\n'
            '    android:viewportWidth="108"\n    android:viewportHeight="108">\n' + body + '</vector>\n')


def path(d, fill=None, stroke=None, even_odd=False):
    out = f'        <path\n            android:pathData="{d}"'
    if fill:
        out += f'\n            android:fillColor="{fill}"'
    if even_odd:
        out += '\n            android:fillType="evenOdd"'
    if stroke:
        out += f'\n            android:strokeColor="{stroke}"\n            android:strokeWidth="{BAND_WIDTH}"'
    return out + " />\n"


def placed(paths):
    s = ADAPTIVE_SCALE
    tx, ty = 54 - s * 256, 54 - s * (256 - SHIFT_Y)
    return (f'    <group\n        android:scaleX="{s}"\n        android:scaleY="{s}"\n'
            f'        android:translateX="{num(tx)}"\n        android:translateY="{num(ty)}">\n'
            + "".join(paths) + "    </group>\n")


def foreground():
    return vector(placed([path(d, WHITE) for d in EARS] + [path(BAND, stroke=WHITE)]
                         + [path(d, WHITE) for d in CUPS] + [path(d, LAVENDER) for d in INNER_EARS + PADS]))


def monochrome():
    return vector(placed([path(e + " " + i, WHITE, even_odd=True) for e, i in zip(EARS, INNER_EARS)]
                         + [path(BAND, stroke=WHITE)]
                         + [path(c + " " + p, WHITE, even_odd=True) for c, p in zip(CUPS, PADS)]))


def background():
    # The gradient spans the middle 72 dp, the part a launcher shows.
    return vector('    <path android:pathData="M0,0h108v108h-108z">\n'
                  '        <aapt:attr name="android:fillColor">\n'
                  '            <gradient\n                android:type="linear"\n'
                  '                android:startX="18"\n                android:startY="18"\n'
                  '                android:endX="90"\n                android:endY="90">\n'
                  f'                <item android:offset="0" android:color="{BG_START}" />\n'
                  f'                <item android:offset="1" android:color="{BG_END}" />\n'
                  '            </gradient>\n        </aapt:attr>\n    </path>\n')


write("workspace/icon/bunnypod-icon.svg", svg())
write("app/src/main/res/drawable/ic_launcher_foreground.xml", foreground())
write("app/src/main/res/drawable/ic_launcher_monochrome.xml", monochrome())
write("app/src/main/res/drawable/ic_launcher_background.xml", background())
