#!/usr/bin/env python3
"""渲染自适应图标预览（近似 HyperOS 启动器效果）。

设计源：res/drawable/ic_launcher_background.xml + ic_launcher_foreground.xml
坐标均按 108dp 画板换算（S = 10 像素/单位）。
"""
import math
from PIL import Image, ImageDraw

S = 10
W = 108 * S  # 1080

# ---------------------------------------------------------------- background
def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))

C0 = (0x62, 0xA6, 0xFF)
C1 = (0x3E, 0x7B, 0xFF)
C2 = (0x2A, 0x4F, 0xDE)

small = Image.new("RGB", (108, 108))
px = small.load()
dx, dy = 100 - 10, 106 - 6
den = dx * dx + dy * dy
for y in range(108):
    for x in range(108):
        t = ((x - 10) * dx + (y - 6) * dy) / den
        t = max(0.0, min(1.0, t))
        if t < 0.42:
            c = lerp(C0, C1, t / 0.42)
        else:
            c = lerp(C1, C2, (t - 0.42) / 0.58)
        px[x, y] = c

img = small.resize((W, W), Image.LANCZOS).convert("RGBA")
overlay = Image.new("RGBA", (W, W), (0, 0, 0, 0))
od = ImageDraw.Draw(overlay)

# 左上高光圆：圆心 (-16,-24) r=70
od.ellipse([(-16 - 70) * S, (-24 - 70) * S, (-16 + 70) * S, (-24 + 70) * S],
           fill=(255, 255, 255, 46))
# 右下深色层次：圆心 (110,110) r=60
od.ellipse([(110 - 60) * S, (110 - 60) * S, (110 + 60) * S, (110 + 60) * S],
           fill=(0, 12, 51, 23))
# 斜向柔光带
od.polygon([(-30 * S, 96 * S), (96 * S, -24 * S), (128 * S, 2 * S), (2 * S, 122 * S)],
           fill=(255, 255, 255, 16))
img = Image.alpha_composite(img, overlay)

# ------------------------------------------------------------------ foreground
fg = Image.new("RGBA", (W, W), (0, 0, 0, 0))
d = ImageDraw.Draw(fg)
WHITE = (255, 255, 255, 255)

def circle(cx, cy, r, fill=WHITE):
    d.ellipse([(cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S], fill=fill)

def line(pts, width, fill=WHITE):
    d.line([(x * S, y * S) for x, y in pts], fill=fill, width=int(width * S), joint="curve")
    for x, y in (pts[0], pts[-1]):
        circle(x, y, width / 2, fill)

# 顶部圆点
circle(54, 30.5, 4.4)
# 主杆
d.rectangle([51.8 * S, 34.9 * S, 56.2 * S, 64.2 * S], fill=WHITE)
# 底部箭头
d.polygon([(54 * S, 72.8 * S), (46.6 * S, 63.9 * S), (61.4 * S, 63.9 * S)], fill=WHITE)
# 左分支 + 圆
line([(51.8, 52), (37, 43.5), (37, 35.6)], 4.2)
circle(37, 31.8, 3.8)
# 右分支 + 方块
line([(56.2, 60.4), (70.2, 68.6), (70.2, 73.2)], 4.2)
d.rectangle([66.4 * S, 73.2 * S, 74.0 * S, 80.8 * S], fill=WHITE)
# 数据流
line([(46.5, 78.8), (61.5, 78.8)], 3.6, (255, 255, 255, 230))
line([(49.5, 84.4), (58.5, 84.4)], 3.6, (255, 255, 255, 180))

img = Image.alpha_composite(img, fg)

# ------------------------------------------------------------------- previews
def squircle_mask(size, radius_ratio=0.26):
    m = Image.new("L", (size * 4, size * 4), 0)
    md = ImageDraw.Draw(m)
    r = int(size * 4 * radius_ratio)
    md.rounded_rectangle([0, 0, size * 4 - 1, size * 4 - 1], radius=r, fill=255)
    return m.resize((size, size), Image.LANCZOS)

def circle_mask(size):
    m = Image.new("L", (size * 4, size * 4), 0)
    md = ImageDraw.Draw(m)
    md.ellipse([0, 0, size * 4 - 1, size * 4 - 1], fill=255)
    return m.resize((size, size), Image.LANCZOS)

def rounded_square(size):
    return squircle_mask(size, 0.26)

PANEL = 560
BG = (0xF2, 0xF3, 0xF7, 255)
canvas = Image.new("RGBA", (PANEL * 3 + 80, PANEL + 40), BG)
src = img.resize((PANEL - 80, PANEL - 80), Image.LANCZOS)

shapes = [
    ("方形（自适应图标安全区）", None),
    ("HyperOS 圆角方形（squircle）", "squircle"),
    ("圆形蒙版", "circle"),
]
for i, (label, kind) in enumerate(shapes):
    x0 = 20 + i * (PANEL + 20)
    card = Image.new("RGBA", (PANEL, PANEL), (255, 255, 255, 255))
    icon = src.copy()
    if kind == "squircle":
        icon.putalpha(squircle_mask(icon.width))
    elif kind == "circle":
        icon.putalpha(circle_mask(icon.width))
    card.alpha_composite(icon, (40, 20))
    canvas.alpha_composite(card, (x0, 20))

canvas.convert("RGB").save("docs/icon_preview.png", quality=95)
print("saved docs/icon_preview.png", canvas.size)
