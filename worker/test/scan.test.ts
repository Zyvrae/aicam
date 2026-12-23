import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { test } from "node:test";
import { maxBytes, scan, type Services } from "../src/scan.ts";
import { good, idea, jpeg, reply, withIdea } from "./fixtures.ts";

const noon = Date.UTC(2026, 11, 23, 12);
const midnight = "2026-12-24T00:00:00.000Z";
const quotaError = new Error("3036: You have used up your daily free allocation of 10,000 neurons.");
const hang = () => new Promise<never>(() => {});

function setup(more: Partial<Services> = {}) {
  const calls: string[] = [];
  const logs: Parameters<Services["log"]>[0][] = [];
  const sent: Record<string, any> = {};
  const s: Services = {
    now: () => noon + (performance.now() - began),
    fetch: async (_url, init) => { sent.groq = JSON.parse(String(init?.body)); return Response.json(reply(good)); },
    ai: { run: async (model, input) => { sent.model = model; sent.workersAi = input; return reply(good); } },
    groqKey: "test-key", groqModel: "groq-model", workersAiModel: "cf-model",
    groqTimeoutMs: 60, groqThinking: "none", groqFormat: "schema", groqBoxes: "each_side", totalTimeoutMs: 150, scanning: true,
    installLimit: async () => true, addressLimit: async () => true,
    take: async () => null, giveBack: () => { calls.push("giveBack"); },
    log: (line) => logs.push(line),
    ...more,
  };
  const began = performance.now();
  const { fetch: f, ai, take } = s;
  s.fetch = (...a) => { calls.push("groq"); return f(...a); };
  s.ai = { run: (...a) => { calls.push("workers_ai"); return ai.run(...a); } };
  s.take = (k) => { calls.push("take"); return take(k); };
  return { s, calls, logs, sent };
}

const id = "0f8fad5b-d9cb-469f-a165-70867728950e";
function request({ body = jpeg(768, 1024) as BodyInit, query = "shape=0.75&zoom=2&front=0", headers = {} as Record<string, string> } = {}) {
  return new Request(`https://x/v1/scan?${query}`, {
    method: "POST", body, duplex: "half",
    headers: { "content-type": "image/jpeg", "x-install-id": id, "cf-connecting-ip": "203.0.113.7", ...headers },
  } as RequestInit);
}
async function run(t: ReturnType<typeof setup>, r = request()) {
  const res = await scan(r, t.s);
  return { status: res.status, headers: res.headers, ...(await res.json() as Record<string, any>) } as Record<string, any>;
}

test("Groq answers: subject, tip, crop and provider", async () => {
  const t = setup();
  const r = await run(t);
  assert.equal(r.status, 200);
  assert.deepEqual([r.result, r.ideas[0].subject, r.ideas[0].tip, r.provider], ["found", "Red cabin", "Step left for softer light", "groq"]);
  assert.equal(r.ideas[0].zoom, 2);
  assert.deepEqual([r.look, r.strength, r.adjust], [good.look, good.strength, good.adjust]);
  assert.equal(r.test.scene, good.scene);
  assert.deepEqual(r.test.errors, []);
  assert.deepEqual(t.calls, ["take", "groq"]);
});

test("both APIs are asked as their docs say: no thinking, a schema, one picture", async () => {
  const t = setup();
  await run(t, request({ query: "shape=0.75&zoom=2&front=1" }));
  assert.equal(t.sent.groq.model, "groq-model");
  assert.equal(t.sent.groq.reasoning_effort, "none");
  assert.equal(t.sent.groq.response_format.json_schema.strict, true);
  assert.ok(t.sent.groq.max_completion_tokens <= 800);
  const [text, image] = t.sent.groq.messages[1].content;
  assert.match(text.text, /Front camera/);
  assert.deepEqual(Buffer.from(image.image_url.url.split(",")[1], "base64"), Buffer.from(jpeg(768, 1024)));

  const f = setup({ groqKey: undefined });
  await run(f);
  assert.equal(f.sent.model, "cf-model");
  assert.deepEqual(f.sent.workersAi.chat_template_kwargs, { enable_thinking: false });
  assert.equal(f.sent.workersAi.reasoning_effort, undefined);
});

test("Workers AI steps in when Groq is limited, broken, wrong or missing", async () => {
  const cases: [string, Partial<Services>][] = [
    ["groq:http_429", { fetch: async () => new Response("", { status: 429, headers: { "retry-after": "7" } }) }],
    ["groq:http_500", { fetch: async () => new Response("", { status: 500 }) }],
    ["groq:http_400", { fetch: async () => new Response("", { status: 400 }) }],
    ["groq:network", { fetch: async () => { throw new TypeError("no route"); } }],
    ["groq:invalid", { fetch: async () => new Response("<html>") }],
    ["groq:invalid", { fetch: async () => Response.json(reply(withIdea({ box: [9, 9] }))) }],
    ["groq:timeout", { fetch: hang }],
    ["groq:no_key", { groqKey: undefined }],
    ["groq:no_key", { groqKey: "" }],
  ];
  for (const [error, more] of cases) {
    const t = setup(more);
    const r = await run(t);
    assert.deepEqual([r.result, r.provider, t.logs[0]?.error, r.test.errors], ["found", "workers_ai", error, [error]]);
    // One try each. No loops.
    assert.ok(t.calls.filter((c) => c === "groq").length <= 1);
    assert.equal(t.calls.filter((c) => c === "workers_ai").length, 1);
  }
});

test("Workers AI may answer in its older shape, or as a raw body", async () => {
  for (const answer of [() => ({ response: good }), () => Response.json(reply(good)).body]) {
    const r = await run(setup({ groqKey: undefined, ai: { run: async () => answer() } }));
    assert.equal(r.result, "found");
  }
});

test("all out of quota: the earliest time either works again, and the scan is given back", async () => {
  const out = { ai: { run: async () => { throw quotaError; } } };
  const soon = setup({ ...out, fetch: async () => new Response("", { status: 429, headers: { "retry-after": "600" } }) });
  let r = await run(soon);
  assert.deepEqual([r.status, r.result, r.again.slice(0, 16)], [429, "limit_reached", "2026-12-23T12:10"]);
  assert.ok(soon.calls.includes("giveBack"));
  r = await run(setup({ ...out, fetch: async () => new Response("", { status: 429, headers: { "retry-after": "99999" } }) }));
  assert.equal(r.again, midnight);
  r = await run(setup({ ...out, groqKey: undefined }));
  assert.equal(r.again, midnight);
});

test("anything else is failed, and the scan is given back", async () => {
  const limited = async () => new Response("", { status: 429 });
  const cases: Partial<Services>[] = [
    { fetch: limited, ai: { run: async () => { throw new Error("3040: Capacity temporarily exceeded"); } } },
    { fetch: async () => new Response("", { status: 500 }), ai: { run: async () => { throw quotaError; } } },
    { fetch: async () => new Response(""), ai: { run: async () => reply("no idea") } },
  ];
  for (const more of cases) {
    const t = setup(more);
    const r = await run(t);
    assert.deepEqual([r.status, r.result, r.again], [502, "failed", undefined]);
    assert.ok(t.calls.includes("giveBack"));
  }
});

test("the whole scan ends on time even if nothing ever answers", async () => {
  const cases: Partial<Services>[] = [{ fetch: hang, ai: { run: hang } }, { take: hang }];
  const stuck = new ReadableStream({ start(c) { c.enqueue(jpeg(768, 1024)); } });
  for (const [t, r] of [...cases.map((c) => [setup(c), request()] as const), [setup(), request({ body: stuck })] as const]) {
    const start = performance.now();
    assert.equal((await run(t, r)).result, "failed");
    assert.ok(performance.now() - start < 260);
    assert.match(t.logs[0]!.error, /timeout/);
  }
});

test("bad requests never reach an AI or use up a scan", async () => {
  const cases: [string, number, Request][] = [
    ["not_jpeg", 415, request({ headers: { "content-type": "image/png" } })],
    ["not_jpeg", 415, request({ body: new Uint8Array(900) })],
    ["not_jpeg", 415, request({ body: "" })],
    ["not_jpeg", 415, request({ body: jpeg(20, 20) })],
    ["not_jpeg", 415, request({ body: jpeg(9000, 9000) })],
    ["too_big", 413, request({ headers: { "content-length": String(maxBytes + 1) } })],
    ["too_big", 413, request({ body: jpeg(768, 1024, maxBytes + 1) })],
    ["install_id", 400, request({ headers: { "x-install-id": "" } })],
    ["install_id", 400, request({ headers: { "x-install-id": "x".repeat(65) } })],
    ...["", "shape=0.75&zoom=2", "shape=0.75&front=0&photo=12", "shape=0.75&front=0&photo=0x400", "shape=0.75&front=0&lens=3", "shape=0.75&front=0&most=0", "shape=0.75&front=0&lens=0.5&lens_photo=300x400", "shape=0.75&front=0&zoom=", "shape=0.75&front=0&think=high", "shape=0&zoom=2&front=0", "shape=NaN&zoom=2&front=0", "shape=0.75&zoom=0.5&front=0", "shape=0.75&zoom=1e9&front=0", "shape=0.75&zoom=2&front=yes", "shape=-1&zoom=2&front=0"]
      .map((query): [string, number, Request] => ["numbers", 400, request({ query })]),
  ];
  for (const [why, status, r] of cases) {
    const t = setup();
    const got = await run(t, r);
    assert.deepEqual([got.status, got.result, got.why, t.calls], [status, "bad_request", why, []]);
  }
  assert.equal((await run(setup(), request({ body: jpeg(768, 1024, maxBytes) }))).result, "found");
});

test("a picture sent without a length is still stopped at the limit", async () => {
  let given = 0;
  const endless = new ReadableStream({ pull(c) { given += 65_536; c.enqueue(new Uint8Array(65_536)); } });
  assert.equal((await run(setup(), request({ body: endless }))).why, "too_big");
  assert.ok(given < maxBytes + 4 * 65_536);
});

test("rate and daily limits stop before the AI", async () => {
  for (const more of [{ installLimit: async () => false }, { addressLimit: async () => false }]) {
    const t = setup(more);
    const r = await run(t);
    assert.deepEqual([r.status, r.result, t.calls], [429, "slow_down", []]);
    assert.equal(r.headers.get("retry-after"), "60");
  }
  const t = setup({ take: async () => Date.parse(midnight) });
  const r = await run(t);
  assert.deepEqual([r.status, r.result, r.again, t.calls], [429, "limit_reached", midnight, ["take"]]);
});

test("the switch stops everything", async () => {
  const t = setup({ scanning: false });
  assert.deepEqual([(await run(t)).result, t.calls], ["switched_off", []]);
});

test("limits see only hashes, and an IPv6 home counts as one", async () => {
  const keys: string[] = [];
  const keep = async (k: string) => { keys.push(k); return true; };
  const t = setup({ installLimit: keep, addressLimit: keep, take: async (k) => { keys.push(k); return null; } });
  await run(t, request({ headers: { "cf-connecting-ip": "2001:db8:1:2:aaaa::1" } }));
  await run(t, request({ headers: { "cf-connecting-ip": "2001:db8:1:2:bbbb::9" } }));
  for (const k of keys) assert.match(k, /^[0-9a-f]{64}$/);
  assert.equal(keys[1], keys[4]);
  assert.equal(keys[0], keys[2]);
});

test("the log holds provider, time, result and error, and nothing else", async () => {
  for (const more of [{}, { groqKey: undefined }, { fetch: async () => { throw new Error(`leak ${id} 203.0.113.7`); }, ai: { run: async () => { throw new Error("leak Red cabin"); } } }]) {
    const t = setup(more);
    await run(t);
    assert.equal(t.logs.length, 1);
    assert.deepEqual(Object.keys(t.logs[0]!), ["provider", "ms", "result", "error"]);
    assert.doesNotMatch(JSON.stringify(t.logs), /leak|cabin|203\.0|0f8fad5b|test-key/);
  }
});

test("provider errors come back as a status and a short code, never the message", async () => {
  const secret = "Invalid key gsk_abc123 for picture data:image/jpeg;base64,AAAA";
  const groq = (status: number, error: object) => ({ fetch: async () => Response.json({ error: { message: secret, ...error } }, { status }) });
  const cases: [string, Partial<Services>][] = [
    ["groq:http_400 json_validate_failed", groq(400, { type: "invalid_request_error", code: "json_validate_failed" })],
    ["groq:http_401 invalid_api_key", groq(401, { code: "invalid_api_key" })],
    ["groq:http_429 rate_limit_exceeded", groq(429, { type: "tokens", code: "rate_limit_exceeded" })],
    ["groq:http_400 invalid_request_error", groq(400, { type: "invalid_request_error" })],
    ["groq:http_400", groq(400, { code: secret, type: { a: 1 } })],
    ["groq:cut_off", { fetch: async () => Response.json({ choices: [{ finish_reason: "length", message: { content: '{"scene":"a' } }] }) }],
  ];
  for (const [error, more] of cases) {
    const t = setup(more);
    const r = await run(t);
    assert.deepEqual(r.test.errors, [error]);
    assert.doesNotMatch(JSON.stringify([r, t.logs]), /gsk_|base64|Invalid key/);
  }
  const t = setup({ ...groq(400, { code: "json_validate_failed" }), ai: { run: async () => { throw new Error(`5007: No such model ${secret}`); } } });
  const r = await run(t);
  assert.deepEqual([r.result, r.test], ["failed", { errors: ["groq:http_400 json_validate_failed", "workers_ai:error 5007"] }]);
  assert.doesNotMatch(JSON.stringify([r, t.logs]), /gsk_|base64/);
});

test("three ideas from one scan, without near-duplicates", async () => {
  const three = [idea, { ...idea, subject: "Same cabin", box: [402, 398, 521, 522] }, { ...idea, subject: "Pine tree", box: [800, 100, 900, 300] }];
  const t = setup({ fetch: async () => Response.json({ ...reply({ ...good, ideas: three }), usage: { total_tokens: 3456 } }) });
  const r = await run(t);
  assert.deepEqual(r.ideas.map((i: any) => i.subject), ["Red cabin", "Pine tree"]);
  assert.equal(r.test.ideas.length, 2);
  assert.equal(r.test.tokens, 3456);
  assert.deepEqual(t.calls, ["take", "groq"]);
  // A close and a wide version of one subject are two photos.
  const pair = [{ ...idea, space: "tight" }, { ...idea, space: "wide", kind: "place" }];
  assert.equal((await run(setup({ fetch: async () => Response.json(reply({ ...good, ideas: pair })) }))).ideas.length, 2);
});

test("the photo's size and a real lens decide the automatic zoom", async () => {
  const small = { fetch: async () => Response.json(reply(withIdea({ box: [480, 480, 520, 520], tip: "Move closer to the cabin", tip_kind: "distance" }))) };
  const at = async (query: string) => (await run(setup(small), request({ query: `shape=0.75&front=0${query}` }))).ideas[0];
  assert.deepEqual([(await at("&photo=3000x4000")).zoom, (await at("&photo=3000x4000")).megapixels], [2, 3]);
  assert.equal((await at("&photo=6000x8000")).zoom, 4);
  assert.equal((await at("&photo=3000x4000&lens=3&lens_photo=3000x4000")).zoom, 6);
  assert.equal((await at("&photo=6000x8000&zoom=1")).zoom, 1);
  assert.equal((await at("&photo=6000x8000&most=3")).zoom, 3);
  // The zoom falls short, so walking closer is the right tip.
  assert.equal((await at("&photo=3000x4000")).tip, "Move closer to the cabin");
});

test("the config picks thinking and form on Groq. The test page may try the other thinking", async () => {
  const t = setup({ groqThinking: "low", groqFormat: "json" });
  await run(t);
  assert.equal(t.sent.groq.reasoning_effort, "low");
  assert.deepEqual(t.sent.groq.response_format, { type: "json_object" });
  assert.match(t.sent.groq.messages[0].content, /"tip_kind"/);
  const page = setup();
  await run(page, request({ query: "shape=0.75&front=0&think=low" }));
  assert.equal(page.sent.groq.reasoning_effort, "low");
});

test("only Groq's boxes are straightened", async () => {
  const box = [250, 470, 430, 660];
  const answer = reply(withIdea({ box }));
  const both = { groqBoxes: "longer_side", fetch: async () => Response.json(answer), ai: { run: async () => answer } };
  const r = () => request({ body: jpeg(512, 1024), query: "shape=0.5&front=0" });
  assert.deepEqual((await run(setup(both), r())).test.ideas[0].box, [500, 470, 860, 660]);
  assert.deepEqual((await run(setup({ ...both, groqKey: undefined }), r())).test.ideas[0].box, box);
});

test("the reply the app's tests read is what the Worker really says", async () => {
  const ideas = [
    { ...idea, box: [620, 250, 760, 400], tip: "Step left for softer light" },
    { ...idea, subject: "Snowy hills", kind: "place", space: "wide", box: [0, 300, 950, 700], tip: "Straighten the horizon", tip_kind: "level" },
    { ...idea, subject: "Pine tree", box: [100, 560, 210, 800], tip: "" },
  ];
  const t = setup({ groqKey: undefined, ai: { run: async () => reply({ ...good, ideas }) }, now: () => noon });
  const res = await scan(request({ query: "shape=0.75&front=0&photo=3000x4000&most=8" }), t.s);
  const got = await res.json();
  const file = new URL("../../contract/scan.json", import.meta.url).pathname;
  // After a wanted change: UPDATE=1 npm test
  if (process.env.UPDATE) writeFileSync(file, JSON.stringify(got, null, 2) + "\n");
  assert.deepEqual(got, JSON.parse(readFileSync(file, "utf8")));
});
