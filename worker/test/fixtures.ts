/** Made-up answers and pictures. Tests never call a real AI. */
export const idea = {
  subject: "Red cabin", kind: "thing", box: [400, 400, 520, 520], placement: "right_third",
  space: "medium", facing: "none", tip: "Step left for softer light", tip_kind: "light", reason: "The red stands out from the snow",
};
export const good = {
  scene: "Low sun on snow", found: true, people: false, ideas: [idea],
  adjust: { exposure: 5, contrast: 0, highlights: -10, shadows: 10, warmth: 5, saturation: 0 }, look: "Chalk", strength: 50, nothing_tip: "",
};
export const withIdea = (more: object) => ({ ...good, ideas: [{ ...idea, ...more }] });

/** The header of a JPEG with some metadata before the size, padded to [length] bytes. */
export function jpeg(width: number, height: number, length = 2000): Uint8Array<ArrayBuffer> {
  const b = new Uint8Array(length);
  b.set([
    0xff, 0xd8, 0xff, 0xe0, 0, 16, 0x4a, 0x46, 0x49, 0x46, 0, 1, 1, 0, 0, 1, 0, 1, 0, 0,
    0xff, 0xc0, 0, 17, 8, height >> 8, height & 255, width >> 8, width & 255, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1,
    0xff, 0xda, 0, 12,
  ]);
  return b;
}

export const reply = (answer: unknown) => ({ choices: [{ message: { content: typeof answer === "string" ? answer : JSON.stringify(answer) } }] });
