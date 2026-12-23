// The automatic Look. The model suggests, these rules decide. The app draws it.

/** Our ten Looks, with what each is for. The names must match the app's. */
export const looks = {
  Chalk: "pale and soft, for bright airy scenes",
  Monsoon: "cool and muted, for rain, mist and greenery",
  Kulfi: "creamy pastels, for sweets, children and soft daylight",
  Brass: "deep gold, for sunsets, lamps and old buildings",
  "Night bus": "cool and deep, for city nights",
  Pepper: "strong black and white, for bold shapes and shadows",
  Tarmac: "faded and gritty, for streets and concrete",
  Verandah: "gentle warmth, for people, food and home",
  Neon: "vivid, for signs, markets and festivals",
  Slate: "quiet black and white, for calm portraits and fog",
} as const;

export const adjustments = ["exposure", "contrast", "highlights", "shadows", "warmth", "saturation"] as const;
export interface Look {
  look: string;
  strength: number;
  adjust: Record<(typeof adjustments)[number], number>;
}

const most = 30;
/** With people, skin comes first. */
const mostStrengthPeople = 60;
const mostColourPeople = 10;

export function readLook(a: Record<string, unknown>, people: boolean): Look {
  const asked = typeof a.look === "string" ? a.look.trim().toLowerCase() : "";
  let look = Object.keys(looks).find((name) => name.toLowerCase() === asked) ?? "none";
  if (people && look === "Neon") look = "none";
  const strength = look === "none" ? 0 : whole(a.strength, 0, people ? mostStrengthPeople : 100, 50);

  const given = (typeof a.adjust === "object" && a.adjust !== null ? a.adjust : {}) as Record<string, unknown>;
  const adjust = Object.fromEntries(adjustments.map((name) => {
    const colour = name === "warmth" || name === "saturation";
    const limit = !colour ? most : look === "Pepper" || look === "Slate" ? 0 : people ? mostColourPeople : most;
    return [name, whole(given[name], -limit, limit, 0)];
  })) as Look["adjust"];
  return { look, strength, adjust };
}

function whole(v: unknown, lo: number, hi: number, otherwise: number): number {
  const n = typeof v === "number" && !Number.isNaN(v) ? v : otherwise;
  // "+ 0" turns -0 into 0.
  return Math.round(Math.min(Math.max(n, lo), hi)) + 0;
}
