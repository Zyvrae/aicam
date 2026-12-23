// The built Worker in Cloudflare's own runtime, with its real config. Only the two AIs are made up.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { after, before, test } from "node:test";
import { convertV4MiniflareOptions, Miniflare, Response as MfResponse } from "miniflare";
import { unstable_readConfig } from "wrangler";
import { good, jpeg, reply } from "./fixtures.ts";

const config = unstable_readConfig({ config: "wrangler.jsonc" });
let groq: () => MfResponse = () => MfResponse.json(reply(good));
let groqCalls: { url: string; auth: string | null; bytes: number }[] = [];
let mf: Miniflare;
const logs: string[] = [];
let address = 1;

let ai = { status: 200, body: reply(good) as object };
let aiAsked: any;
const aiServer = createServer((req, res) => {
  let text = "";
  req.on("data", (d) => { text += d; }).on("end", () => {
    aiAsked = JSON.parse(text);
    res.writeHead(ai.status, { "content-type": "application/json" }).end(JSON.stringify(ai.body));
  });
});

before(async () => {
  await new Promise<void>((done) => aiServer.listen(0, "127.0.0.1", done));
  mf = new Miniflare(convertV4MiniflareOptions({
    handleStructuredLogs: (line) => logs.push(line.message),
    workers: [
      {
        name: "aicam",
        modules: [
          { type: "ESModule", path: "index.js", contents: readFileSync("dist/index.js", "utf8") },
          ...[...readFileSync("dist/index.js", "utf8").matchAll(/from "\.\/([^"]+\.html)"/g)].map((m) => ({ type: "Text" as const, path: m[1]!, contents: readFileSync(`dist/${m[1]}`, "utf8") })),
        ],
        compatibilityDate: config.compatibility_date!,
        compatibilityFlags: config.compatibility_flags,
        bindings: { ...(config.vars as Record<string, any>), DAILY_SCANS: 3, GROQ_API_KEY: "test-key\n" },
        durableObjects: { ALLOWANCE: { className: "Allowance", useSQLite: true } },
        ratelimits: Object.fromEntries(config.ratelimits.map((r) => [r.name, { namespace_id: r.namespace_id, simple: r.simple }])),
        // Cloudflare's real binding code, talking to a made-up server.
        ai: { binding: "AI", remoteProxyConnectionString: new URL(`http://127.0.0.1:${(aiServer.address() as AddressInfo).port}`) as never },
        outboundService: async (request) => {
          groqCalls.push({ url: request.url, auth: request.headers.get("authorization"), bytes: (await request.arrayBuffer()).byteLength });
          return groq();
        },
      },
    ],
  }));
  await mf.ready;
});
after(async () => { await mf.dispose(); aiServer.closeAllConnections(); aiServer.close(); });

const scan = async (install: string, from = `198.51.100.${address++}`, body = jpeg(768, 1024, 200_000)) => {
  const res = await mf.dispatchFetch("https://aicam.test/v1/scan?shape=0.75&zoom=2&front=0", {
    method: "POST", body, headers: { "content-type": "image/jpeg", "x-install-id": install, "cf-connecting-ip": from },
  });
  return { status: res.status, ...(await res.json() as Record<string, any>) } as Record<string, any>;
};
const install = () => crypto.randomUUID();

test("the config keeps what the setup depends on", () => {
  assert.equal(config.name, "aicam");
  assert.equal(config.observability?.logs?.invocation_logs, false);
  assert.equal(config.ai?.binding, "AI");
  assert.equal(config.vars.DAILY_SCANS, 25);
  assert.ok(Object.keys(config.vars).every((name) => !name.endsWith("_KEY")));
  assert.equal(config.keep_vars, true);
});

test("a scan goes to Groq with the key from the secret, and comes back as a crop", async () => {
  groqCalls = [];
  const r = await scan(install());
  assert.deepEqual([r.status, r.result, r.provider], [200, "found", "groq"]);
  assert.deepEqual([groqCalls[0]!.url, groqCalls[0]!.auth], ["https://api.groq.com/openai/v1/chat/completions", "Bearer test-key"]);
  assert.ok(groqCalls[0]!.bytes > 266_000);
});

test("the daily limit holds per install, and says when scans return", async () => {
  const me = install();
  for (let i = 0; i < 3; i++) assert.equal((await scan(me)).result, "found");
  const r = await scan(me);
  assert.deepEqual([r.status, r.result], [429, "limit_reached"]);
  const again = Date.parse(r.again);
  assert.equal(again % 86_400_000, 0);
  assert.ok(again > Date.now() && again <= Date.now() + 86_400_000);
  assert.equal((await scan(install())).result, "found");
});

test("a few scans a minute per install and per address", async () => {
  const me = install();
  const mine: string[] = [];
  for (let i = 0; i < 6; i++) mine.push((await scan(me)).result);
  assert.deepEqual(mine.slice(4), ["slow_down", "slow_down"]);
  const home: string[] = [];
  for (let i = 0; i < 12; i++) home.push((await scan(install(), "192.0.2.50")).result);
  assert.deepEqual([home[9], home[10], home[11]], ["found", "slow_down", "slow_down"]);
});

test("the running Worker logs one short line per scan and nothing private", async () => {
  await new Promise((done) => setTimeout(done, 200));
  const before = logs.length;
  const me = install();
  await scan(me, "203.0.113.99");
  await new Promise((done) => setTimeout(done, 300));
  const lines = logs.slice(before);
  assert.equal(lines.length, 1, lines.join("\n"));
  assert.match(lines[0]!, /provider.*groq.*result.*found/s);
  assert.doesNotMatch(logs.join(), new RegExp(`${me}|203\\.0|cabin|test-key`));
});

test("other addresses and methods", async () => {
  const get = (path: string, init?: object) => mf.dispatchFetch(`https://aicam.test${path}`, init);
  assert.equal((await get("/v1/scan")).status, 405);
  assert.equal((await get("/")).status, 404);
  const page = await get("/try");
  const html = await page.text();
  const csp = page.headers.get("content-security-policy")!;
  assert.equal(page.status, 200);
  assert.match(csp, /default-src 'none'/);
  const nonce = /nonce-([\w-]+)/.exec(csp)![1]!;
  assert.equal(html.split(`nonce="${nonce}"`).length, 3);
  assert.doesNotMatch(html, /NONCE|https?:\/\/|SERVICES|test-key|gemini|sambanova.ai/);
  assert.match(html, /"name":"Groq","private":true,"ready":true/);
});

// Last, as the Worker remembers that they are out.
test("Workers AI takes over through its binding", async () => {
  groq = () => new MfResponse("", { status: 429 });
  groqCalls = [];
  const r = await scan(install());
  assert.deepEqual([r.result, r.provider], ["found", "workers_ai"]);
  assert.deepEqual(aiAsked.inputs.chat_template_kwargs, { enable_thinking: false });
  assert.match(aiAsked.inputs.messages[1].content[1].image_url.url, /^data:image\/jpeg;base64,/);
  // The next scan remembers that Groq is out and does not ask again.
  assert.equal(groqCalls.length, 1);
  assert.equal((await scan(install())).provider, "workers_ai");
  assert.equal(groqCalls.length, 1);

  ai = { status: 429, body: { internalCode: 3040, message: "Capacity temporarily exceeded, please try again.", name: "AiError", description: "Capacity temporarily exceeded, please try again." } };
  assert.equal((await scan(install())).result, "failed");
  // Its real error for an empty daily allowance.
  ai = { status: 429, body: { internalCode: 3036, message: "you have used up your daily free allocation of 10,000 neurons", name: "AiError", description: "you have used up your daily free allocation of 10,000 neurons" } };
  const out = await scan(install());
  assert.equal(out.result, "limit_reached");
  ai = { status: 200, body: reply(good) };
  groq = () => MfResponse.json(reply(good));
});
