// Turns "what and where" into the picture to take. Pure maths.
// Units: the sent picture is 1 wide and 1 high. A crop may reach a little outside it.

export const placements = ["centre", "left_third", "right_third", "upper_third", "lower_third"] as const;
export const spaces = ["tight", "medium", "wide"] as const;
export const facings = ["left", "right", "none"] as const;

export interface Subject {
  /** x1, y1, x2, y2 from the top left, 0 to 1000. */
  box: [number, number, number, number];
  placement: (typeof placements)[number];
  space: (typeof spaces)[number];
  facing: (typeof facings)[number];
}
export interface Crop { x: number; y: number; width: number; height: number }
export interface Shot { crop: Crop; zoom: number; alreadyGood: boolean }

/** How much of the crop the subject fills, on the side that fits worst. */
const fill = { tight: 0.6, medium: 0.4, wide: 0.25 };
/** Clear space around the subject, as a share of the crop. More above, for heads. */
const sideRoom = 0.03;
const headRoom = 0.08;
/** Extra room in front of a centred subject that looks to one side. */
const lead = 0.07;
/** A box this close to the foot of the picture is cut off by it. */
const foot = 0.985;
/** How far the crop's middle may lie outside the picture. */
const outside = 0.1;
/** Nearly what the user already sees. */
const nearZoom = 1.15;
const nearShift = 0.06;

const clamp = (v: number, lo: number, hi: number) => Math.min(Math.max(v, lo), hi);
const round = (v: number) => Math.round(v * 1e4) / 1e4;

/**
 * @param picture width / height of the picture that was sent
 * @param finder width / height of the finder
 * @param maxZoom how much closer the app can still go. At least 1
 */
export function findCrop(subject: Subject, picture: number, finder: number, maxZoom: number): Shot {
  const [x1, y1, x2, y2] = subject.box.map((v) => v / 1000) as Subject["box"];
  // The finder's shape at its largest inside the picture. The app sends exactly that.
  const viewW = Math.min(1, finder / picture);
  const viewH = Math.min(1, picture / finder);

  const wanted = Math.max((x2 - x1) / viewW, (y2 - y1) / viewH) / fill[subject.space];
  const scale = clamp(wanted, 1 / Math.max(1, maxZoom), 1);
  const width = viewW * scale;
  const height = viewH * scale;

  const cutAtFoot = y2 >= foot;
  const x = middle((x1 + x2) / 2, (x2 - x1) / 2, width, across(subject), sideRoom, sideRoom, 0.5);
  let y = middle((y1 + y2) / 2, (y2 - y1) / 2, height, down(subject), headRoom, cutAtFoot ? 0 : sideRoom, 1);
  // Someone seen from the waist up stays so: do not tilt down into the unseen.
  if (cutAtFoot) y = Math.min(y, 1 - height / 2);

  return {
    crop: { x: round(x - width / 2), y: round(y - height / 2), width: round(width), height: round(height) },
    zoom: round(1 / scale),
    alreadyGood: 1 / scale <= nearZoom
      && Math.abs(x - 0.5) <= nearShift * viewW
      && Math.abs(y - 0.5) <= nearShift * viewH,
  };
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
function middle(at: number, half: number, size: number, wanted: number, before: number, after: number, spare: number): number {
  const h = half / size;
  const lo = h + before;
  const hi = 1 - h - after;
  const place = lo <= hi ? clamp(wanted, lo, hi) : h >= 0.5 ? 0.5 : h + (1 - 2 * h) * spare;
  return clamp(at + (0.5 - place) * size, -outside, 1 + outside);
}
