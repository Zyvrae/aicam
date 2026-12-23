#!/usr/bin/env python3
"""Makes our ten Looks as 3D colour tables: app/src/main/assets/looks.bin. Needs numpy.

Every Look is a few numbers of our own, below. No table was downloaded and no film was copied.
File: for each Look in the order of LOOKS, 17 x 17 x 17 colours (red changes fastest), three 16 bit numbers each, little endian.
Checks at the end stop the script if greys get dirty, a smooth sky would break into bands, or skin changes its hue.
"""
import math, os, sys
import numpy as np

N = 17
# contrast: 1 leaves it. lift: how light black gets. fade: how much white is held back. bright: middle tones.
# colour: saturation. calm: how much strong colours are held back. low / high: tint of shadows and lights as (hue in degrees, amount).
# hues: (middle, width, more colour, turn in degrees, lighter) for one part of the colour circle. Red 29, yellow 110, green 142, blue 264.
LOOKS = {
    "Chalk": dict(contrast=.88, lift=.045, fade=.0, bright=.03, colour=.80, calm=.25, low=(250, .006), high=(90, .004), hues=[(142, 45, -.15, -6, .01), (255, 45, -.10, -8, .03)]),
    "Monsoon": dict(contrast=1.03, lift=.025, fade=.02, bright=-.01, colour=.80, calm=.2, low=(215, .018), high=(200, .008), hues=[(135, 45, .10, 14, -.02), (100, 30, -.25, 8, 0), (255, 40, -.05, -12, -.01)]),
    "Kulfi": dict(contrast=.90, lift=.045, fade=.015, bright=.035, colour=.95, calm=.3, low=(20, .008), high=(85, .012), hues=[(142, 45, -.20, -12, .02), (255, 45, -.12, -14, .03), (10, 30, .05, 6, .01)]),
    "Brass": dict(contrast=1.10, lift=.012, fade=.01, bright=-.005, colour=1.0, calm=.2, low=(50, .008), high=(78, .024), hues=[(95, 40, .14, -8, .01), (142, 40, -.25, -16, -.01), (255, 50, -.28, -8, -.02)]),
    "Night bus": dict(contrast=1.13, lift=.012, fade=.0, bright=-.015, colour=1.04, calm=.1, low=(255, .022), high=(215, .006), hues=[(255, 45, .12, -6, -.01), (142, 40, -.15, 14, 0), (85, 30, .06, -4, 0)]),
    "Pepper": dict(contrast=1.28, lift=.0, fade=.0, bright=.0, colour=0, calm=0, low=(0, 0), high=(0, 0), hues=[(40, 35, 0, 0, .025), (255, 45, 0, 0, -.06)]),
    "Tarmac": dict(contrast=1.10, lift=.04, fade=.025, bright=-.01, colour=.52, calm=.15, low=(230, .010), high=(95, .006), hues=[(40, 30, .30, 0, 0)]),
    "Verandah": dict(contrast=1.04, lift=.015, fade=.005, bright=.015, colour=1.03, calm=.2, low=(45, .006), high=(80, .013), hues=[(142, 40, -.12, -10, .01), (255, 45, -.10, -6, .01), (55, 30, .05, 0, .01)]),
    "Neon": dict(contrast=1.10, lift=.0, fade=.0, bright=.01, colour=1.26, calm=.45, low=(290, .010), high=(200, .003), hues=[(340, 40, .12, 0, 0), (200, 35, .10, 4, 0)]),
    "Slate": dict(contrast=.97, lift=.035, fade=.02, bright=.005, colour=0, calm=0, low=(250, .008), high=(250, .002), hues=[(40, 35, 0, 0, .02)]),
}

M1 = np.array([[.4122214708, .5363325363, .0514459929], [.2119034982, .6806995451, .1073969566], [.0883024619, .2817188376, .6299787005]])
M2 = np.array([[.2104542553, .7936177850, -.0040720468], [1.9779984951, -2.4285922050, .4505937099], [.0259040371, .7827717662, -.8086757660]])
light = lambda v: np.where(v <= .04045, v / 12.92, ((v + .055) / 1.055) ** 2.4)
code = lambda v: np.where(v <= .0031308, v * 12.92, 1.055 * np.maximum(v, 1e-9) ** (1 / 2.4) - .055)


def to_lab(rgb):
    return np.cbrt(light(rgb) @ M1.T) @ M2.T


def to_linear(lab):
    return (lab @ np.linalg.inv(M2).T) ** 3 @ np.linalg.inv(M1).T


def bump(hue, middle, width):
    d = np.abs((hue - middle + 180) % 360 - 180)
    return np.where(d < width, .5 + .5 * np.cos(math.pi * d / width), 0)


def look(rgb, p):
    lab = to_lab(rgb)
    L, a, b = lab[..., 0], lab[..., 1], lab[..., 2]
    c = np.hypot(a, b); h = np.degrees(np.arctan2(b, a)) % 360
    strong = np.clip(c / .10, 0, 1)
    # Skin of every tone lies here. It is moved half as much as everything else.
    skin = bump(h, 55, 38) * np.clip(1.6 - c / .11, 0, 1)
    colour = np.full_like(c, p["colour"]); turn = np.zeros_like(c)
    for middle, width, more, by, lighter in p["hues"]:
        k = bump(h, middle, width) * strong
        colour = colour * (1 + more * k); turn += by * k; L = L + lighter * k
    if p["colour"] > 0:
        colour = 1 + (colour - 1) * (1 - .5 * skin); turn *= 1 - .8 * skin
    # An S around the middle, which ends exactly at black and white.
    k = p["contrast"]
    x = np.clip(L, 0, 1)
    if k >= 1:
        s = (k - 1) * 2.2
        x = x + s * x * (1 - x) * (x - .5) * 2
    else:
        x = .55 + (x - .55) * k + (1 - k) * .45 * x ** 3 - (1 - k) * .55 * (1 - x) ** 3
    x = x + p["bright"] * 4 * x * (1 - x)
    L2 = p["lift"] + x * (1 - p["lift"] - p["fade"])
    c2 = c * colour
    c2 = c2 / (1 + p["calm"] * np.maximum(c2 - .09, 0) / .15)
    h2 = np.radians(h + turn)
    a2, b2 = c2 * np.cos(h2), c2 * np.sin(h2)
    dark = np.clip(1 - L2 / .6, 0, 1) * np.clip(L2 / .12, 0, 1); bright = np.clip((L2 - .4) / .4, 0, 1) * np.clip((1 - L2) / .12, 0, 1)
    for (hue, much), w in ((p["low"], dark), (p["high"], bright)):
        a2 = a2 + much * w * math.cos(math.radians(hue)); b2 = b2 + much * w * math.sin(math.radians(hue))
    out = to_linear(np.stack([L2, a2, b2], -1))
    # Colours no screen can show lose some colour, not their hue.
    grey = to_linear(np.stack([L2, 0 * a2, 0 * b2], -1))
    over = np.where(out > 1, (1 - grey) / np.maximum(out - grey, 1e-6), 1); under = np.where(out < 0, grey / np.maximum(grey - out, 1e-6), 1)
    keep = np.clip(np.minimum(over, under).min(-1, keepdims=True), 0, 1)
    return np.clip(code(np.clip(grey + (out - grey) * keep, 0, 1)), 0, 1)


def table(p):
    v = np.linspace(0, 1, N)
    b, g, r = np.meshgrid(v, v, v, indexing="ij")
    return look(np.stack([r, g, b], -1), p)


def through(t, rgb):
    x = np.clip(rgb, 0, 1) * (N - 1); i = np.minimum(x.astype(int), N - 2); f = x - i
    out = 0
    for dz in (0, 1):
        for dy in (0, 1):
            for dx in (0, 1):
                w = np.abs(1 - dx - f[..., 0]) * np.abs(1 - dy - f[..., 1]) * np.abs(1 - dz - f[..., 2])
                out = out + w[..., None] * t[i[..., 2] + dz, i[..., 1] + dy, i[..., 0] + dx]
    return out


def check(name, t, p):
    ramp = np.linspace(0, 1, 256)
    g = through(t, np.repeat(ramp[:, None], 3, 1)); lab = to_lab(g)
    tint = np.hypot(lab[:, 1], lab[:, 2]).max()
    assert tint < .03, f"{name}: greys are tinted by {tint:.3f}"
    assert (np.diff(lab[:, 0]) > 0).all(), f"{name}: greys turn back"
    # A sky from light to deep blue, and one at dusk: no step may be much larger than its neighbours.
    for a, b in (((.80, .90, .98), (.20, .42, .78)), ((.98, .72, .50), (.28, .30, .55)), ((.10, .12, .22), (.01, .01, .04))):
        sky = to_lab(through(t, np.array(a) + ramp[:, None] * (np.array(b) - np.array(a))))
        step = np.linalg.norm(np.diff(sky, axis=0), axis=1)
        assert step.max() < 3.2 * np.median(step) + .002, f"{name}: a sky would show bands ({step.max():.4f} against {np.median(step):.4f})"
    for tone in ((.96, .82, .74), (.88, .68, .55), (.72, .50, .37), (.52, .34, .24), (.33, .21, .15)):
        was, now = to_lab(np.array(tone)), to_lab(through(t, np.array([tone]))[0])
        if p["colour"] == 0: continue
        turn = math.degrees(math.atan2(now[2], now[1]) - math.atan2(was[2], was[1])); more = math.hypot(now[1], now[2]) / math.hypot(was[1], was[2])
        assert abs(turn) < 14 and .55 < more < 1.35, f"{name}: skin {tone} turns {turn:.0f} degrees, colour x {more:.2f}"
        assert abs(now[0] - was[0]) < .075, f"{name}: skin {tone} changes brightness by {now[0] - was[0]:.3f}"


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "../app/src/main/assets/looks.bin")
    all_ = []
    for name, p in LOOKS.items():
        t = table(p); check(name, t, p); all_.append(np.round(t * 65535).astype("<u2"))
    np.stack(all_).tofile(out)
    print(len(all_), "Looks,", os.path.getsize(out), "bytes")
