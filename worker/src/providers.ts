import { Buffer } from "node:buffer";
import { type Answer, instructions, readAnswer, schema } from "./answer.ts";

export type Provider = "groq" | "workers_ai";
/** out: no quota left until [again]. Everything else is a plain failure. */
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
}
export type Outcome =
  | { answer: Answer; provider: Provider; errors: string[] }
  | { answer: null; again: number | null; errors: string[] };

/** Groq once, then Workers AI once. Never a retry. [deadline] is a time in ms. */
export async function ask(picture: Uint8Array, front: boolean, deadline: number, o: AskOptions): Promise<Outcome> {
  const url = `data:image/jpeg;base64,${Buffer.from(picture.buffer, picture.byteOffset, picture.byteLength).toString("base64")}`;
  const messages = [
    { role: "system", content: instructions },
    {
      role: "user",
      content: [
        { type: "text", text: front ? "Front camera view. Find the photo." : "Find the photo." },
        { type: "image_url", image_url: { url } },
      ],
    },
  ];
  const body = {
    messages,
    temperature: 0.2,
    max_completion_tokens: 300,
    response_format: { type: "json_schema", json_schema: { name: "shot", strict: true, schema } },
  };

  const tries: [Provider, number, (signal: AbortSignal) => Promise<unknown>][] = [
    ["groq", o.groqTimeoutMs, (signal) => askGroq(body, signal, o)],
    ["workers_ai", Infinity, (signal) => askWorkersAi(body, signal, o)],
  ];
  const errors: string[] = [];
  const agains: (number | null)[] = [];
  for (const [provider, most, call] of tries) {
    try {
      const answer = readAnswer(await within(Math.min(most, deadline - o.now()), call));
      if (!answer) throw new ProviderError("invalid");
      return { answer, provider, errors };
    } catch (e) {
      const error = e instanceof ProviderError ? e : new ProviderError("network");
      errors.push(`${provider}:${error.kind}`);
      // With no key set, Groq was never an option, so it does not count against "all out".
      if (error.kind !== "no_key") agains.push(error.kind === "out" ? error.again : null);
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
    body: JSON.stringify({ ...body, model: o.groqModel, reasoning_effort: "none" }),
    signal,
  });
  if (!res.ok) {
    await res.body?.cancel();
    if (res.status !== 429) throw new ProviderError(`http_${res.status}`);
    const wait = Number(res.headers.get("retry-after"));
    throw new ProviderError("out", o.now() + (wait > 0 ? wait : 60) * 1000);
  }
  return content(await res.json().catch(() => null));
}

async function askWorkersAi(body: object, signal: AbortSignal, o: AskOptions): Promise<unknown> {
  try {
    const input = { ...body, chat_template_kwargs: { enable_thinking: false } };
    const out = await o.ai.run(o.workersAiModel, input, { signal });
    // The binding hands over the raw body when the reply's type is not exactly application/json.
    return content(out instanceof ReadableStream ? await new Response(out).json().catch(() => null) : out);
  } catch (e) {
    const text = String(e);
    // 3036 is the daily free allocation, which returns at 00:00 UTC.
    if (/\b3036\b|daily free allocation/i.test(text)) throw new ProviderError("out", nextDay(o.now()));
    throw new ProviderError(/\b3040\b|capacity/i.test(text) ? "busy" : "error");
  }
}

/** The model's words, from either API's reply. */
function content(reply: unknown): unknown {
  const r = reply as { choices?: { message?: { content?: unknown } }[]; response?: unknown } | null;
  return r?.choices?.[0]?.message?.content ?? r?.response ?? null;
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
