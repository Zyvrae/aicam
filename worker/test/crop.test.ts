import assert from "node:assert/strict";
import { test } from "node:test";
import { type Crop, facings, findCrop, kinds, overlap, placements, type Reach, spaces, type Subject } from "../src/crop.ts";

const subject = (box: Subject["box"], more: Partial<Subject> = {}): Subject =>
  ({ kind: "thing", box, placement: "centre", space: "medium", facing: "none", ...more });
/** A zoom set by the user. */
const set = (limit: number): Reach => ({ limit, photo: null, lens: null });
const auto = (photo: number | null, lens: Reach["lens"] = null): Reach => ({ limit: null, photo, lens });
const near = (a: number, b: number, by = 0.002) => assert.ok(Math.abs(a - b) <= by, `${a} is not ${b}`);
/** Where the subject's middle sits in the crop, 0 to 1. */
const seat = (s: Subject, c: Crop) => ({
  x: ((s.box[0] + s.box[2]) / 2000 - c.x) / c.width,
  y: ((s.box[1] + s.box[3]) / 2000 - c.y) / c.height,
});

test("each amount of space fills the crop by its share, on the side that fits worst", () => {
  for (const [space, share] of [["tight", 0.7], ["medium", 0.5], ["wide", 0.3]] as const) {
    const tall = findCrop(subject([450, 400, 500, 550], { space }), 0.75, 0.75, set(20));
    near(0.15 / tall.crop.height, share);
    const flat = findCrop(subject([400, 500, 550, 550], { space }), 0.75, 0.75, set(20));
    near(0.15 / flat.crop.width, share);
  }
});

test("every placement puts the subject on its third", () => {
  const seats = { centre: [0.5, 0.5], left_third: [1 / 3, 0.5], right_third: [2 / 3, 0.5], upper_third: [0.5, 1 / 3], lower_third: [0.5, 2 / 3] };
  for (const placement of placements) {
    const s = subject([450, 450, 550, 550], { placement });
    const at = seat(s, findCrop(s, 0.75, 0.75, set(10)).crop);
    near(at.x, seats[placement][0]!);
    near(at.y, seats[placement][1]!);
  }
});

test("there is more room on the side it faces, whatever third was asked for", () => {
  for (const placement of placements) {
    const left = subject([450, 450, 550, 550], { placement, facing: "left" });
    assert.ok(seat(left, findCrop(left, 0.75, 0.75, set(10)).crop).x > 0.55, placement);
    const right = subject([450, 450, 550, 550], { placement, facing: "right" });
    assert.ok(seat(right, findCrop(right, 0.75, 0.75, set(10)).crop).x < 0.45, placement);
  }
});

test("a tall subject on the upper third keeps room above its head", () => {
  const s = subject([400, 300, 600, 700], { space: "tight", placement: "upper_third" });
  const { crop } = findCrop(s, 0.75, 0.75, set(10));
  assert.ok((0.3 - crop.y) / crop.height >= 0.079);
});

test("zoom stops at the limit, and the crop stays wider", () => {
  const tiny = subject([500, 500, 510, 512], { space: "tight" });
  assert.equal(findCrop(tiny, 0.75, 0.75, set(2)).zoom, 2);
  near(findCrop(tiny, 0.75, 0.75, set(2)).crop.width, 0.5);
  assert.equal(findCrop(tiny, 0.75, 0.75, set(1)).zoom, 1);
});

test("someone cut off by the foot of the view is not followed downwards", () => {
  const { crop } = findCrop(subject([350, 550, 650, 1000]), 0.75, 0.75, set(2));
  assert.ok(crop.y + crop.height <= 1.0001);
});

test("already good: nearly the current view, and only then", () => {
  assert.equal(findCrop(subject([200, 250, 800, 800], { space: "tight" }), 0.75, 0.75, set(2)).alreadyGood, true);
  assert.equal(findCrop(subject([200, 250, 800, 800], { space: "tight", placement: "left_third" }), 0.75, 0.75, set(2)).alreadyGood, false);
  assert.equal(findCrop(subject([50, 220, 630, 800], { space: "tight", placement: "left_third" }), 0.75, 0.75, set(2)).alreadyGood, true);
  assert.equal(findCrop(subject([100, 100, 200, 250]), 0.75, 0.75, set(2)).alreadyGood, false);
  assert.equal(findCrop(subject([450, 420, 550, 550]), 0.75, 0.75, set(4)).alreadyGood, false);
  // Nothing to zoom into, but the subject belongs elsewhere.
  assert.equal(findCrop(subject([700, 400, 900, 600]), 0.75, 0.75, set(1)).alreadyGood, false);
});

test("a picture that is not the finder's shape still gives a crop of that shape", () => {
  const { crop } = findCrop(subject([400, 400, 600, 600]), 1.5, 0.75, set(2));
  near((crop.width * 1.5) / crop.height, 0.75);
});

test("the rules hold for every box, setting, shape and zoom", () => {
  const edges = [0, 40, 330, 500, 700, 990, 1000];
  let n = 0;
  for (const shape of [0.5625, 0.75, 1, 1.3333, 1.7778]) for (const zoom of [1, 2, 8])
    for (const placement of placements) for (const space of spaces) for (const facing of facings)
      for (const x1 of edges) for (const x2 of edges) for (const y1 of edges) for (const y2 of edges) {
        if (x2 <= x1 || y2 <= y1) continue;
        n++;
        const s: Subject = { kind: kinds[n % kinds.length]!, box: [x1, y1, x2, y2], placement, space, facing };
        const { crop: c, zoom: z } = findCrop(s, shape, shape, set(zoom));
        const say = () => JSON.stringify({ s, shape, zoom, c });
        const e = 0.0003;
        // The finder's shape: in picture units that means equal sides.
        assert.ok(Math.abs(c.width - c.height) < e, say());
        assert.ok(z >= 1 && z <= zoom + e && c.width <= 1 + e, say());
        // Never cuts the subject.
        assert.ok(c.x <= x1 / 1000 + e && c.y <= y1 / 1000 + e, say());
        assert.ok(c.x + c.width >= x2 / 1000 - e && c.y + c.height >= y2 / 1000 - e, say());
        // The middle is at most a little outside the picture.
        for (const m of [c.x + c.width / 2, c.y + c.height / 2]) assert.ok(m >= -0.1 - e && m <= 1.1 + e, say());
        // Half way there, the finder still shows the whole subject.
        const hx = c.x / 2, hy = c.y / 2, hs = (1 + c.width) / 2;
        assert.ok(hx <= x1 / 1000 + e && hy <= y1 / 1000 + e && hx + hs >= x2 / 1000 - e && hy + hs >= y2 / 1000 - e, say());
      }
  assert.ok(n > 50_000);
});

test("auto zoom goes as close as the shot needs while about 3 megapixels stay", () => {
  const small = subject([480, 480, 520, 520], { space: "tight" });
  for (const [mp, most] of [[2, 1], [3, 1], [12, 2], [27, 3], [48, 4], [200, 8.165]] as const) {
    const shot = findCrop(small, 0.75, 0.75, auto(mp * 1e6));
    near(shot.zoom, most);
    if (mp >= 3) assert.ok(shot.megapixels! >= 2.9, `${mp}`);
    assert.equal(shot.stoppedShort, true);
  }
  // Never closer than the shot needs, however big the photo.
  const larger = findCrop(subject([350, 350, 650, 650], { space: "tight" }), 0.75, 0.75, auto(200e6));
  near(larger.zoom, 0.7 / 0.3);
  assert.equal(larger.stoppedShort, false);
  // Nothing known about the camera: 2x at most, and no made-up megapixels.
  const unknown = findCrop(small, 0.75, 0.75, auto(null));
  assert.deepEqual([unknown.zoom, unknown.megapixels], [2, null]);
});

test("the zoom the user set is the limit, whatever is left of the photo", () => {
  const shot = findCrop(subject([490, 490, 510, 510]), 0.75, 0.75, { limit: 4, photo: 12e6, lens: null });
  assert.deepEqual([shot.zoom, shot.megapixels], [4, 0.8]);
});

test("a real longer lens gives more, and is used only when the shot wants it", () => {
  const lens = { zoom: 3, pixels: 12e6 };
  const at = (size: number) => findCrop(subject([500 - size, 500 - size, 500 + size, 500 + size], { space: "tight" }), 0.75, 0.75, auto(12e6, lens));
  const tiny = at(20);
  near(tiny.zoom, 6);
  assert.equal(tiny.megapixels, 3);
  const exact = at(0.7 / 3 * 500);
  near(exact.zoom, 3, 0.01);
  assert.ok(exact.megapixels! > 11);
  // Wants 2.5x: between the lenses it stays wider.
  near(at(0.7 / 2.5 * 500).zoom, 2);
  // A longer lens too small for a good photo is no help.
  near(findCrop(subject([480, 480, 520, 520]), 0.75, 0.75, auto(12e6, { zoom: 3, pixels: 2e6 })).zoom, 2);
});

test("what is framed decides how close: food fills it, people have air, views stay wide", () => {
  const box: Subject["box"] = [350, 350, 650, 650];
  const zoom = (kind: Subject["kind"], space: Subject["space"] = "medium", b = box) => findCrop(subject(b, { kind, space }), 0.75, 0.75, auto(48e6)).zoom;
  assert.ok(zoom("food") > zoom("thing") && zoom("thing") > zoom("person"));
  assert.ok(0.3 * zoom("person", "tight") < 0.6);
  assert.equal(zoom("place", "wide"), 1);
  // Already large enough: the view is kept, not nudged closer.
  assert.equal(zoom("person", "medium", [300, 200, 700, 600]), 1);
  assert.ok(zoom("thing", "medium", [470, 470, 530, 530]) >= 4);
});

test("overlap tells the same photo from another", () => {
  const c = { x: 0, y: 0, width: 0.5, height: 0.5 };
  assert.equal(overlap(c, c), 1);
  assert.equal(overlap(c, { ...c, x: 0.5 }), 0);
  near(overlap(c, { x: 0, y: 0, width: 1, height: 1 }), 0.25);
});

test("the crop never shows what lies outside the picture, unless zoom is off", () => {
  for (const kind of kinds) for (const space of spaces) for (const placement of placements)
    for (const box of [[0, 0, 80, 90], [900, 850, 1000, 1000], [0, 300, 300, 900], [600, 0, 1000, 400]] as Subject["box"][]) {
      const s = subject(box, { kind, space, placement });
      const { crop: c } = findCrop(s, 0.75, 0.75, auto(12e6));
      assert.ok(c.x >= -1e-4 && c.y >= -1e-4 && c.x + c.width <= 1.0001 && c.y + c.height <= 1.0001, JSON.stringify({ s, c }));
    }
  // With zoom off, turning the phone is all that is left.
  assert.ok(findCrop(subject([800, 400, 1000, 600]), 0.75, 0.75, set(1)).crop.x > 0.2);
});

test("a large subject in the wrong place gets a small zoom to put it right", () => {
  const s = subject([500, 200, 980, 700]);
  const shot = findCrop(s, 0.75, 0.75, auto(12e6));
  assert.ok(shot.zoom > 1.1 && shot.zoom <= 1.35, `${shot.zoom}`);
  assert.equal(shot.alreadyGood, false);
  // One that fills the view already is left alone, and so is a wide view.
  assert.equal(findCrop(subject([100, 100, 1000, 900]), 0.75, 0.75, auto(12e6)).zoom, 1);
  assert.equal(findCrop(subject([500, 200, 980, 700], { kind: "place", space: "wide" }), 0.75, 0.75, auto(12e6)).zoom, 1);
});
