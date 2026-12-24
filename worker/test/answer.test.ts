import assert from "node:assert/strict";
import { test } from "node:test";
import { readAnswer, type Idea, tipFits } from "../src/answer.ts";
import { findCrop } from "../src/crop.ts";
import { adjustments, looks } from "../src/look.ts";
import { jpegSize } from "../src/jpeg.ts";
import { good, idea, jpeg, withIdea } from "./fixtures.ts";

test("reads text, objects, and JSON wrapped in thoughts or a code block", () => {
  for (const raw of [good, JSON.stringify(good), "<think>{hm}</think>\n```json\n" + JSON.stringify(good) + "\n```"]) {
    const a = readAnswer(raw);
    assert.ok(a?.found);
    assert.equal(a.ideas[0]!.name, "Red cabin");
    assert.deepEqual(a.ideas[0]!.subject.box, idea.box);
  }
});

test("refuses answers that cannot be trusted", () => {
  const bad: unknown[] = [
    null, undefined, "", "sorry", "{", "[]", 7, {}, { ...good, found: "yes" }, { ...good, ideas: [] }, { ...good, ideas: null }, { ...good, ideas: [null, 4] },
    ...[[], [1, 2, 3], [500, 400, 300, 600], [300, 600, 500, 400], [300, 400, 300, 600], [0, 0, 1500, 900], [-300, 0, 500, 500], ["300", 400, 500, 600], [NaN, 1, 2, 3], null].map((box) => withIdea({ box })),
    withIdea({ placement: "middle" }), withIdea({ space: "" }), withIdea({ facing: "up" }), withIdea({ subject: " " }), withIdea({ subject: 4 }), withIdea({ kind: "ufo" }),
  ];
  for (const raw of bad) assert.equal(readAnswer(raw), null, JSON.stringify(raw));
});

test("a box slightly outside is pulled in", () => {
  const a = readAnswer(withIdea({ box: [-5, 0, 1010, 1000] }));
  assert.ok(a?.found);
  assert.deepEqual(a.ideas[0]!.subject.box, [0, 0, 1000, 1000]);
});

test("nothing found needs no box", () => {
  assert.deepEqual(readAnswer({ found: false, nothing_tip: "Turn on a light" }), { found: false, tip: "Turn on a light", scene: "" });
});

test("text for the screen is one clean, short line", () => {
  const a = readAnswer(withIdea({ subject: "a <b>very</b> long\nname for one thing", tip: "Go  to\u0000 the\u202e light" }));
  assert.ok(a?.found);
  assert.equal(a.ideas[0]!.name, "a b very /b");
  assert.equal(a.ideas[0]!.tip, "Go to the light");
  for (const tip of ["Visit https://bad.example now", "one two three four five six seven eight nine ten eleven", 5])
    assert.equal((readAnswer(withIdea({ tip })) as any).ideas[0].tip, "");
});

test("reads a JPEG's size and refuses anything else", () => {
  assert.deepEqual(jpegSize(jpeg(768, 1024)), { width: 768, height: 1024 });
  const cut = jpeg(768, 1024).slice(0, 12);
  for (const b of [new Uint8Array(), cut, new Uint8Array(500), new TextEncoder().encode("<svg></svg>"), jpeg(0, 10)]) assert.equal(jpegSize(b), null);
  // Random bytes after a real start must never loop or throw.
  for (let i = 0; i < 2000; i++) {
    const b = crypto.getRandomValues(new Uint8Array(300));
    b.set([0xff, 0xd8, 0xff]);
    jpegSize(b);
  }
});

test("up to three ideas, and a bad one does not spoil the rest", () => {
  const read = (ideas: unknown[]) => (readAnswer({ ...good, ideas }) as any).ideas.map((i: Idea) => i.name);
  const named = (subject: string, more = {}) => ({ ...idea, subject, ...more });
  assert.deepEqual(read(["A", "B", "C", "D"].map((n) => named(n))), ["A", "B", "C"]);
  assert.deepEqual(read([named("A", { box: [1] }), named("B")]), ["B"]);
  // A box round nearly everything means nothing, unless the shot is wide or it is all there is.
  const all = { box: [0, 10, 1000, 990] };
  assert.deepEqual(read([named("A", all), named("B")]), ["B"]);
  assert.deepEqual(read([named("A", { ...all, space: "wide" }), named("B")]), ["A", "B"]);
  assert.deepEqual(read([named("A", all)]), ["A"]);
});

test("a tip that contradicts its shot, or does the app's job, is dropped", () => {
  const fits = (tip: string, tip_kind = "light", more = {}, zoom = 1) => {
    const one = (readAnswer(withIdea({ tip, tip_kind, ...more })) as any).ideas[0] as Idea;
    return tipFits(one, findCrop(one.subject, 0.75, 0.75, { limit: zoom, photo: null, lens: null }));
  };
  const wide = { space: "wide" }, tight = { space: "tight" };
  assert.equal(fits("Step closer to the cabin", "distance", wide), false);
  assert.equal(fits("Take a step back", "distance", tight), false);
  assert.equal(fits("Move back a little", "distance", {}, 4), false);
  // The zoom already gets there.
  assert.equal(fits("Move closer to the cup", "distance", tight, 10), false);
  // The zoom cannot get there.
  assert.equal(fits("Move closer to the cup", "distance", tight, 1), true);
  for (const t of ["Zoom in on the cup", "Centre the red cabin", "Put it on the left third", "Point the phone left", "Straighten the horizon", "Hold phone level to keep horizon straight", "Level the phone to straighten the blue tiles"]) assert.equal(fits(t), false, t);
  for (const t of ["Wait for the cyclist to pass", "Lower the phone to eye level", "Lower the phone to table height", "Go in front of the bin", "Turn her closer to the window", "Soft window light, hold still"])
    assert.equal(fits(t, "light", wide), true, t);
  // An unknown kind of tip is not shown.
  assert.equal((readAnswer(withIdea({ tip_kind: "horoscope" })) as any).ideas[0].tip, "");
});

test("the Look: unknown names go, every number is held in bounds", () => {
  const read = (more: object) => (readAnswer({ ...good, ...more }) as any).look;
  assert.deepEqual(read({}), { look: "Chalk", strength: 50, adjust: good.adjust });
  assert.equal(read({ look: "night BUS " }).look, "Night bus");
  for (const look of ["Velvia", "", 5, null, "constructor", "none"]) assert.deepEqual([read({ look }).look, read({ look }).strength], ["none", 0]);
  for (const [given, got] of [[900, 100], [-4, 0], ["70", 50], [NaN, 50], [Infinity, 100], [undefined, 50], [66.6, 67]]) assert.equal(read({ strength: given }).strength, got);
  const wild = read({ adjust: { exposure: 1e9, contrast: -99, highlights: "x", shadows: null, warmth: 30.4, extra: 5 } }).adjust;
  assert.deepEqual(wild, { exposure: 30, contrast: -30, highlights: 0, shadows: 0, warmth: 30, saturation: 0 });
  for (const adjust of [undefined, null, 7, [1, 2]]) assert.deepEqual(Object.keys(read({ adjust }).adjust), [...adjustments]);
  // Colour changes mean nothing in black and white.
  assert.equal(read({ look: "Pepper", adjust: { warmth: 20 } }).adjust.warmth, 0);
  assert.equal(Object.keys(looks).length, 10);
});

test("with people the skin stays natural, however the model says so", () => {
  const loud = { look: "Neon", strength: 100, adjust: { exposure: 20, warmth: 30, saturation: -30 } };
  for (const a of [{ ...good, ...loud, people: true }, { ...withIdea({ kind: "person" }), ...loud }, { ...withIdea({ kind: "group" }), ...loud }]) {
    const { look } = readAnswer(a) as any;
    assert.deepEqual([look.look, look.strength, look.adjust.exposure, look.adjust.warmth, look.adjust.saturation], ["none", 0, 20, 10, -10]);
  }
  assert.equal((readAnswer({ ...good, ...loud, look: "Brass", people: true }) as any).look.strength, 60);
});

test("Groq's boxes, measured on the longer side, land on the subject. These are its real answers", () => {
  const box = (raw: number[], shape: number | null) => (readAnswer(withIdea({ box: raw }), shape) as any).ideas[0].subject.box.map(Math.round);
  // The red wall was at x 574 to 928 in the tall picture, and y 417 to 864 in the wide one.
  assert.deepEqual(box([250, 470, 430, 660], 470 / 1024), [545, 470, 937, 660]);
  assert.deepEqual(box([330, 150, 560, 400], 1024 / 470), [330, 327, 560, 871]);
  assert.deepEqual(box([340, 320, 580, 560], 1), [340, 320, 580, 560]);
  // Clearly not measured that way: left alone.
  assert.deepEqual(box([600, 470, 930, 660], 470 / 1024), [600, 470, 930, 660]);
  assert.deepEqual(box([250, 470, 430, 660], null), [250, 470, 430, 660]);
});
