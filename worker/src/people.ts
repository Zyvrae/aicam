import type { Idea } from "./answer.ts";
import { type Crop, findCrop, type Reach, type Shot } from "./crop.ts";

/** x1, y1, x2, y2 in the sent picture, 0 to 1. Found on the phone. Only used for this one scan. */
export type Face = [number, number, number, number];
export interface Seen { faces: Face[]; tap: [number, number] | null }
export type Pick = { idea: Idea; shot: Shot };

const clamp = (v: number) => Math.min(Math.max(v, 0), 1);
const holds = ([x1, y1, x2, y2]: Face, [x, y]: [number, number], room = 0) => x >= x1 - room && x <= x2 + room && y >= y1 - room && y <= y2 + room;

/** The people the photo is about: the one tapped, or everyone at least half as large as the nearest. */
export function mainFaces({ faces, tap }: Seen): Face[] {
  const tapped = tap && faces.find((f) => holds([f[0] - (f[2] - f[0]) * 0.5, f[1] - (f[3] - f[1]) * 0.6, f[2] + (f[2] - f[0]) * 0.5, f[3] + (f[3] - f[1]) * 2], tap));
  if (tapped) return [tapped];
  // They tapped something else, so the photo is about that.
  if (tap) return [];
  const most = Math.max(0, ...faces.map((f) => f[3] - f[1]));
  return faces.filter((f) => f[3] - f[1] >= most * 0.5);
}

/** Whether every head is whole inside the crop, with hair and a little neck. */
export function keepsAll(c: Crop, faces: Face[]): boolean {
  return faces.every(([x1, y1, x2, y2]) => {
    const w = x2 - x1, h = y2 - y1, e = 0.002;
    return clamp(x1 - w * 0.25) >= c.x - e && clamp(x2 + w * 0.25) <= c.x + c.width + e && clamp(y1 - h * 0.35) >= c.y - e && clamp(y2 + h * 0.3) <= c.y + c.height + e;
  });
}

/** Whether the crop's edge runs through a head. Someone wholly outside is not cut. */
const cutsHead = (c: Crop, faces: Face[]) => faces.some((f) => {
  const [x1, y1, x2, y2] = f, w = x2 - x1, h = y2 - y1;
  const touches = x2 + w * 0.25 > c.x && x1 - w * 0.25 < c.x + c.width && y2 + h * 0.3 > c.y && y1 - h * 0.35 < c.y + c.height;
  return touches && !keepsAll(c, [f]);
});

/** The first idea is settled by [order]. Of the others, those that would cut someone's head are left out. */
export function subjectFirst(all: Pick[], seen: Seen, picture: number, finder: number, reach: Reach, wished = false): Pick[] {
  return order(all, seen, picture, finder, reach, wished).filter((p, n) => n === 0 || !cutsHead(p.shot.crop, seen.faces));
}

/** Puts what the user cares about first: what they tapped, else the people. Builds that idea if the AI had none. */
function order(all: Pick[], seen: Seen, picture: number, finder: number, reach: Reach, wished: boolean): Pick[] {
  const { tap } = seen;
  const faces = mainFaces(seen);
  if (!tap && !faces.length) return all;
  // The user said in words what it should be about. That stands, as long as it cuts through nobody.
  if (wished && !tap && all.length && (!isPeople(all[0]!) || keepsAll(all[0]!.shot.crop, faces))) return all;
  const right = faces.length
    // An idea about one of several people is not about them all, even if the photo shows everyone.
    ? (p: Pick) => keepsAll(p.shot.crop, faces) && (!isPeople(p) || faces.every(([x1, y1, x2, y2]) => holds(p.idea.subject.box.map((v) => v / 1000) as Face, [(x1 + x2) / 2, (y1 + y2) / 2], 0.03)))
    : ({ idea, shot }: Pick) => {
        const b = idea.subject.box.map((v) => v / 1000) as Face;
        const { x, y, width, height } = shot.crop;
        return holds(b, tap!, 0.03) && holds([x, y, x + width, y + height], tap!) && (b[2] - b[0]) * (b[3] - b[1]) < 0.6;
      };
  const first = all.filter(right);
  // Of the photos with everyone in them, the one about the people leads.
  if (faces.length) first.sort((a, b) => Number(isPeople(b)) - Number(isPeople(a)));
  const rest = all.filter((p) => !first.includes(p));
  return [...(first.length ? first : [faces.length ? ofPeople(faces, picture, finder, reach) : ofPoint(tap!, picture, finder, reach)]), ...rest].slice(0, 3);
}

const isPeople = ({ idea }: Pick) => idea.subject.kind === "person" || idea.subject.kind === "group";

function ofPeople(faces: Face[], picture: number, finder: number, reach: Reach): Pick {
  const body = faces.map(([x1, y1, x2, y2]) => { const w = x2 - x1, h = y2 - y1; return [x1 - w, y1 - h * 0.45, x2 + w, y2 + h * 1.7]; });
  const box = [Math.min(...body.map((b) => b[0]!)), Math.min(...body.map((b) => b[1]!)), Math.max(...body.map((b) => b[2]!)), Math.max(...body.map((b) => b[3]!))]
    .map((v) => Math.round(clamp(v) * 1000)) as Face;
  // Small people in a big place: the place belongs in the photo, so the view stays.
  const small = Math.max(...faces.map((f) => f[3] - f[1])) < 0.085;
  const one = faces.length === 1;
  const built = make({ kind: one ? "person" : "group", box, placement: "centre", space: small ? "wide" : "tight", facing: "none" }, one ? (small ? "With the view" : "One person") : small ? "Family and view" : "Everyone", picture, finder, small ? { ...reach, limit: 1 } : reach);
  // Should the crop still cut someone, the view as it is does not.
  return keepsAll(built.shot.crop, faces) ? built : make({ ...built.idea.subject }, built.idea.name, picture, finder, { ...reach, limit: 1 });
}

const ofPoint = ([x, y]: [number, number], picture: number, finder: number, reach: Reach) =>
  make({ kind: "thing", box: [x - 0.12, y - 0.12, x + 0.12, y + 0.12].map((v) => Math.round(clamp(v) * 1000)) as Face, placement: "centre", space: "medium", facing: "none" }, "Your subject", picture, finder, reach);

const make = (subject: Idea["subject"], name: string, picture: number, finder: number, reach: Reach): Pick =>
  ({ idea: { name, subject, tip: "", reason: "", tipKind: "none" }, shot: findCrop(subject, picture, finder, reach) });
