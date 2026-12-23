import { DurableObject } from "cloudflare:workers";
import { nextDay } from "./providers.ts";
import { scan } from "./scan.ts";
import page from "./try.html";

interface Env {
  AI: Ai;
  INSTALL_LIMIT: RateLimit;
  ADDRESS_LIMIT: RateLimit;
  ALLOWANCE: DurableObjectNamespace<Allowance>;
  GROQ_API_KEY?: string;
  SCANNING: string;
  DAILY_SCANS: number;
  GROQ_MODEL: string;
  WORKERS_AI_MODEL: string;
  GROQ_TIMEOUT_MS: number;
  GROQ_THINKING: string;
  GROQ_FORMAT: string;
  GROQ_BOXES: string;
  TOTAL_TIMEOUT_MS: number;
}

export default {
  async fetch(request, env, ctx): Promise<Response> {
    const { pathname } = new URL(request.url);
    if (pathname === "/v1/scan") {
      if (request.method !== "POST") return new Response("Use POST", { status: 405, headers: { allow: "POST" } });
      const allowance = (key: string) => env.ALLOWANCE.get(env.ALLOWANCE.idFromName(key));
      return scan(request, {
        now: Date.now,
        fetch: (input, init) => fetch(input, init),
        ai: env.AI as never,
        // Pasted keys often bring a line break along.
        groqKey: env.GROQ_API_KEY?.trim(),
        groqModel: env.GROQ_MODEL,
        workersAiModel: env.WORKERS_AI_MODEL,
        groqTimeoutMs: Number(env.GROQ_TIMEOUT_MS),
        groqThinking: env.GROQ_THINKING,
        groqFormat: env.GROQ_FORMAT,
        groqBoxes: env.GROQ_BOXES,
        totalTimeoutMs: Number(env.TOTAL_TIMEOUT_MS),
        scanning: env.SCANNING === "on",
        installLimit: async (key) => (await env.INSTALL_LIMIT.limit({ key })).success,
        addressLimit: async (key) => (await env.ADDRESS_LIMIT.limit({ key })).success,
        take: (key) => allowance(key).take(Number(env.DAILY_SCANS)),
        giveBack: (key) => ctx.waitUntil(allowance(key).giveBack()),
        log: (line) => console.log(line),
      });
    }
    if (pathname === "/try" && request.method === "GET") return tryPage(Boolean(env.GROQ_API_KEY?.trim()));
    return new Response("Not found", { status: 404 });
  },
} satisfies ExportedHandler<Env>;

function tryPage(groqKey: boolean): Response {
  const nonce = crypto.randomUUID();
  return new Response(page.replaceAll("NONCE", nonce).replace("GROQ_KEY", groqKey ? "found" : "missing"), {
    headers: {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "no-store",
      "content-security-policy":
        `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'nonce-${nonce}'; img-src blob:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`,
      "referrer-policy": "no-referrer",
      "x-content-type-options": "nosniff",
      "x-robots-tag": "noindex",
    },
  });
}

/** Counts one install's scans today. Found by a hash of the install ID, and holds only the count. */
export class Allowance extends DurableObject<Env> {
  async take(most: number): Promise<number | null> {
    const again = nextDay(Date.now());
    const today = await this.today(again);
    if (today >= most) return again;
    await this.ctx.storage.put({ until: again, used: today + 1 });
    await this.ctx.storage.setAlarm(again);
    return null;
  }

  async giveBack(): Promise<void> {
    const used = await this.today(nextDay(Date.now()));
    if (used > 0) await this.ctx.storage.put("used", used - 1);
  }

  override async alarm(): Promise<void> { await this.ctx.storage.deleteAll(); }

  private async today(until: number): Promise<number> {
    const s = await this.ctx.storage.get<number>(["until", "used"]);
    return s.get("until") === until ? (s.get("used") ?? 0) : 0;
  }
}
