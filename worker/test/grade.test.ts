import assert from "node:assert/strict";
import { test } from "node:test";
import { gradeInstructions, readGrades } from "../src/grade.ts";
import { scan, type Services } from "../src/scan.ts";
import { jpeg, reply } from "./fixtures.ts";
import { providers } from "./list.ts";

const one = { name: "Clean", light: 10, contrast: 12, highlights: -20, shadows: 15, warmth: 5, tint: 0, colour: 8, dark_hue: 220, dark_tint: 0, bright_hue: 40, bright_tint: 6 };
const three = { grades: [one, { ...one, name: "Warm evening", warmth: 400, dark_tint: 90 }, { ...one, name: "Moody <b>", light: -30 }] };

function setup(answer: unknown, more: Partial<Services> = {}) {
  const sent: any[] = []; const calls: string[] = []; const logs: unknown[] = [];
  const s: Services = {
    now: () => performance.now() + 1.7e12, fetch: async (_u, init) => { sent.push(JSON.parse(String(init?.body))); return Response.json(reply(answer)); },
    ai: { run: async (_m, input) => { sent.push(input); return reply(answer); } },
    providers, secret: (n) => (n === "GROQ_API_KEY" ? "test-key" : undefined), board: async () => ({}), note: () => {}, totalTimeoutMs: 2000, scanning: true,
    installLimit: async () => true, addressLimit: async () => true, take: async () => { calls.push("take"); return { left: 9 }; }, giveBack: () => { calls.push("giveBack"); }, log: (l) => { logs.push(l); }, ...more,
  };
  return { s, sent, calls, logs };
}
const ask = (query = "private=1&people=1") => new Request(`https://x/v1/grade?${query}`, { method: "POST", body: jpeg(768, 1024), duplex: "half", headers: { "content-type": "image/jpeg", "x-install-id": "0f8fad5b-d9cb-469f-a165-70867728950e" } } as RequestInit);

test("three grades come back as settings only, and cost one of today's scans", async () => {
  const t = setup(three);
  const res = await scan(ask(), t.s, true); const r = await res.json() as any;
  assert.equal(res.status, 200); assert.equal(r.result, "graded"); assert.equal(r.left, 9); assert.deepEqual(t.calls, ["take"]);
  assert.deepEqual(r.grades.map((g: any) => g.name), ["Clean", "Warm evening", "Moody b"]);
  assert.equal(r.grades[1].warmth, 60); assert.equal(r.grades[1].dark_tint, 40);
  assert.equal(r.ideas, undefined);
  assert.match(JSON.stringify(t.sent[0]), /colourist/); assert.doesNotMatch(JSON.stringify(t.sent[0]), /placement/);
  assert.doesNotMatch(JSON.stringify(t.logs), /Clean|0f8fad5b/);
});

test("an answer that makes no sense gives the scan back", async () => {
  for (const bad of ["", "{}", { grades: [] }, { grades: [one] }, { grades: [{ ...one, light: "much" }, { name: "x" }] }]) {
    const t = setup(bad); const res = await scan(ask(), t.s, true);
    assert.equal(res.status, 502); assert.deepEqual(t.calls, ["take", "giveBack"]);
  }
});

test("people go to private services only, whatever is asked", async () => {
  const trains = providers.map((p) => ({ ...p, trains: "yes" as const }));
  for (const q of ["private=0&people=1", "private=1&people=0", ""]) { const t = setup(three, { providers: trains }); await scan(ask(q), t.s, true); assert.equal(t.sent.length, 0, q); }
  const t = setup(three, { providers: trains }); await scan(ask("private=0&people=0"), t.s, true); assert.ok(t.sent.length > 0);
});

test("the prompt stays short", () => assert.ok(gradeInstructions.length < 1700, String(gradeInstructions.length)));
test("a grade that changes nothing is none", () => assert.equal(readGrades({ grades: [one, { ...one, light: 0, contrast: 0, highlights: 0, shadows: 0, warmth: 0, colour: 0, bright_tint: 0 }] }), null));
