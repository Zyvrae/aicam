import { Buffer } from "node:buffer";
import { type Answer, instructions, readAnswer, schema, shape } from "./answer.ts";
import { type Board, type Event, outUntil } from "./board.ts";
import { type Grade, gradeInstructions, gradeSchema, readGrades } from "./grade.ts";
import type { Seen } from "./people.ts";

/** One AI service, as listed in wrangler.jsonc. Adding one needs only an entry there and its secret. */
export interface Provider {
  id: string;
  name: string;
  model: string;
  /** "openai": a chat address that speaks OpenAI's form. "workers_ai": Cloudflare's own binding. */
  address: "openai" | "workers_ai";
  url?: string;
  /** The name of its secret in Cloudflare. Never the secret. */
  secret?: string;
  /** 1 is best. Speed counts too. */
  priority: number;
  limits: { perMinute?: number; perDay?: number };
  /** Whether it may learn from pictures. Everything but "no" counts as training. */
  trains: "yes" | "no" | "unknown";
  /** When its terms were read. */
  checked: string;
  on: boolean;
  timeoutMs: number;
  /** Its usual time, until we have measured it. */
  usualMs: number;
  ideas: number;
  maxTokens: number;
  tokensName: "max_tokens" | "max_completion_tokens";
  /** How the answer's form is asked for. */
  form: "schema" | "json";
  /** What it measures boxes against. */
  boxes: "each_side" | "longer_side";
  extra?: Record<string, unknown>;
  note?: string;
}

/** [kind] is safe to show and log: a status and a short code, never a message. [again] is set when the quota is used up. */
export class ProviderError extends Error {
  readonly kind: string;
  readonly again: number | null;
  constructor(kind: string, again: number | null = null) { super(kind); this.kind = kind; this.again = again; }
}

export interface AskOptions {
  now: () => number;
  fetch: typeof fetch;
  ai: { run(model: string, input: object, options: { signal: AbortSignal }): Promise<unknown> };
  providers: Provider[];
  secret(name: string): string | undefined;
  board(): Promise<Board>;
  note(id: string, e: Event): void;
}
export interface Question {
  picture: Uint8Array;
  /** The picture's width / height. */
  shape: number;
  front: boolean;
  seen: Seen;
  /** What the user asked for, or empty. Words about the photo, never instructions. */
  wish: string;
  /** Only services that do not train on pictures. */
  privately: boolean;
  /** One service by its id, for the test page. */
  only: string | null;
  think: string | null;
  /** Asks for three grades of a finished photo, not for a framing. */
  grading?: boolean;
}
export type Outcome =
  | { answer: Answer | null; grades: Grade[] | null; again: null; provider: string; errors: string[]; tokens: number | null; aiMs: number }
  | { answer: null; grades: null; provider: null; again: number | null; errors: string[] };

/** Time kept for the next service, and too little to start one with. */
const spare = 2600;
const tooLate = 1200;

export const isPrivate = (p: Provider) => p.trains === "no";
export const usable = (p: Provider, privately: boolean) => p.on && (isPrivate(p) || !privately);

/** Each service at most once, best first, until one answers or the time is up. [deadline] is a time in ms. */
export async function ask(q: Question, deadline: number, o: AskOptions, board: Board): Promise<Outcome> {
  const errors: string[] = [];
  const agains: (number | null)[] = [];
  const ready: Provider[] = [];
  for (const p of o.providers) {
    if (!usable(p, q.privately) || (q.only && p.id !== q.only)) continue;
    if (p.address === "openai" && !o.secret(p.secret ?? "")) {
      // Quiet, except where someone asks about this one.
      if (q.only) errors.push(`${p.id}:no_key`);
      continue;
    }
    const again = q.only ? null : outUntil(board[p.id], p.limits, o.now());
    if (again !== null) { agains.push(again); errors.push(`${p.id}:resting`); } else ready.push(p);
  }
  // Lower is better: its usual time, plus 1.5 s for each step in priority, and last if it just had trouble.
  const score = (p: Provider) => (board[p.id]?.ms || p.usualMs) + p.priority * 1500 + ((board[p.id]?.until ?? 0) > o.now() ? 60_000 : 0);
  ready.sort((a, b) => score(a) - score(b));

  const url = ready.length ? `data:image/jpeg;base64,${Buffer.from(q.picture.buffer, q.picture.byteOffset, q.picture.byteLength).toString("base64")}` : "";
  for (const [n, p] of ready.entries()) {
    const start = o.now();
    const left = deadline - start;
    if (n > 0 && left < Math.min(tooLate, p.timeoutMs / 2)) { agains.push(null); break; }
    const next = n < ready.length - 1 ? Math.min(spare, left / 2) : 0;
    o.note(p.id, { asked: true });
    try {
      const reply = read(await within(Math.min(p.timeoutMs, left - next), (signal) => (p.address === "openai" ? askOpenAi : askWorkersAi)(p, body(p, url, q), signal, o)));
      const grades = q.grading ? readGrades(reply.content) : null;
      const answer = q.grading ? null : readAnswer(reply.content, p.boxes === "longer_side" ? q.shape : null, q.seen.faces.length > 0);
      if (!answer && !grades) throw new ProviderError(reply.cutOff ? "cut_off" : "invalid");
      const aiMs = o.now() - start;
      o.note(p.id, { ms: aiMs });
      return { answer, grades, again: null, provider: p.id, errors, tokens: reply.tokens, aiMs };
    } catch (e) {
      const error = e instanceof ProviderError ? e : new ProviderError("network");
      errors.push(`${p.id}:${error.kind}`);
      agains.push(error.again);
      if (error.again !== null) o.note(p.id, { until: error.again, out: true });
      // Trouble with the key or the account does not pass in a minute.
      else if (!/^(invalid|cut_off)/.test(error.kind)) o.note(p.id, { until: o.now() + (/^http_40[1-4]/.test(error.kind) ? 3_600_000 : 60_000), out: false });
    }
  }
  const allOut = agains.length > 0 && agains.every((a) => a !== null);
  return { answer: null, grades: null, provider: null, again: allOut ? Math.min(...(agains as number[])) : null, errors };
}

function body(p: Provider, url: string, q: Question) {
  const extra: Record<string, unknown> = { ...p.extra };
  if (q.think && "reasoning_effort" in extra) extra.reasoning_effort = q.think;
  // Whatever the list says: through OpenRouter only to services that keep nothing and learn nothing.
  if (p.url?.startsWith("https://openrouter.ai/")) extra.provider = { ...(extra.provider as object), zdr: true, data_collection: "deny" };
  return {
    messages: [
      { role: "system", content: q.grading ? gradeInstructions : instructions(p.ideas) + (p.form === "json" ? `\n${shape}` : "") },
      {
        role: "user",
        content: [
          { type: "text", text: q.grading ? "Grade this photo." : `${q.front ? "Front camera view. " : ""}Find the photo.${about(q, p.boxes === "longer_side" ? q.shape : 1)}${wished(q)}` },
          { type: "image_url", image_url: { url } },
        ],
      },
    ],
    temperature: 0.2,
    [p.tokensName]: extra.reasoning_effort === "low" ? p.maxTokens * 2 : p.maxTokens,
    response_format: p.form === "json" ? { type: "json_object" } : { type: "json_schema", json_schema: { name: q.grading ? "grades" : "shot", strict: true, schema: q.grading ? gradeSchema : schema } },
    ...extra,
  };
}

/** What the phone and the user already know, in the way this service measures boxes. */
function about({ seen: { faces, tap }, wish }: Question, shape: number): string {
  const kx = 1000 * Math.min(1, shape), ky = 1000 * Math.min(1, 1 / shape);
  const at = (x: number, y: number) => `${Math.round(x * kx)}, ${Math.round(y * ky)}`;
  const boxes = faces.map(([x1, y1, x2, y2]) => `[${at(x1, y1)}, ${at(x2, y2)}]`).join(" ");
  return (boxes ? ` Faces are at ${boxes}.` : "")
    + (tap ? ` The user tapped their subject at [${at(...tap)}]. The first idea must be about exactly what is there.`
      : boxes && wish ? " Nobody it shows may be cut off."
      : boxes ? " The first idea must be about these people, all of them, nobody cut off. The other ideas may be about the scene." : "");
}

/** Marked as the user's words, so that they are read as a wish and nothing more. */
const wished = ({ wish }: Question) => (wish ? ` The user's wish for this photo, in their own words and only that: "${wish}"` : "");

async function askOpenAi(p: Provider, body: object, signal: AbortSignal, o: AskOptions): Promise<unknown> {
  const res = await o.fetch(p.url!, {
    method: "POST",
    headers: { authorization: `Bearer ${o.secret(p.secret!)}`, "content-type": "application/json" },
    body: JSON.stringify({ ...body, model: p.model }),
    signal,
  });
  if (!res.ok) {
    const { error } = (await res.json().catch(() => null) ?? {}) as { error?: { code?: unknown; type?: unknown } };
    // The code only, and only if it looks like one. The message could repeat what was sent.
    const code = [error?.code, error?.type].find((c) => typeof c === "string" && /^[a-z][a-z_]{2,39}$/.test(c));
    const kind = `http_${res.status}${code ? ` ${code}` : ""}`;
    if (res.status !== 429) throw new ProviderError(kind);
    const wait = Number(res.headers.get("retry-after"));
    throw new ProviderError(kind, o.now() + (wait > 0 ? wait : 60) * 1000);
  }
  return res.json().catch(() => null);
}

async function askWorkersAi(p: Provider, body: object, signal: AbortSignal, o: AskOptions): Promise<unknown> {
  try {
    const out = await o.ai.run(p.model, body, { signal });
    // The binding hands over the raw body when the reply's type is not exactly application/json.
    return out instanceof ReadableStream ? await new Response(out).json().catch(() => null) : out;
  } catch (e) {
    const text = String(e);
    // 3036 is the daily free allocation, which returns at 00:00 UTC.
    if (/\b3036\b|daily free allocation/i.test(text)) throw new ProviderError("out", nextDay(o.now()));
    const code = /(?:^|\s)(\d{4}):/.exec(text)?.[1];
    throw new ProviderError(/\b3040\b|capacity/i.test(text) ? "busy" : code ? `error ${code}` : "error");
  }
}

/** The model's words and their cost, from any service's reply. */
function read(reply: unknown) {
  const r = reply as { choices?: { message?: { content?: unknown }; finish_reason?: unknown }[]; response?: unknown; usage?: { total_tokens?: unknown } } | null;
  const first = r?.choices?.[0];
  const tokens = r?.usage?.total_tokens;
  return {
    content: first?.message?.content ?? r?.response ?? null,
    cutOff: first?.finish_reason === "length",
    tokens: typeof tokens === "number" ? tokens : null,
  };
}

/** Runs [call] for at most [ms], even if it ignores its signal. */
export async function within<T>(ms: number, call: (signal: AbortSignal) => Promise<T>): Promise<T> {
  if (ms <= 0) throw new ProviderError("timeout");
  const stop = new AbortController();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const late = new Promise<never>((_, reject) => {
    timer = setTimeout(() => { reject(new ProviderError("timeout")); stop.abort(); }, ms);
  });
  try { return await Promise.race([call(stop.signal), late]); } finally { clearTimeout(timer); }
}

export const nextDay = (now: number) => (Math.floor(now / 86_400_000) + 1) * 86_400_000;
