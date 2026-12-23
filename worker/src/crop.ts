// Turns "what and where" into the picture to take. Pure maths.
// Units: the sent picture is 1 wide and 1 high. A crop may reach a little outside it.

export const placements = ["centre", "left_third", "right_third", "upper_third", "lower_third"] as const;
export const spaces = ["tight", "medium", "wide"] as const;
export const facings = ["left", "right", "none"] as const;
export const kinds = ["person", "group", "animal", "food", "thing", "place"] as const;

export interface Subject {
  kind: (typeof kinds)[number];
  /** x1, y1, x2, y2 from the top left, 0 to 1000. */
  box: [number, number, number, number];
  placement: (typeof placements)[number];
  space: (typeof spaces)[number];
  facing: (typeof facings)[number];
}
export interface Crop { x: number; y: number; width: number; height: number }
export interface Shot {
  crop: Crop;
  zoom: number;
  /** Megapixels left in the saved photo. Null if the photo's size is not known. */
  megapixels: number | null;
  alreadyGood: boolean;
  /** The zoom the shot asked for, before any limit. */
  wanted: number;
  /** The shot wanted to be clearly closer than the camera can go. */
  stoppedShort: boolean;
}
/** How close the camera can go. Zooms are relative to the sent view. */
export interface Reach {
  /** Set by the user. Null for automatic. */
  limit: number | null;
  /** Pixels of the photo that would be saved from exactly the sent view. */
  photo: number | null;
  /** As far as this camera zooms at all. */
  most?: number | null;
  /** A real longer lens: the zoom it starts at, and its pixels there. */
  lens: { zoom: number; pixels: number } | null;
}

/** How much of the crop the subject fills, on the side that fits worst. */
const fill: Record<Subject["kind"], Record<Subject["space"], number>> = {
  person: { tight: 0.58, medium: 0.42, wide: 0.25 },
  group: { tight: 0.68, medium: 0.55, wide: 0.35 },
  animal: { tight: 0.65, medium: 0.48, wide: 0.28 },
  food: { tight: 0.85, medium: 0.7, wide: 0.45 },
  thing: { tight: 0.7, medium: 0.5, wide: 0.3 },
  place: { tight: 0.75, medium: 0.55, wide: 0.3 },
};
/** Clear space around the subject, as a share of the crop. More above, for heads. */
const sideRoom = 0.03;
const headRoom = 0.08;
/** Extra room in front of a centred subject that looks to one side. */
const lead = 0.07;
/** A box this close to the foot of the picture is cut off by it. */
const foot = 0.985;
/** The crop stays inside the picture: nobody has seen what is beyond. Only without any zoom, where turning the
 * phone is all that is left, may its middle lie this far outside. */
const outside = 0.1;
/** Less zoom than this is not worth it: the subject already fills enough. */
const leastZoom = 1.25;
const nearShift = 0.06;
/** A subject this far from its place is worth a small zoom of its own. */
const misplaced = 0.12;
const placingZoom = 1.35;
/** The saved photo keeps at least this many pixels. */
export const leastPixels = 3_000_000;
/** The limit when the app says nothing about the camera, and the most we ever ask for. */
const unknownReach = 2;
const mostZoom = 10;

const clamp = (v: number, lo: number, hi: number) => Math.min(Math.max(v, lo), hi);
const round = (v: number) => Math.round(v * 1e4) / 1e4;

/**
 * @param picture width / height of the picture that was sent
 * @param finder width / height of the finder
 */
export function findCrop(subject: Subject, picture: number, finder: number, reach: Reach): Shot {
  const [x1, y1, x2, y2] = subject.box.map((v) => v / 1000) as Subject["box"];
  // The finder's shape at its largest inside the picture. The app sends exactly that.
  const viewW = Math.min(1, finder / picture);
  const viewH = Math.min(1, picture / finder);

  const filled = Math.max((x2 - x1) / viewW, (y2 - y1) / viewH);
  // A wide view of a place is the view itself.
  const wanted = subject.kind === "place" && subject.space === "wide" ? 1 : fill[subject.kind][subject.space] / filled;
  const possible = closest(wanted, reach);
  let zoom = possible < leastZoom ? 1 : possible;
  const seatX = across(subject);
  const seatY = down(subject);
  // Where the subject sits now, in the finder.
  const nowX = ((x1 + x2) / 2 - 0.5) / viewW + 0.5;
  const nowY = ((y1 + y2) / 2 - 0.5) / viewH + 0.5;
  if (zoom === 1 && !(subject.kind === "place" && subject.space === "wide") && Math.max(Math.abs(nowX - seatX), Math.abs(nowY - seatY)) > misplaced) {
    // Room to move the frame inside the picture, as long as the subject still fits well.
    const small = Math.min(closest(placingZoom, reach), 0.8 / filled);
    if (small >= 1.1) zoom = small;
  }
  const width = viewW / zoom;
  const height = viewH / zoom;
  const beyond = reach.limit === 1 ? null : 0;

  const cutAtFoot = y2 >= foot;
  const x = middle((x1 + x2) / 2, (x2 - x1) / 2, width, seatX, sideRoom, sideRoom, 0.5, beyond);
  let y = middle((y1 + y2) / 2, (y2 - y1) / 2, height, seatY, headRoom, cutAtFoot ? 0 : sideRoom, 1, beyond);
  // Someone seen from the waist up stays so: do not tilt down into the unseen.
  if (cutAtFoot) y = Math.min(y, 1 - height / 2);

  const pixels = pixelsAt(zoom, reach);
  return {
    crop: { x: round(x - width / 2), y: round(y - height / 2), width: round(width), height: round(height) },
    zoom: round(zoom),
    megapixels: pixels === null ? null : Math.round(pixels / 1e5) / 10,
    alreadyGood: zoom === 1 && Math.abs(x - 0.5) <= nearShift * viewW && Math.abs(y - 0.5) <= nearShift * viewH,
    wanted: round(Math.max(1, wanted)),
    stoppedShort: wanted > possible * 1.25,
  };
}

/** Pixels in the saved photo at this zoom, from the longest lens that can take it. */
function pixelsAt(zoom: number, { photo, lens }: Reach): number | null {
  if (lens && zoom >= lens.zoom) return lens.pixels / (zoom / lens.zoom) ** 2;
  return photo === null ? null : photo / zoom ** 2;
}

/** As near [wanted] as the camera goes with a photo of a good size. Between two lenses it stays wider. */
function closest(wanted: number, reach: Reach): number {
  const { limit, photo, lens, most } = reach;
  const top = Math.min(wanted, mostZoom, limit ?? Infinity, most ?? Infinity);
  if (limit !== null) return Math.max(1, top);
  if (lens && top >= lens.zoom && lens.pixels >= leastPixels) return Math.min(top, lens.zoom * Math.sqrt(lens.pixels / leastPixels));
  return Math.max(1, Math.min(top, photo === null ? unknownReach : Math.sqrt(photo / leastPixels)));
}

/** How much two crops show the same picture, 0 to 1. */
export function overlap(a: Crop, b: Crop): number {
  const w = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x);
  const h = Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y);
  if (w <= 0 || h <= 0) return 0;
  return (w * h) / (a.width * a.height + b.width * b.height - w * h);
}

/** Where the subject's middle goes across the crop. The room is always on the side it faces. */
function across({ placement, facing }: Subject): number {
  const onSide = placement === "left_third" || placement === "right_third";
  if (facing === "left") return onSide ? 2 / 3 : 0.5 + lead;
  if (facing === "right") return onSide ? 1 / 3 : 0.5 - lead;
  return placement === "left_third" ? 1 / 3 : placement === "right_third" ? 2 / 3 : 0.5;
}

function down({ placement }: Subject): number {
  return placement === "upper_third" ? 1 / 3 : placement === "lower_third" ? 2 / 3 : 0.5;
}

/**
 * The crop's middle on one axis, with the subject as near [wanted] as it goes without being cut.
 * [spare] is where any leftover room goes when the clear space does not fit: 0.5 both sides, 1 all before.
 */
function middle(at: number, half: number, size: number, wanted: number, before: number, after: number, spare: number, beyond: number | null): number {
  const h = half / size;
  const lo = h + before;
  const hi = 1 - h - after;
  const place = lo <= hi ? clamp(wanted, lo, hi) : h >= 0.5 ? 0.5 : h + (1 - 2 * h) * spare;
  const m = at + (0.5 - place) * size;
  return beyond === null ? clamp(m, -outside, 1 + outside) : clamp(m, size / 2, 1 - size / 2);
}
