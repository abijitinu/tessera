#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Draws the Dotshot icon from the grid below. Run from the project root after changing it."""
import pathlib, struct, zlib

COLORS = {"c": "F4EBD0", "r": "FF6B5E", "o": "FFB27A", "n": "14121F", "p": "7A5CC2", "y": "FFD966", "l": "C9BEA0"}
BACKGROUND = "2B2545"
ART = [
    "......pppp......",
    "..yy.pppppp.....",
    ".cccccccccccccc.",
    "cccccccccccccccc",
    "ccccccnnnncccrrc",
    "cccccnrrrrnccrrc",
    "ccccnroorrrncccc",
    "ccccnrorrrrncccc",
    "ccccnrrrrrrncccc",
    "ccccnrrrrrrncccc",
    "cccccnrrrrnccccc",
    "llllllnnnnllllll",
    ".llllllllllllll.",
]
W, H = len(ART[0]), len(ART)
assert all(len(row) == W for row in ART)
RES = pathlib.Path("app/src/main/res")


def vector(color_of):
    unit = 3.75  # 16 columns become 60 of the 108 units, inside the 66-unit safe zone
    left, top = (108 - W * unit) / 2, (108 - H * unit) / 2
    paths = {}
    for y, row in enumerate(ART):
        x = 0
        while x < W:
            color = color_of(row[x])
            end = x + 1
            while end < W and color_of(row[end]) == color:
                end += 1
            if color:
                w = (end - x) * unit
                paths.setdefault(color, []).append(
                    f"M{left + x * unit:g},{top + y * unit:g}h{w:g}v{unit:g}h-{w:g}z")
            x = end
    body = "\n".join(f'    <path android:fillColor="#{c}" android:pathData="{"".join(d)}" />' for c, d in paths.items())
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by tools/make_icon.py -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="108dp"\n    android:height="108dp"\n'
            '    android:viewportWidth="108"\n    android:viewportHeight="108">\n' + body + "\n</vector>\n")


def png(path, size, unit):
    rgb = lambda h: bytes.fromhex(h)
    left, top = (size - W * unit) // 2, (size - H * unit) // 2
    rows = bytearray()
    for y in range(size):
        rows.append(0)
        for x in range(size):
            gx, gy = (x - left) // unit, (y - top) // unit
            key = ART[gy][gx] if 0 <= gx < W and 0 <= gy < H else "."
            rows += rgb(COLORS.get(key, BACKGROUND))
    chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(bytes(rows), 9)) + chunk(b"IEND", b""))


(RES / "drawable/ic_launcher_foreground.xml").write_text(vector(COLORS.get))
(RES / "drawable/ic_launcher_monochrome.xml").write_text(vector(lambda k: "FFFFFF" if k in "crlpy" and k != "." else None))
(RES / "mipmap-anydpi-v26/ic_launcher.xml").write_text('''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/icon_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
''')
(RES / "values/icon.xml").write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="icon_background">#{BACKGROUND}</color>
</resources>
''')
png(pathlib.Path("fastlane/metadata/android/en-US/images/icon.png"), 512, 24)
