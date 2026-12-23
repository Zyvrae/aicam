import { findCrop } from "./crop.ts";
import { jpegSize } from "./jpeg.ts";
import { ask, type AskOptions, within } from "./providers.ts";

export const maxBytes = 600_000;

export interface Services extends AskOptions {
  scanning: boolean;
  totalTimeoutMs: number;
  /** True while this key is under its per-minute limit. */
  installLimit(key: string): Promise<boolean>;
  addressLimit(key: string): Promise<boolean>;
  /** Takes one of today's scans. Null if there was one, else the time they return. */
  take(key: string): Promise<number | null>;
  giveBack(key: string): void;
  log(line: { provider: string; ms: number; result: string; error: string }): void;
}

type Reply = { result: string; [more: string]: unknown };

export async function scan(request: Request, s: Services): Promise<Response> {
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
    const finder = number(q.get("shape"), 0.4, 2.5);
    const zoom = number(q.get("zoom"), 1, 20);
    const front = q.get("front");
    if (finder === null || zoom === null || (front !== "0" && front !== "1")) return refuse(400, "numbers");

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

    const mine = await within(deadline - s.now(), () => s.take(key));
    if (mine !== null) { error = "daily"; return reply(429, limit(mine)); }

    const outcome = await ask(picture, front === "1", deadline, s);
    error = outcome.errors.join(",");
    if (!outcome.answer) {
      // Our failure should not cost someone a scan.
      s.giveBack(key);
      return outcome.again !== null ? reply(429, limit(outcome.again)) : reply(502, { result: "failed" });
    }
    provider = outcome.provider;
    const answer = outcome.answer;
    const about = { provider, ms: s.now() - start };
    if (!answer.found) return reply(200, { result: "nothing_found", tip: answer.tip, ...about });

    const shot = findCrop(answer.subject, size.width / size.height, finder, zoom);
    return reply(200, {
      result: shot.alreadyGood ? "already_good" : "found",
      subject: answer.name,
      tip: answer.tip,
      crop: shot.crop,
      zoom: shot.zoom,
      ...about,
      // For testing. Never shown in the app's finder.
      test: { ...answer.subject, reason: answer.reason },
    });
  } catch (e) {
    error ||= e instanceof Error && e.message === "timeout" ? "timeout" : "internal";
    return reply(502, { result: "failed" });
  }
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
