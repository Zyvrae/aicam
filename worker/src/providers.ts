import { Buffer } from "node:buffer";
import { type Answer, instructions, mostIdeas, readAnswer, schema, shape } from "./answer.ts";

export type Provider = "groq" | "workers_ai";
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
  groqKey: string | undefined;
  groqModel: string;
  workersAiModel: string;
  groqTimeoutMs: number;
  /** "none" or "low": how long Groq's model may think first. */
  groqThinking: string;
  /** "schema" or "json": how the answer's form is enforced on Groq. */
  groqFormat: string;
  /** "longer_side" or "each_side": what Groq's boxes are measured against. */
  groqBoxes: string;
}
export type Outcome =
  | { answer: Answer; provider: Provider; errors: string[]; tokens: number | null; aiMs: number }
  | { answer: null; again: number | null; errors: string[] };

/** Groq once, then Workers AI once. Never a retry. [pictureShape] is the picture's width / height, [deadline] a time in ms. */
export async function ask(picture: Uint8Array, pictureShape: number, front: boolean, deadline: number, o: AskOptions): Promise<Outcome> {
  const url = `data:image/jpeg;base64,${Buffer.from(picture.buffer, picture.byteOffset, picture.byteLength).toString("base64")}`;
  const body = (ideas: number, tokens: number, plainJson = false) => ({
    messages: [
      { role: "system", content: instructions(ideas) + (plainJson ? `\n${shape}` : "") },
      {
        role: "user",
        content: [
          { type: "text", text: front ? "Front camera view. Find the photo." : "Find the photo." },
          { type: "image_url", image_url: { url } },
        ],
      },
    ],
    temperature: 0.2,
    max_completion_tokens: tokens,
    response_format: plainJson ? { type: "json_object" } : { type: "json_schema", json_schema: { name: "shot", strict: true, schema } },
  });

  const tries: [Provider, number, (signal: AbortSignal) => Promise<unknown>][] = [
    ["groq", o.groqTimeoutMs, (signal) => askGroq(body(mostIdeas, o.groqThinking === "none" ? 800 : 1600, o.groqFormat === "json"), signal, o)],
    // Slower, and often with only the time Groq left. One idea arrives in time where three may not.
    ["workers_ai", Infinity, (signal) => askWorkersAi(body(1, 450), signal, o)],
  ];
  const errors: string[] = [];
  const agains: (number | null)[] = [];
  for (const [provider, most, call] of tries) {
    const start = o.now();
    try {
      const reply = read(await within(Math.min(most, deadline - start), call));
      const answer = readAnswer(reply.content, provider === "groq" && o.groqBoxes === "longer_side" ? pictureShape : null);
      if (!answer) throw new ProviderError(reply.cutOff ? "cut_off" : "invalid");
      return { answer, provider, errors, tokens: reply.tokens, aiMs: o.now() - start };
    } catch (e) {
      const error = e instanceof ProviderError ? e : new ProviderError("network");
      errors.push(`${provider}:${error.kind}`);
      // With no key set, Groq was never an option, so it does not count against "all out".
      if (error.kind !== "no_key") agains.push(error.again);
    }
  }
  const allOut = agains.length > 0 && agains.every((a) => a !== null);
  return { answer: null, again: allOut ? Math.min(...(agains as number[])) : null, errors };
}

async function askGroq(body: object, signal: AbortSignal, o: AskOptions): Promise<unknown> {
  if (!o.groqKey) throw new ProviderError("no_key");
  const res = await o.fetch("https://api.groq.com/openai/v1/chat/completions", {
    method: "POST",
    headers: { authorization: `Bearer ${o.groqKey}`, "content-type": "application/json" },
    body: JSON.stringify({ ...body, model: o.groqModel, reasoning_effort: o.groqThinking }),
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

async function askWorkersAi(body: object, signal: AbortSignal, o: AskOptions): Promise<unknown> {
  try {
    const input = { ...body, chat_template_kwargs: { enable_thinking: false } };
    const out = await o.ai.run(o.workersAiModel, input, { signal });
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

/** The model's words and their cost, from either API's reply. */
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
