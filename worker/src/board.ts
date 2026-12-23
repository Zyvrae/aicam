/** What is known about each AI service: how often it was asked, how fast it is, and until when to leave it alone. No personal data. */
export interface Standing {
  day: number; today: number;
  minute: number; now: number;
  /** Leave it alone until then. [out]: its quota is used up. Otherwise it had trouble, and only goes to the back of the queue. */
  until: number; out: boolean;
  /** Usual time for an answer in ms, 0 if not known. */
  ms: number;
}
export type Board = Record<string, Standing>;
export type Event = { asked: true } | { ms: number } | { until: number; out: boolean };

const fresh: Standing = { day: 0, today: 0, minute: 0, now: 0, until: 0, out: false, ms: 0 };
export const dayOf = (at: number) => Math.floor(at / 86_400_000);
export const minuteOf = (at: number) => Math.floor(at / 60_000);

export function noted(old: Standing | undefined, e: Event, at: number): Standing {
  const s = { ...(old ?? fresh) };
  if ("asked" in e) {
    s.today = (s.day === dayOf(at) ? s.today : 0) + 1; s.day = dayOf(at);
    s.now = (s.minute === minuteOf(at) ? s.now : 0) + 1; s.minute = minuteOf(at);
  } else if ("ms" in e) {
    s.ms = Math.round(s.ms ? s.ms * 0.7 + e.ms * 0.3 : e.ms);
    if (!s.out) s.until = 0;
  } else { s.until = Math.max(e.until, s.until); s.out = e.out; }
  return s;
}

/** When this service has quota again. Null if it has some now. */
export function outUntil(s: Standing | undefined, limits: { perDay?: number; perMinute?: number }, at: number): number | null {
  if (!s) return null;
  if (s.out && s.until > at) return s.until;
  if (limits.perDay && s.day === dayOf(at) && s.today >= limits.perDay) return (dayOf(at) + 1) * 86_400_000;
  if (limits.perMinute && s.minute === minuteOf(at) && s.now >= limits.perMinute) return (minuteOf(at) + 1) * 60_000;
  return null;
}
