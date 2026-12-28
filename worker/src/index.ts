import { DurableObject } from "cloudflare:workers";
import { type Board, type Event, noted } from "./board.ts";
import { isPrivate, nextDay, type Provider } from "./providers.ts";
import { scan } from "./scan.ts";
import page from "./try.html";

interface Env {
  AI: Ai;
  INSTALL_LIMIT: RateLimit;
  ADDRESS_LIMIT: RateLimit;
  ALLOWANCE: DurableObjectNamespace<Allowance>;
  SCANNING: string;
  DAILY_SCANS: number;
  PROVIDERS: Provider[];
  TOTAL_TIMEOUT_MS: number;
}

// Pasted keys often bring a line break along.
const secretOf = (env: Env) => (name: string) => {
  const v = (env as unknown as Record<string, unknown>)[name];
  return typeof v === "string" ? v.trim() || undefined : undefined;
};

export default {
  async fetch(request, env, ctx): Promise<Response> {
    const { pathname } = new URL(request.url);
    if (pathname === "/v1/scan" || pathname === "/v1/grade") {
      if (request.method !== "POST") return new Response("Use POST", { status: 405, headers: { allow: "POST" } });
      const allowance = (key: string) => env.ALLOWANCE.get(env.ALLOWANCE.idFromName(key));
      const shared = () => allowance("services");
      return scan(request, {
        now: Date.now,
        fetch: (input, init) => fetch(input, init),
        ai: env.AI as never,
        providers: env.PROVIDERS,
        secret: secretOf(env),
        board: () => shared().board(),
        note: (id, e) => ctx.waitUntil(shared().note(id, e)),
        totalTimeoutMs: Number(env.TOTAL_TIMEOUT_MS),
        scanning: env.SCANNING === "on",
        installLimit: async (key) => (await env.INSTALL_LIMIT.limit({ key })).success,
        addressLimit: async (key) => (await env.ADDRESS_LIMIT.limit({ key })).success,
        take: (key) => allowance(key).take(Number(env.DAILY_SCANS)),
        giveBack: (key) => ctx.waitUntil(allowance(key).giveBack()),
        log: (line) => console.log(line),
      }, pathname === "/v1/grade");
    }
    if (pathname === "/try" && request.method === "GET") return tryPage(env);
    return new Response("Not found", { status: 404 });
  },
} satisfies ExportedHandler<Env>;

function tryPage(env: Env): Response {
  const nonce = crypto.randomUUID();
  const list = env.PROVIDERS.filter((p) => p.on).map((p) =>
    ({ id: p.id, name: p.name, private: isPrivate(p), ready: p.address === "workers_ai" || secretOf(env)(p.secret ?? "") !== undefined }));
  const json = JSON.stringify(list).replaceAll("<", "\\u003c");
  return new Response(page.replaceAll("NONCE", nonce).replace("SERVICES", () => json), {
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

/**
 * Counts one install's scans today. Found by a hash of the install ID, and holds only the count.
 * One more, "services", remembers how the AI services are doing. It knows nothing about who asked.
 */
export class Allowance extends DurableObject<Env> {
  async board(): Promise<Board> { return (await this.ctx.storage.get<Board>("board")) ?? {}; }

  async note(id: string, e: Event): Promise<void> {
    const board = await this.board();
    await this.ctx.storage.put("board", { ...board, [id]: noted(board[id], e, Date.now()) });
  }

  async take(most: number): Promise<{ left: number } | { again: number }> {
    const again = nextDay(Date.now());
    const today = await this.today(again);
    if (today >= most) return { again };
    await this.ctx.storage.put({ until: again, used: today + 1 });
    await this.ctx.storage.setAlarm(again);
    return { left: most - today - 1 };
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
