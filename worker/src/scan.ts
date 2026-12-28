import { type Idea, readWish, tipFits } from "./answer.ts";
import { findCrop, overlap, type Reach, type Shot } from "./crop.ts";
import { jpegSize } from "./jpeg.ts";
import type { Board } from "./board.ts";
import { type Face, type Seen, subjectFirst } from "./people.ts";
import { ask, type AskOptions, usable, within } from "./providers.ts";

export const maxBytes = 600_000;

export interface Services extends AskOptions {
  scanning: boolean;
  totalTimeoutMs: number;
  /** True while this key is under its per-minute limit. */
  installLimit(key: string): Promise<boolean>;
  addressLimit(key: string): Promise<boolean>;
  /** Takes one of today's scans and says how many are left, or when they return. */
  take(key: string): Promise<{ left: number } | { again: number }>;
  giveBack(key: string): void;
  log(line: { provider: string; ms: number; result: string; error: string }): void;
}

type Reply = { result: string; [more: string]: unknown };

/** [grading]: a finished photo, for which only settings come back. The same checks, limits and services. */
export async function scan(request: Request, s: Services, grading = false): Promise<Response> {
  const start = s.now();
  let provider = "none";
  let error = "";
  const reply = (status: number, body: Reply, headers: Record<string, string> = {}) => {
    s.log({ provider, ms: s.now() - start, result: body.result, error });
    return Response.json(body, { status, headers: { "cache-control": "no-store", ...headers } });
  };
  const refuse = (status: number, why: string) => { error = why; return reply(status, { result: "bad_request", why }); };

  try {
    if (!s.scanning) return reply(503, { result: "switched_off" });

    // Everything that can be checked before reading the picture.
    if (request.headers.get("content-type")?.split(";")[0]?.trim().toLowerCase() !== "image/jpeg") return refuse(415, "not_jpeg");
    if (Number(request.headers.get("content-length") ?? 0) > maxBytes) return refuse(413, "too_big");
    const install = request.headers.get("x-install-id") ?? "";
    if (!/^[A-Za-z0-9-]{16,64}$/.test(install)) return refuse(400, "install_id");
    const q = new URL(request.url).searchParams;
    const finder = grading ? 1 : number(q.get("shape"), 0.4, 2.5);
    const front = grading ? "0" : q.get("front");
    const reach = readReach(q);
    const think = q.get("think");
    if (finder === null || !reach || (front !== "0" && front !== "1") || (think !== null && think !== "none" && think !== "low")) return refuse(400, "numbers");
    const seen = readSeen(q);
    if (!seen || [q.get("private"), q.get("people")].some((v) => v !== null && v !== "0" && v !== "1")) return refuse(400, "numbers");
    // In a header, as addresses are written down in more places.
    const wish = readWish(request.headers.get("x-wish"));
    if (wish === null) return refuse(400, "wish");
    // Private unless the app says both that the user allows more, and that nobody is in the picture.
    const privately = q.get("private") !== "0" || q.get("people") !== "0" || seen.faces.length > 0;
    const only = q.get("provider");
    if (only !== null) {
      const p = s.providers.find((one) => one.id === only);
      if (!p?.on) return refuse(400, "provider");
      if (!usable(p, privately)) return refuse(400, "not_private");
    }

    const key = await hash(`install:${install}`);
    const address = await hash(`address:${network(request.headers.get("cf-connecting-ip") ?? "unknown")}`);
    if (!(await s.installLimit(key)) || !(await s.addressLimit(address))) {
      return reply(429, { result: "slow_down", again: new Date(s.now() + 60_000).toISOString() }, { "retry-after": "60" });
    }

    const deadline = start + s.totalTimeoutMs;
    const picture = await within(deadline - s.now(), () => read(request.body));
    if (!picture) return refuse(413, "too_big");
    const size = jpegSize(picture);
    if (!size || Math.min(size.width, size.height) < 64 || Math.max(size.width, size.height) > 4096) return refuse(415, "not_jpeg");

    const [mine, board] = await Promise.all([
      within(deadline - s.now(), () => s.take(key)),
      // Nice to know, not worth waiting for.
      within(Math.min(400, (deadline - s.now()) / 10), () => s.board()).catch((): Board => ({})),
    ]);
    if ("again" in mine) { error = "daily"; return reply(429, { ...limit(mine.again), left: 0 }); }

    const shape = size.width / size.height;
    const outcome = await ask({ picture, shape, front: front === "1", seen, wish, privately, only, think, grading }, deadline, s, board);
    error = outcome.errors.join(",");
    if (outcome.provider === null) {
      // Our failure should not cost someone a scan.
      s.giveBack(key);
      return outcome.again !== null ? reply(429, { ...limit(outcome.again), left: 0, test: { errors: outcome.errors } }) : reply(502, { result: "failed", test: { errors: outcome.errors } });
    }
    provider = outcome.provider;
    const about = { provider, private: privately, ms: s.now() - start, left: mine.left };
    if (outcome.grades) return reply(200, { result: "graded", grades: outcome.grades, ...about, test: { errors: outcome.errors, tokens: outcome.tokens, ai_ms: outcome.aiMs } });
    const answer = outcome.answer!;
    // For testing. Never shown in the app's finder.
    const facts = { scene: answer.scene, errors: outcome.errors, tokens: outcome.tokens, ai_ms: outcome.aiMs };
    const ideas = answer.found ? answer.ideas : [];
    const shots = different(subjectFirst(ideas.map((idea) => ({ idea, shot: findCrop(idea.subject, shape, finder, reach) })), seen, shape, finder, reach, wish !== ""));
    if (!shots.length) return reply(200, { result: "nothing_found", tip: answer.found ? "" : answer.tip, ...about, test: facts });
    return reply(200, {
      result: shots[0]!.shot.alreadyGood ? "already_good" : "found",
      ideas: shots.map(({ idea, shot }) => {
        const keep = tipFits(idea, shot);
        return {
          subject: idea.name,
          tip: keep ? idea.tip : "",
          tip_kind: keep ? idea.tipKind : "none",
          reason: idea.reason,
          // Where the subject is, in shares of the picture. The phone tries framings of its own round it.
          box: idea.subject.box.map((v) => Math.round(v) / 1000),
          kind: idea.subject.kind,
          facing: idea.subject.facing,
          crop: shot.crop,
          zoom: shot.zoom,
          megapixels: shot.megapixels,
          already_good: shot.alreadyGood,
        };
      }),
      // For choosing Looks on the phone. Empty if the AI did not say.
      place: answer.found ? answer.feel.place : "",
      mood: answer.found ? answer.feel.mood : "",
      ...about,
      test: {
        ...facts,
        ideas: shots.map(({ idea, shot }) => ({ ...idea.subject, wanted_zoom: shot.wanted, dropped_tip: tipFits(idea, shot) ? "" : idea.tip })),
      },
    });
  } catch (e) {
    error ||= e instanceof Error && e.message === "timeout" ? "timeout" : "internal";
    return reply(502, { result: "failed" });
  }
}

/** Ideas that end in nearly the same photo count once. The first is the best. */
function different(all: { idea: Idea; shot: Shot }[]) {
  const kept: typeof all = [];
  for (const one of all) if (kept.every((k) => overlap(k.shot.crop, one.shot.crop) < 0.6)) kept.push(one);
  return kept;
}

/** What the phone and the user pointed out: faces as "x1,y1,x2,y2;..." and a tap as "x,y", 0 to 1000. Null if it makes no sense. */
function readSeen(q: URLSearchParams): Seen | null {
  const row = (text: string, n: number) => (new RegExp(`^\\d{1,4}(,\\d{1,4}){${n - 1}}$`).test(text) ? text.split(",").map((v) => Number(v) / 1000) : null);
  const faces = q.get("faces") ? q.get("faces")!.split(";").map((f) => row(f, 4)) : [];
  const tap = q.has("tap") ? row(q.get("tap")!, 2) : undefined;
  if (tap === null || faces.length > 12 || tap?.some((v) => v > 1)) return null;
  if (faces.some((f) => !f || f.some((v) => v > 1) || f[2]! <= f[0]! || f[3]! <= f[1]!)) return null;
  return { faces: faces as Face[], tap: (tap as [number, number] | undefined) ?? null };
}

/** How close the camera can go. Null if a value makes no sense. */
function readReach(q: URLSearchParams): Reach | null {
  const limit = q.has("zoom") ? number(q.get("zoom"), 1, 20) : undefined;
  const photo = q.has("photo") ? pixels(q.get("photo")!) : undefined;
  const most = q.has("most") ? number(q.get("most"), 1, 200) : undefined;
  const lens = q.has("lens") ? number(q.get("lens"), 1, 20) : undefined;
  const lensPhoto = q.has("lens_photo") ? pixels(q.get("lens_photo")!) : undefined;
  if (limit === null || photo === null || most === null || lens === null || lensPhoto === null || (lens === undefined) !== (lensPhoto === undefined)) return null;
  return { limit: limit ?? null, photo: photo ?? null, most: most ?? null, lens: lens && lensPhoto ? { zoom: lens, pixels: lensPhoto } : null };
}

/** "3024x4032" as a number of pixels. */
function pixels(text: string): number | null {
  const m = /^([1-9]\d{1,4})x([1-9]\d{1,4})$/.exec(text);
  return m ? Number(m[1]) * Number(m[2]) : null;
}

const limit = (again: number): Reply => ({ result: "limit_reached", again: new Date(again).toISOString() });

function number(text: string | null, lo: number, hi: number): number | null {
  if (!text || !/^\d{1,2}(\.\d{1,6})?$/.test(text)) return null;
  const n = Number(text);
  return n >= lo && n <= hi ? n : null;
}

/** The whole body, or null as soon as it is over the limit. Does not trust Content-Length. */
async function read(body: ReadableStream<Uint8Array> | null): Promise<Uint8Array | null> {
  if (!body) return new Uint8Array();
  const parts: Uint8Array[] = [];
  let length = 0;
  const reader = body.getReader();
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    length += value.length;
    if (length > maxBytes) { await reader.cancel(); return null; }
    parts.push(value);
  }
  const all = new Uint8Array(length);
  let at = 0;
  for (const p of parts) { all.set(p, at); at += p.length; }
  return all;
}

/** One home or phone gets a whole block of IPv6 addresses, so those count as one. */
const network = (ip: string) => (ip.includes(":") ? ip.split(":").slice(0, 4).join(":") : ip);

async function hash(text: string): Promise<string> {
  const d = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text)));
  return Array.from(d, (b) => b.toString(16).padStart(2, "0")).join("");
}
