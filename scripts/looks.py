#!/usr/bin/env python3
"""Makes our 50 Looks as 3D colour tables: app/src/main/assets/looks.bin. Needs numpy, and Pillow to compare them on pictures.

Use: looks.py [folder of test pictures]. With pictures it also measures how different every two Looks are, and stops if a pair is too alike.

Every Look is a few numbers of our own, below. No table was downloaded and no film was copied.
File: for each Look, group after group, in the order of LOOKS, 17 x 17 x 17 colours (red changes fastest), three 16 bit numbers each, little endian.
Checks at the end stop the script if greys get dirty, a smooth sky would break into bands, or skin changes its hue.
"""
import math, os, sys
import numpy as np

N = 17
# contrast: 1 leaves it. lift: how light black gets. fade: how much white is held back. bright: middle tones.
# colour: saturation. calm: how much strong colours are held back. low / high: tint of shadows and lights as (hue in degrees, amount).
# hues: (middle, width, more colour, turn in degrees, lighter) for one part of the colour circle. Red 29, yellow 110, green 142, blue 264.
# Five for each group, and the app shows them in this order.
LOOKS = {
    "People": {
        "Verandah": dict(contrast=.946, lift=.065, fade=.055, bright=.032, colour=1.185, calm=.2, low=(37, .026), high=(57, .016), hues=[(142, 40, -.1, -21, .03), (255, 45, -.04, 1, .044), (55, 30, -.14, -7, .05)]),
        "Muslin": dict(contrast=.78, lift=.1, fade=.034, bright=.013, colour=.63, calm=.35, low=(61, .017), high=(340, .01), hues=[(142, 50, -.61, 9, .024), (255, 50, -.17, 0, .024)]),
        "Courtyard": dict(contrast=1.33, lift=0, fade=0, bright=.001, colour=.687, calm=.3, low=(95, .007), high=(30, .012), hues=[(142, 50, -.48, -16, -.064), (255, 50, -.54, -1, -.069)]),
        "Window seat": dict(contrast=.797, lift=.06, fade=.046, bright=.022, colour=.98, calm=.2, low=(254, .027), high=(250, .021), hues=[(255, 50, .45, 1, -.01), (142, 50, -.29, 30, .012)]),
        "Sari": dict(contrast=1, lift=.019, fade=.06, bright=-.002, colour=1.287, calm=.15, low=(340, .016), high=(85, .009), hues=[(5, 40, .45, 6, -.033), (320, 45, .41, 2, -.031), (142, 40, .13, 11, -.056)]),
    },
    "Food": {
        "Kulfi": dict(contrast=.973, lift=.047, fade=0, bright=.052, colour=.784, calm=.3, low=(345, .017), high=(61, 0), hues=[(142, 45, -.31, -11, .018), (255, 45, -.3, -12, .065), (10, 30, .07, 3, -.03)]),
        "Tiffin": dict(contrast=1.033, lift=.008, fade=.015, bright=.041, colour=1.164, calm=.2, low=(89, .007), high=(128, .019), hues=[(45, 35, .39, 2, .058), (110, 35, .35, -8, .06), (255, 50, -.29, -5, -.04)]),
        "Basil": dict(contrast=1.19, lift=0, fade=.014, bright=.065, colour=1.059, calm=.15, low=(144, .02), high=(129, .001), hues=[(135, 45, .59, 18, -.012), (100, 25, .12, 11, -.016)]),
        "Jaggery": dict(contrast=1.104, lift=.014, fade=.07, bright=-.051, colour=.86, calm=.3, low=(30, .027), high=(72, .022), hues=[(142, 45, -.49, -32, -.059), (255, 50, -.5, 13, -.056)]),
        "Lime soda": dict(contrast=1.1, lift=.047, fade=.03, bright=.071, colour=1.328, calm=.2, low=(202, .013), high=(190, .017), hues=[(110, 40, .53, 22, .045), (142, 40, .44, -3, .07), (240, 40, .3, -7, .022)]),
    },
    "Nature": {
        "Monsoon": dict(contrast=1.194, lift=.007, fade=.059, bright=-.003, colour=.782, calm=.2, low=(236, .022), high=(227, .015), hues=[(135, 45, .12, 16, -.045), (100, 30, -.15, 11, .002), (255, 40, .02, -18, -.002)]),
        "Fern": dict(contrast=1.274, lift=.075, fade=0, bright=-.056, colour=.853, calm=.2, low=(157, .022), high=(126, .012), hues=[(142, 45, .06, 9, -.085), (105, 30, -.12, 26, -.072), (255, 45, -.42, -22, -.001)]),
        "Paddy": dict(contrast=1.17, lift=.008, fade=.011, bright=.013, colour=1.243, calm=.2, low=(102, .018), high=(112, .023), hues=[(142, 45, .37, -12, .066), (110, 30, .48, -7, .07), (255, 45, .2, -3, .05)]),
        "Backwater": dict(contrast=.949, lift=.064, fade=.059, bright=-.023, colour=.972, calm=.2, low=(194, .031), high=(219, .022), hues=[(142, 45, .18, 39, -.018), (250, 45, .22, -39, .015)]),
        "Dry grass": dict(contrast=.817, lift=.053, fade=.069, bright=-.042, colour=.712, calm=.3, low=(98, .019), high=(87, .026), hues=[(142, 45, -.26, -37, .01), (110, 30, -.11, -26, -.008), (255, 45, -.68, -18, .012)]),
    },
    "Night": {
        "Night bus": dict(contrast=1.251, lift=.007, fade=.006, bright=.003, colour=1.13, calm=.1, low=(261, .025), high=(227, .011), hues=[(255, 45, .33, -9, -.008), (142, 40, -.33, 7, .001), (85, 30, -.05, -17, -.036)]),
        "Lantern": dict(contrast=.995, lift=.055, fade=0, bright=.028, colour=1.05, calm=.2, low=(262, .029), high=(36, .028), hues=[(65, 40, .17, -18, .048), (255, 45, .04, 13, -.08)]),
        "Midnight": dict(contrast=1.305, lift=0, fade=.001, bright=-.035, colour=.812, calm=.2, low=(260, .014), high=(238, .017), hues=[(255, 45, .25, 2, -.064), (142, 45, -.36, 6, -.069)]),
        "Moth": dict(contrast=.841, lift=.089, fade=.015, bright=-.053, colour=.899, calm=.25, low=(318, .031), high=(305, .011), hues=[(255, 45, .2, 40, -.039), (142, 45, -.72, 1, -.001)]),
        "Petrol": dict(contrast=1.095, lift=.07, fade=.009, bright=-.07, colour=.921, calm=.2, low=(176, .03), high=(113, .017), hues=[(255, 50, .13, -50, -.049), (50, 35, .47, -2, -.03)]),
    },
    "City": {
        "Tarmac": dict(contrast=1.142, lift=.009, fade=.037, bright=-.06, colour=.437, calm=.15, low=(251, .006), high=(135, .003), hues=[(40, 30, .25, 2, .015)]),
        "Concrete": dict(contrast=.957, lift=.02, fade=.027, bright=.024, colour=.441, calm=.2, low=(260, .005), high=(274, .007), hues=[(255, 45, .03, 1, -.026)]),
        "Rickshaw": dict(contrast=1.289, lift=0, fade=.003, bright=.024, colour=.811, calm=.1, low=(162, .012), high=(117, .019), hues=[(95, 35, .69, -9, .025), (145, 35, .39, 4, .004), (255, 45, -.57, -13, .026)]),
        "Flyover": dict(contrast=1.236, lift=0, fade=.033, bright=-.05, colour=.957, calm=.15, low=(206, .028), high=(66, .023), hues=[(50, 35, .27, 10, .048), (250, 50, -.24, -36, .03), (142, 40, -.52, 27, .006)]),
        "Rooftop": dict(contrast=.932, lift=.017, fade=0, bright=.031, colour=.547, calm=.25, low=(267, .015), high=(86, .028), hues=[(255, 50, -.11, -14, .049), (142, 45, -.38, 6, .047)]),
    },
    "Film": {
        "Chalk": dict(contrast=.926, lift=.013, fade=.027, bright=-.02, colour=.552, calm=.25, low=(268, .015), high=(53, .016), hues=[(142, 45, -.23, -8, .021), (255, 45, -.21, 5, .063)]),
        "Matinee": dict(contrast=.857, lift=.118, fade=.08, bright=-.037, colour=.935, calm=.3, low=(39, .023), high=(91, .02), hues=[(255, 45, -.49, -41, -.008), (142, 45, -.11, -19, .004)]),
        "Postcard": dict(contrast=.986, lift=.036, fade=.082, bright=.048, colour=1.017, calm=.3, low=(197, .028), high=(100, .019), hues=[(255, 50, .27, -39, .019), (142, 45, .15, 7, -.012), (20, 35, .03, 5, .01)]),
        "Shoebox": dict(contrast=.78, lift=.086, fade=.059, bright=.003, colour=.608, calm=.3, low=(332, .027), high=(39, .028), hues=[(142, 50, -.51, -13, .015), (255, 45, -.29, 35, .005)]),
        "Cassette": dict(contrast=.972, lift=.022, fade=.08, bright=-.036, colour=1.17, calm=.3, low=(147, .032), high=(15, .009), hues=[(255, 45, -.54, -38, -.041), (30, 35, .46, 5, .04)]),
    },
    "Warm": {
        "Brass": dict(contrast=1.142, lift=.017, fade=.001, bright=.023, colour=.938, calm=.2, low=(48, .006), high=(46, .029), hues=[(95, 40, -.01, -8, .014), (142, 40, -.36, -21, -.034), (255, 50, -.56, 1, -.055)]),
        "Marigold": dict(contrast=1.176, lift=0, fade=.013, bright=-.011, colour=1.085, calm=.15, low=(65, .027), high=(64, .028), hues=[(70, 40, .17, -21, .062), (142, 40, -.14, -37, .014), (255, 50, -.24, 7, .026)]),
        "Terracotta": dict(contrast=1.124, lift=.009, fade=.014, bright=-.03, colour=.858, calm=.25, low=(30, .025), high=(25, .025), hues=[(45, 40, .13, 0, -.035), (142, 50, -.69, -27, -.005), (255, 50, -.52, 8, -.01)]),
        "Honey": dict(contrast=1.065, lift=.005, fade=0, bright=.07, colour=1.093, calm=.3, low=(80, .023), high=(90, .028), hues=[(100, 40, .09, -11, .051), (255, 50, -.7, -13, .013)]),
        "Ember": dict(contrast=1.301, lift=.003, fade=.019, bright=-.041, colour=1.128, calm=.2, low=(26, .028), high=(49, .022), hues=[(35, 35, -.05, -9, .04), (142, 45, -.57, -21, -.04), (255, 50, -.42, 24, -.094)]),
    },
    "Cool": {
        "Glacier": dict(contrast=1.093, lift=0, fade=0, bright=.068, colour=.933, calm=.2, low=(257, .024), high=(230, .028), hues=[(250, 50, .42, -1, .04), (100, 40, -.58, 22, .042), (142, 40, -.5, 16, .04)]),
        "First light": dict(contrast=.92, lift=.042, fade=.003, bright=-.006, colour=.979, calm=.3, low=(292, .029), high=(13, .029), hues=[(255, 50, .02, 30, .08), (142, 45, -.46, 15, .054)]),
        "Inkwash": dict(contrast=1.028, lift=.047, fade=.066, bright=-.051, colour=.627, calm=.2, low=(262, .025), high=(261, .012), hues=[(255, 50, .43, 4, -.057)]),
        "Mint": dict(contrast=.9, lift=.011, fade=.05, bright=.078, colour=.992, calm=.25, low=(157, .032), high=(195, .015), hues=[(142, 45, .24, 30, .062), (255, 50, .11, -43, .011)]),
        "Harbour": dict(contrast=1.137, lift=.009, fade=.005, bright=.026, colour=.726, calm=.15, low=(225, .028), high=(210, .019), hues=[(240, 50, .37, -17, -.037), (90, 45, -.62, -5, .027)]),
    },
    "Vivid": {
        "Neon": dict(contrast=1.094, lift=0, fade=.048, bright=-.038, colour=1.346, calm=.45, low=(284, .019), high=(202, .012), hues=[(340, 40, .03, -5, .003), (200, 35, .14, 0, 0)]),
        "Festival": dict(contrast=1.341, lift=0, fade=0, bright=-.03, colour=1.341, calm=.25, low=(340, .005), high=(97, .014), hues=[(30, 35, .22, 2, .003), (100, 35, .38, 6, .039), (142, 40, .01, -8, .014)]),
        "Kite": dict(contrast=1.038, lift=.016, fade=0, bright=.02, colour=1.237, calm=.15, low=(236, .017), high=(253, .022), hues=[(250, 45, .68, 5, .003), (25, 30, .5, -20, .025)]),
        "Parrot": dict(contrast=1.165, lift=0, fade=.01, bright=-.017, colour=1.302, calm=.15, low=(160, .019), high=(150, .015), hues=[(142, 45, .68, 11, .012), (100, 30, .52, 6, .011), (255, 45, .3, -18, -.056)]),
        "Jelly": dict(contrast=1.119, lift=.04, fade=0, bright=.049, colour=1.235, calm=.25, low=(335, .022), high=(335, .022), hues=[(350, 45, .39, 1, .03), (290, 45, .4, 14, .029), (255, 40, .27, 25, .032)]),
    },
    "Black and white": {
        "Pepper": dict(contrast=1.278, lift=0, fade=0, bright=.001, colour=0, calm=0, low=(0, 0), high=(0, 0), hues=[(40, 35, 0, 0, .025), (255, 45, 0, 0, -.06)]),
        "Slate": dict(contrast=.976, lift=.025, fade=.03, bright=-.008, colour=0, calm=0, low=(250, .011), high=(210, .001), hues=[(40, 35, 0, 0, .02)]),
        "Charcoal": dict(contrast=1.2, lift=0, fade=.12, bright=-.07, colour=0, calm=0, low=(0, 0), high=(0, 0), hues=[(255, 45, 0, 0, -.05), (142, 45, 0, 0, -.03)]),
        "Frostwork": dict(contrast=.86, lift=.05, fade=0, bright=.1, colour=0, calm=0, low=(0, 0), high=(0, 0), hues=[(40, 40, 0, 0, .04), (142, 45, 0, 0, .04)]),
        "Old letter": dict(contrast=.967, lift=.073, fade=.047, bright=.016, colour=0, calm=0, low=(61, .026), high=(80, .027), hues=[(40, 35, 0, 0, .012)]),
    },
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


def pictures(folder, side=48):
    from PIL import Image
    names = sorted(n for n in os.listdir(folder) if n.lower().endswith((".jpg", ".png")))
    return np.concatenate([np.asarray(Image.open(os.path.join(folder, n)).convert("RGB").resize((side, side), Image.BOX), dtype=np.float64).reshape(1, -1, 3) / 255 for n in names])


# How far two Looks have to be apart: the average distance of the same spot in both, over all pictures, in hundredths of OKLab.
# About 2 is what an eye just sees side by side.
APART = 3.0


def distances(tables, pics):
    seen = [to_lab(through(t, pics)).astype(np.float32) for t in tables]
    d = np.zeros((len(seen), len(seen)))
    for i in range(len(seen)):
        for j in range(i):
            d[i, j] = d[j, i] = 100 * np.sqrt(((seen[i] - seen[j]) ** 2).sum(-1)).mean()
    return d


if __name__ == "__main__":
    out = os.path.join(os.path.dirname(__file__), "../app/src/main/assets/looks.bin")
    names = [n for g in LOOKS.values() for n in g]
    tables = []; wrong = []
    for group in LOOKS.values():
        for name, p in group.items():
            t = table(p); tables.append(t)
            try: check(name, t, p)
            except AssertionError as e: wrong.append(str(e))
    assert len(names) == len(set(names)) == 50 and all(len(g) == 5 for g in LOOKS.values())
    if len(sys.argv) > 1:
        pics = pictures(sys.argv[1])
        d = distances(tables + [table(dict(contrast=1, lift=0, fade=0, bright=0, colour=1, calm=0, low=(0, 0), high=(0, 0), hues=[]))], pics)
        pairs = sorted((d[i, j], names[j], (names + ["No Look"])[i]) for i in range(len(d)) for j in range(i))
        print(len(pics), "pictures,", len(pairs), "pairs. Closest:", ", ".join(f"{a} and {b} {v:.1f}" for v, a, b in pairs[:14]))
        print("median", round(float(np.median([p[0] for p in pairs])), 1))
        wrong += [f"{a} and {b} are too alike: {v:.2f}" for v, a, b in pairs if v < APART]
    if wrong: sys.exit("\n".join(wrong))
    np.stack([np.round(t * 65535).astype("<u2") for t in tables]).tofile(out)
    print(len(tables), "Looks,", os.path.getsize(out), "bytes")
