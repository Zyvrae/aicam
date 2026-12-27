// What the picture shows and how it feels, one word each. The phone picks Looks from them. The app knows the same words.
export const scenes = ["people", "food", "nature", "city", "night", "home", "animal", "thing"] as const;
export const moods = ["calm", "cheerful", "warm", "cool", "nostalgic", "dramatic"] as const;
export interface Feel { place: (typeof scenes)[number] | ""; mood: (typeof moods)[number] | "" }

const word = <T extends string>(v: unknown, known: readonly T[]): T | "" => known.find((k) => typeof v === "string" && k === v.trim().toLowerCase()) ?? "";

export const readFeel = (a: Record<string, unknown>): Feel => ({ place: word(a.place, scenes), mood: word(a.mood, moods) });
