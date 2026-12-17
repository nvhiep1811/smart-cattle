import { readingNumber } from '../../../i18n/fieldNumber.ts';
import { CLOSE_UPS, SIDES, type Side } from '../../../lib/skinSetSlots.ts';
import type { SkinSetDraft } from '@/features/health';

/**
 * Nhập bò, cow by cow (canvas "Nhập bò"): which cow is next, how far the intake is, the keypad's typing and what the
 * AI said of a cow's skin. Pure, so the screen and the tests share it.
 */

/**
 * One skin photo of a cow's set (V200): a plain photo of one side (angle), or an AI close-up (with what the model said)
 * pinned on a side photo (side, pinX, pinY). Photos taken before sets have neither.
 */
export type RunScan = {
  kind: 'AI' | 'PHOTO';
  label: 'LSD' | 'HEALTHY' | null;
  needsReview: boolean | null;
  reasons: string[];
  angle?: Side | null;
  side?: Side | null;
  pinX?: number | null;
  pinY?: number | null;
};
export type RunLine = {
  position: number;
  /** null while the number of a cow that arrived with its own tag is still to be read off it. */
  earTagCode: string | null;
  recordedAt: string | null;
  healthy: boolean | null;
  isolation: boolean;
  scans: RunScan[];
};

/** What a scan says, worst first: a suspected LSD, a photo to take again, a result to look at, a clear skin. */
export type Verdict = 'lsd' | 'retake' | 'unsure' | 'clear';
export type Field = 'kg' | 'temp';

const RETAKE = [
  'LOW_RESOLUTION',
  'BLUR_SUSPECTED',
  'UNDEREXPOSURE_SUSPECTED',
  'OVEREXPOSURE_SUSPECTED',
];

export function scanVerdict(scan: RunScan): Verdict {
  if (scan.label === 'LSD') return 'lsd';
  if (scan.reasons.some((r) => RETAKE.includes(r))) return 'retake';
  if (scan.reasons.includes('LOW_CONFIDENCE') || scan.reasons.includes('RESULT_REQUIRES_REVIEW'))
    return 'unsure';
  return 'clear';
}

const RANK: Record<Verdict, number> = { lsd: 3, retake: 2, unsure: 1, clear: 0 };

/** The AI scans of a cow's skin photos: plain photos say nothing of the skin. */
export const aiScans = <S extends RunScan>(scans: S[]): S[] => scans.filter((s) => s.kind === 'AI');

/** A cow's skin by its worst AI scan: one photo of a lump is enough to flag it. */
export function cowVerdict(scans: RunScan[]): Verdict | null {
  const ai = aiScans(scans);
  if (ai.length === 0) return null;
  return ai.map(scanVerdict).reduce((a, b) => (RANK[b] > RANK[a] ? b : a));
}

/** A cow's set of skin photos: five at most, AI scans and plain photos together (the server holds the same). */

/** A tag number as the server keeps it (letters, digits and dashes, in capitals), or null when it is not one. */
export function readTagCode(text: string): string | null {
  const code = text.trim().toUpperCase();
  return code.length > 0 && code.length <= 80 && /^[A-Z0-9][A-Z0-9-]*$/.test(code) ? code : null;
}

/** The photo's problem when it should be taken again, for the comment. */
export function retakeReason(scan: RunScan): 'blur' | 'dark' | 'bright' | 'small' | null {
  if (scan.reasons.includes('BLUR_SUSPECTED')) return 'blur';
  if (scan.reasons.includes('UNDEREXPOSURE_SUSPECTED')) return 'dark';
  if (scan.reasons.includes('OVEREXPOSURE_SUSPECTED')) return 'bright';
  if (scan.reasons.includes('LOW_RESOLUTION')) return 'small';
  return null;
}

/** A cow's skin set is whole: a photo of each side and two close-ups, each the AI suspects placed (none read healthy). */
export const setWhole = (scans: RunScan[]) =>
  scans.filter((s) => s.angle).length === SIDES.length &&
  aiScans(scans).length === CLOSE_UPS &&
  aiScans(scans).every((s) => (s.label === 'LSD') === (s.side != null));

/** A cow is done once it has its tag number, is recorded and its skin set is whole. */
export const isDone = (l: RunLine) =>
  l.earTagCode != null && l.recordedAt != null && setWhole(l.scans);

/** The server's photos of a cow as its skin set (photos taken before sets left out); each photo's picture by its id. */
export function intakeSet(
  scans: (RunScan & { id: string; confidence: number | null })[],
  uriOf: (id: string) => string,
): SkinSetDraft {
  const photo = (id: string) => ({ uri: uriOf(id), width: 0, height: 0 });
  return {
    sides: SIDES.flatMap((side) =>
      scans
        .filter((s) => s.angle === side)
        .map((s) => ({ side, photo: photo(s.id), state: 'done' as const, id: s.id })),
    ),
    closeUps: aiScans(scans).map((s) => ({
      key: s.id,
      side: s.side ?? null,
      pin: s.side ? { x: s.pinX ?? 0, y: s.pinY ?? 0 } : null,
      photo: photo(s.id),
      state: 'done' as const,
      id: s.id,
      label: s.label,
      confidence: s.confidence,
    })),
  };
}

/** A recorded cow the owner should look at: not healthy, put in isolation, or a skin flag. */
export function needsLook(l: RunLine): boolean {
  if (l.recordedAt == null) return false;
  const v = cowVerdict(l.scans);
  return l.healthy === false || l.isolation || v === 'lsd' || v === 'retake';
}

export function progress(lines: RunLine[]) {
  const done = lines.filter(isDone).length;
  return {
    done,
    total: lines.length,
    look: lines.filter(needsLook).length,
    full: lines.length > 0 && done === lines.length,
  };
}

/** The cow to work on: the one asked for if it is still open, else the first open one after it, else the first open. */
export function nextOpen(lines: RunLine[], after?: number): number | null {
  const open = lines.filter((l) => !isDone(l)).map((l) => l.position);
  if (open.length === 0) return null;
  if (after == null) return open[0];
  return open.find((p) => p > after) ?? open[0];
}

export function readNumber(text: string): number | null {
  if (!text || /[.,]$/.test(text)) return null;
  const n = Number(text.replace(',', '.'));
  return Number.isFinite(n) ? n : null;
}

/** The value as it is typed back into its row. */
export const writeNumber = (n: number | null) => (n == null ? '' : readingNumber(n));

/** Plausible readings of a cow, as Cập nhật thông số takes them: 20–2000 kg, 35–42 °C. */
export function inRange(field: Field, n: number | null): boolean {
  if (n == null) return false;
  return field === 'kg' ? n >= 20 && n <= 2000 : n >= 35 && n <= 42;
}

/** A cow of the intake as typed: its numbers, Khoẻ, its signs, and whether the server sees signs of illness in it. */
export interface CowTyped {
  temp: string;
  kg: string;
  well: boolean;
  signs: string[];
  others: string[];
  flagged: boolean;
}

/** What still keeps the cow from being saved, in the form's order: temperature, weight, the condition. */
export function intakeMissing(c: CowTyped): ('temp' | 'kg' | 'condition')[] {
  const out: ('temp' | 'kg' | 'condition')[] = [];
  if (!inRange('temp', readNumber(c.temp))) out.push('temp');
  if (!inRange('kg', readNumber(c.kg))) out.push('kg');
  if (intakeHealthy(c) == null) out.push('condition');
  return out;
}

/**
 * The condition sent for the cow (V199): Khoẻ only with no sign of illness the server sees; signs ticked or typed, or
 * the signals, are not healthy; else none chosen yet.
 */
export function intakeHealthy(c: CowTyped): boolean | null {
  if (c.flagged || c.signs.length > 0 || c.others.length > 0) return false;
  return c.well ? true : null;
}

const plain = (s: string) => s.toUpperCase().replace(/[^A-Z0-9]/g, '');
const compactZeros = (s: string) => s.replace(/0+(?=\d)/g, '');
const isSubsequence = (needle: string, haystack: string): boolean => {
  let i = 0;
  for (let j = 0; j < haystack.length && i < needle.length; j++) {
    if (haystack[j] === needle[i]) i++;
  }
  return i === needle.length;
};

/**
 * The task's tags a typed number may name, for a tag too dirty to scan: the code itself first, then codes ending with
 * it ("123" → SC-28123), else codes holding it; at most `limit`, in code order. Nothing typed names none.
 */
export function findTags(typed: string, codes: string[], limit = 6): string[] {
  const q = plain(typed);
  if (!q) return [];
  const sorted = [...codes].sort((a, b) => a.localeCompare(b));
  const exact = sorted.filter((c) => plain(c) === q);
  const tail = sorted.filter((c) => plain(c) !== q && plain(c).endsWith(q));
  const hits =
    exact.length + tail.length > 0
      ? [...exact, ...tail]
      : sorted.filter((c) => plain(c).includes(q));
  return hits.slice(0, limit);
}

/**
 * Near-match ear-tag search across a whole farm: ranks exact → suffix ("01" → BL-001) → prefix → substring ("01" →
 * BL-010) → leading-zero shorthand ("BL1" → BL-001) → ordered subsequence ("SC3" → SC-28003), deduplicated up to limit.
 */
export function searchFarmTags(typed: string, codes: string[], limit = 6): string[] {
  const q = plain(typed);
  if (!q) return [];
  const qCompact = compactZeros(q);
  const sorted = [...new Set(codes)].sort((a, b) => a.localeCompare(b));
  const picked: string[] = [];
  const seen = new Set<string>();
  const add = (predicate: (norm: string) => boolean) => {
    for (const c of sorted) {
      if (picked.length >= limit) return;
      if (seen.has(c)) continue;
      if (predicate(plain(c))) {
        seen.add(c);
        picked.push(c);
      }
    }
  };
  add((n) => n === q);
  add((n) => n.endsWith(q));
  add((n) => n.startsWith(q));
  add((n) => n.includes(q));
  add((n) => compactZeros(n) === qCompact || compactZeros(n).endsWith(qCompact));
  if (q.length >= 2) {
    add((n) => isSubsequence(q, n));
  }
  return picked;
}

/**
 * The intake's tag a scanned code names: the same code (spaces, dashes and case aside), a code inside the read text (a
 * QR with more in it), or the same number when the barcode carries the digits only; null when it is none of them.
 */
export function matchTag(read: string, codes: string[]): string | null {
  const data = plain(read);
  if (!data) return null;
  const exact = codes.find((c) => plain(c) === data);
  if (exact) return exact;
  const inside = codes.filter((c) => plain(c).length > 0 && data.includes(plain(c)));
  if (inside.length === 1) return inside[0];
  const digits = data.replace(/\D/g, '');
  const same = codes.filter((c) => digits.length > 0 && plain(c).replace(/\D/g, '') === digits);
  return same.length === 1 ? same[0] : null;
}
