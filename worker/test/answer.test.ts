import assert from "node:assert/strict";
import { test } from "node:test";
import { readAnswer } from "../src/answer.ts";
import { jpegSize } from "../src/jpeg.ts";
import { good, jpeg } from "./fixtures.ts";

test("reads text, objects, and JSON wrapped in thoughts or a code block", () => {
  for (const raw of [good, JSON.stringify(good), "<think>{hm}</think>\n```json\n" + JSON.stringify(good) + "\n```"]) {
    const a = readAnswer(raw);
    assert.ok(a?.found);
    assert.equal(a.name, "Red cabin");
    assert.deepEqual(a.subject.box, [300, 400, 500, 600]);
  }
});

test("refuses answers that cannot be trusted", () => {
  const bad: unknown[] = [
    null, undefined, "", "sorry", "{", "[]", 7, {}, { ...good, found: "yes" },
    ...[[], [1, 2, 3], [500, 400, 300, 600], [300, 600, 500, 400], [300, 400, 300, 600], [0, 0, 1500, 900], [-300, 0, 500, 500], ["300", 400, 500, 600], [NaN, 1, 2, 3], null].map((box) => ({ ...good, box })),
    { ...good, placement: "middle" }, { ...good, space: "" }, { ...good, facing: "up" }, { ...good, subject: " " }, { ...good, subject: 4 },
  ];
  for (const raw of bad) assert.equal(readAnswer(raw), null, JSON.stringify(raw));
});

test("a box slightly outside is pulled in", () => {
  const a = readAnswer({ ...good, box: [-5, 0, 1010, 1000] });
  assert.ok(a?.found);
  assert.deepEqual(a.subject.box, [0, 0, 1000, 1000]);
});

test("nothing found needs no box", () => {
  assert.deepEqual(readAnswer({ found: false, tip: "Turn on a light" }), { found: false, tip: "Turn on a light" });
});

test("text for the screen is one clean, short line", () => {
  const a = readAnswer({ ...good, subject: "a <b>very</b> long\nname for one thing", tip: "Go  to\u0000 the\u202e light" });
  assert.ok(a?.found);
  assert.equal(a.name, "a b very /b");
  assert.equal(a.tip, "Go to the light");
  for (const tip of ["Visit https://bad.example now", "one two three four five six seven eight nine ten eleven", 5])
    assert.equal(readAnswer({ ...good, tip })?.tip, "");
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
