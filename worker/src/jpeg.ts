/** Reads a JPEG's size from its header, without decoding it. Null if it is not a usable JPEG. */
export function jpegSize(bytes: Uint8Array): { width: number; height: number } | null {
  if (bytes.length < 4 || bytes[0] !== 0xff || bytes[1] !== 0xd8) return null;
  const at = (i: number) => bytes[i] ?? 0;
  let i = 2;
  while (i + 9 < bytes.length) {
    if (at(i) !== 0xff) return null;
    const marker = at(i + 1);
    if (marker === 0xff) { i++; continue; }
    // Start of frame: every kind except the tables that share its range.
    if (marker >= 0xc0 && marker <= 0xcf && marker !== 0xc4 && marker !== 0xc8 && marker !== 0xcc) {
      const height = at(i + 5) * 256 + at(i + 6);
      const width = at(i + 7) * 256 + at(i + 8);
      return width > 0 && height > 0 ? { width, height } : null;
    }
    if (marker === 0xda || marker === 0xd9) return null;
    const length = at(i + 2) * 256 + at(i + 3);
    if (length < 2) return null;
    i += 2 + length;
  }
  return null;
}
