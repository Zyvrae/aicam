import assert from "node:assert/strict";
import { test } from "node:test";
import { type Crop, facings, findCrop, placements, spaces, type Subject } from "../src/crop.ts";

const subject = (box: Subject["box"], more: Partial<Subject> = {}): Subject =>
  ({ box, placement: "centre", space: "medium", facing: "none", ...more });
const near = (a: number, b: number, by = 0.002) => assert.ok(Math.abs(a - b) <= by, `${a} is not ${b}`);
/** Where the subject's middle sits in the crop, 0 to 1. */
const seat = (s: Subject, c: Crop) => ({
  x: ((s.box[0] + s.box[2]) / 2000 - c.x) / c.width,
  y: ((s.box[1] + s.box[3]) / 2000 - c.y) / c.height,
});

test("each amount of space fills the crop by its share, on the side that fits worst", () => {
  for (const [space, share] of [["tight", 0.6], ["medium", 0.4], ["wide", 0.25]] as const) {
    const tall = findCrop(subject([450, 400, 500, 550], { space }), 0.75, 0.75, 20);
    near(0.15 / tall.crop.height, share);
    const flat = findCrop(subject([400, 500, 550, 550], { space }), 0.75, 0.75, 20);
    near(0.15 / flat.crop.width, share);
  }
});

test("every placement puts the subject on its third", () => {
  const seats = { centre: [0.5, 0.5], left_third: [1 / 3, 0.5], right_third: [2 / 3, 0.5], upper_third: [0.5, 1 / 3], lower_third: [0.5, 2 / 3] };
  for (const placement of placements) {
    const s = subject([450, 450, 550, 550], { placement });
    const at = seat(s, findCrop(s, 0.75, 0.75, 10).crop);
    near(at.x, seats[placement][0]!);
    near(at.y, seats[placement][1]!);
  }
});

test("there is more room on the side it faces, whatever third was asked for", () => {
  for (const placement of placements) {
    const left = subject([450, 450, 550, 550], { placement, facing: "left" });
    assert.ok(seat(left, findCrop(left, 0.75, 0.75, 10).crop).x > 0.55, placement);
    const right = subject([450, 450, 550, 550], { placement, facing: "right" });
    assert.ok(seat(right, findCrop(right, 0.75, 0.75, 10).crop).x < 0.45, placement);
  }
});

test("a tall subject on the upper third keeps room above its head", () => {
  const s = subject([400, 300, 600, 700], { space: "tight", placement: "upper_third" });
  const { crop } = findCrop(s, 0.75, 0.75, 10);
  assert.ok((0.3 - crop.y) / crop.height >= 0.079);
});

test("zoom stops at the limit, and the crop stays wider", () => {
  const tiny = subject([500, 500, 510, 512], { space: "tight" });
  assert.equal(findCrop(tiny, 0.75, 0.75, 2).zoom, 2);
  near(findCrop(tiny, 0.75, 0.75, 2).crop.width, 0.5);
  assert.equal(findCrop(tiny, 0.75, 0.75, 1).zoom, 1);
});

test("someone cut off by the foot of the view is not followed downwards", () => {
  const { crop } = findCrop(subject([350, 550, 650, 1000]), 0.75, 0.75, 2);
  assert.ok(crop.y + crop.height <= 1.0001);
});

test("already good: nearly the current view, and only then", () => {
  assert.equal(findCrop(subject([200, 250, 800, 800], { space: "tight" }), 0.75, 0.75, 2).alreadyGood, true);
  assert.equal(findCrop(subject([200, 250, 800, 800], { space: "tight", placement: "left_third" }), 0.75, 0.75, 2).alreadyGood, false);
  assert.equal(findCrop(subject([50, 220, 630, 800], { space: "tight", placement: "left_third" }), 0.75, 0.75, 2).alreadyGood, true);
  assert.equal(findCrop(subject([100, 100, 200, 250]), 0.75, 0.75, 2).alreadyGood, false);
  assert.equal(findCrop(subject([450, 420, 550, 550]), 0.75, 0.75, 4).alreadyGood, false);
  // Nothing to zoom into, but the subject belongs elsewhere.
  assert.equal(findCrop(subject([700, 400, 900, 600]), 0.75, 0.75, 1).alreadyGood, false);
});

test("a picture that is not the finder's shape still gives a crop of that shape", () => {
  const { crop } = findCrop(subject([400, 400, 600, 600]), 1.5, 0.75, 2);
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
        const s: Subject = { box: [x1, y1, x2, y2], placement, space, facing };
        const { crop: c, zoom: z } = findCrop(s, shape, shape, zoom);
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
