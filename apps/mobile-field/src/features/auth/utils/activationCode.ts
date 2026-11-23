/** Same alphabet as the server: no 0/O, 1/I, so a code read aloud or off paper is unambiguous. */
const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
export const CODE_LENGTH = 8;

/** Keeps only code characters, upper-cased, at most 8. */
export function cleanCode(raw: string): string {
  return raw
    .toUpperCase()
    .split('')
    .filter((c) => ALPHABET.includes(c))
    .join('')
    .slice(0, CODE_LENGTH);
}

/** "K7QM4XPA" → "K7QM-4XPA" for display. */
export function formatCode(code: string): string {
  return code.length > 4 ? `${code.slice(0, 4)}-${code.slice(4)}` : code;
}

/**
 * The QR on the owner's slip encodes the web link `…/worker-invitation#code=K7QM4XPA`;
 * a bare code is accepted too. Returns null when the scan holds no usable code or is an unrelated URL.
 */
export function codeFromScan(data: string): string | null {
  const trimmed = data.trim();
  if (trimmed.startsWith('http://') || trimmed.startsWith('https://')) {
    const match = /[#?&]code=([A-Za-z0-9-]+)/.exec(trimmed);
    if (!match) return null;
    const code = cleanCode(match[1]);
    return code.length === CODE_LENGTH ? code : null;
  }
  const code = cleanCode(trimmed);
  return code.length === CODE_LENGTH ? code : null;
}
