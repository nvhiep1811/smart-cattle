import { i18n, translate } from '@smartcattle/i18n';
// A cow's skin set, the same at its intake and in every "Cập nhật thông số" (the server holds it, V200, V201): a photo of
// each side of the whole cow (Trái, Trước, Phải, Sau), and two AI close-ups of its skin. A close-up the AI suspects of
// LSD (any confidence) is placed once read: pinned on the photo of the side it was taken on (x, y as fractions of that
// photo, 0 at its left and top). One it reads healthy is a sign of health and is never placed.

import type { Photo } from '../../../api/scan.api';

export const SIDES = ['LEFT', 'FRONT', 'RIGHT', 'REAR'] as const;
export type Side = (typeof SIDES)[number];
export const SIDE_LABEL: Record<Side, string> = {
  get LEFT() {
    return translate(/*i18n*/ { id: 'field.skinSet.left', message: 'Trái' });
  },
  get FRONT() {
    return translate(/*i18n*/ { id: 'field.skinSet.front', message: 'Trước' });
  },
  get RIGHT() {
    return translate(/*i18n*/ { id: 'field.skinSet.right', message: 'Phải' });
  },
  get REAR() {
    return translate(/*i18n*/ { id: 'field.skinSet.rear', message: 'Sau' });
  },
};
export const CLOSE_UPS = 2;

export type Pin = { x: number; y: number };
export type ShotState = 'wait' | 'done' | 'error';

/** A side photo: going up (wait), kept by the server (done, with its id) or failed. */
export type SideShot = { side: Side; photo: Photo; state: ShotState; id: string | null };

/**
 * An AI close-up: the photo, what the server made of it (its scan's id and label once read) and, for one the AI suspects,
 * where it was placed (none until then; none ever for one read healthy).
 */
export type CloseShot = {
  key: string;
  side: Side | null;
  pin: Pin | null;
  photo: Photo;
  state: ShotState;
  id: string | null;
  /** Server expiry timestamp (ISO-8601) for temporary diagnosis previews (15m TTL). */
  expiresAt?: string | null;
  label?: 'LSD' | 'HEALTHY' | null;
  confidence?: number | null;
  /** The AI could not read it (not cow skin, no AI left): it must be taken again. */
  out?: string | null;
};

/** Safety buffer before server preview TTL elapses so submit never races expiry. */
export const PREVIEW_EXPIRY_BUFFER_MS = 30_000;
/** Legacy drafts saved before expiresAt existed: conservatively treat as expired after 14 minutes. */
export const LEGACY_PREVIEW_TTL_MS = 14 * 60 * 1000;

/** True when a close-up holds a temporary preview id whose server TTL has elapsed (or is about to). */
export function isPreviewExpired(
  shot: Pick<CloseShot, 'id' | 'expiresAt'>,
  nowMs = Date.now(),
  bufferMs = PREVIEW_EXPIRY_BUFFER_MS,
): boolean {
  if (!shot.id || !shot.expiresAt) return false;
  const expiresMs = Date.parse(shot.expiresAt);
  return Number.isFinite(expiresMs) && expiresMs <= nowMs + bufferMs;
}

/**
 * Sanitizes a persisted skin-set draft when reopened:
 * 1) Never restores orphaned 'wait' states (no upload is active after unmount/restart → avoids infinite spinners).
 * 2) Drops expired temporary AI previews (and legacy previews without expiresAt older than 14m)
 *    so stale close-ups never block the two close-up slots or lock retaking side photos.
 */
export function sanitizeRestoredSkinSet(
  d: SkinSetDraft,
  savedAt: number,
  nowMs = Date.now(),
): SkinSetDraft {
  const legacyExpired = Number.isFinite(savedAt) && nowMs - savedAt >= LEGACY_PREVIEW_TTL_MS;
  return {
    sides: d.sides.map((s) => (s.state === 'wait' ? { ...s, state: 'error' as const } : s)),
    closeUps: d.closeUps.flatMap((c) => {
      if (c.state === 'wait') return [{ ...c, state: 'error' as const }];
      if (c.state === 'done' && c.id && !c.out) {
        const expired = c.expiresAt ? isPreviewExpired(c, nowMs) : legacyExpired;
        if (expired) return [];
      }
      return [c];
    }),
  };
}

/** Clears pins placed on a side whose photo was just retaken so the close-up is re-pinned on the new photo. */
export function unpinSide(d: SkinSetDraft, side: Side): SkinSetDraft {
  if (!d.closeUps.some((c) => c.side === side)) return d;
  return {
    ...d,
    closeUps: d.closeUps.map((c) => (c.side === side ? { ...c, side: null, pin: null } : c)),
  };
}

export type SkinSetDraft = { sides: SideShot[]; closeUps: CloseShot[] };

export const emptySet = (): SkinSetDraft => ({ sides: [], closeUps: [] });

export const sideShot = (d: SkinSetDraft, side: Side) =>
  d.sides.find((s) => s.side === side) ?? null;

/** The sides with a photo kept (a close-up may go on them). */
export const photographed = (d: SkinSetDraft): Side[] =>
  SIDES.filter((s) => d.sides.some((x) => x.side === s && x.state === 'done'));

/** A side photographed (again: it replaces the one before). */
export function putSide(d: SkinSetDraft, shot: SideShot): SkinSetDraft {
  const sides = [...d.sides.filter((s) => s.side !== shot.side), shot];
  return { ...d, sides: SIDES.flatMap((s) => sides.filter((x) => x.side === s)) };
}

/** A side photo taken off, unless a close-up is pinned on it (that goes first). */
export function dropSide(d: SkinSetDraft, side: Side): SkinSetDraft {
  if (d.closeUps.some((c) => c.side === side)) return d;
  return { ...d, sides: d.sides.filter((s) => s.side !== side) };
}

/** Close-ups are taken once the four sides are photographed (one the AI suspects is placed on them), two at most. */
export const canCloseUp = (d: SkinSetDraft) =>
  d.closeUps.length < CLOSE_UPS && photographed(d).length === SIDES.length;

/** A close-up the AI suspects of LSD (and could read): it is placed on the cow. */
export const suspected = (c: CloseShot) => c.label === 'LSD' && !c.out;

/** A close-up taken (placed after, if the AI suspects it): two at most. */
export function addCloseUp(d: SkinSetDraft, shot: CloseShot): SkinSetDraft {
  if (d.closeUps.length >= CLOSE_UPS) return d;
  return { ...d, closeUps: [...d.closeUps, shot] };
}

/** A close-up the AI suspects placed (again) on a photographed side; one read healthy is never placed. */
export function pinCloseUp(d: SkinSetDraft, key: string, side: Side, pin: Pin): SkinSetDraft {
  const c = d.closeUps.find((x) => x.key === key);
  if (!c || !suspected(c) || !photographed(d).includes(side)) return d;
  return updateCloseUp(d, key, { side, pin });
}

export function updateCloseUp(
  d: SkinSetDraft,
  key: string,
  change: Partial<CloseShot>,
): SkinSetDraft {
  return { ...d, closeUps: d.closeUps.map((c) => (c.key === key ? { ...c, ...change } : c)) };
}

export function updateSide(d: SkinSetDraft, side: Side, change: Partial<SideShot>): SkinSetDraft {
  return { ...d, sides: d.sides.map((s) => (s.side === side ? { ...s, ...change } : s)) };
}

export const dropCloseUp = (d: SkinSetDraft, key: string): SkinSetDraft => ({
  ...d,
  closeUps: d.closeUps.filter((c) => c.key !== key),
});

// Pending photos occupy a slot, but a failed scan must be retried before it can count.
export const countedCloseUps = (set: SkinSetDraft) =>
  set.closeUps.filter((shot) => !shot.out && shot.state !== 'error').length;

/** What the set still lacks, in the worker's words: each side not photographed, the close-ups short, a suspect unplaced. */
export function skinMissing(
  d: SkinSetDraft,
  labels = {
    side: (s: Side) =>
      i18n.locale === 'en' ? `${SIDE_LABEL[s]} side` : `Mặt ${SIDE_LABEL[s].toLowerCase()}`,
    closeUps: (count: number) =>
      i18n.locale === 'en'
        ? `${count} skin close-up${count === 1 ? '' : 's'}`
        : `${count} ảnh cận da`,
    position: translate(/*i18n*/ { id: 'field.skinSet.pin', message: 'Vị trí ảnh AI' }),
  },
): string[] {
  const sides = SIDES.filter((s) => !d.sides.some((x) => x.side === s)).map(labels.side);
  const short = CLOSE_UPS - countedCloseUps(d);
  const unplaced = d.closeUps.some((c) => suspected(c) && c.pin == null);
  return [
    ...sides,
    ...(short > 0 ? [labels.closeUps(short)] : []),
    ...(unplaced ? [labels.position] : []),
  ];
}

/** Whole, every photo kept by the server, none the AI could not read: the set may go. */
export const skinReady = (d: SkinSetDraft) =>
  skinMissing(d).length === 0 &&
  [...d.sides, ...d.closeUps].every((s) => s.state === 'done' && s.id != null) &&
  d.closeUps.every((c) => !c.out);

/** A tap at (x, y) on a photo shown whole at width × height: where on it, to three decimals, inside it; null if unplaceable. */
export function pinAt(x: number, y: number, width: number, height: number): Pin | null {
  // A tap the platform could not place is no pin (never NaN sent as a pin of nothing).
  if (![x, y, width, height].every(Number.isFinite) || width <= 0 || height <= 0) return null;
  const at = (v: number, size: number) =>
    Math.round(Math.min(1, Math.max(0, v / size)) * 1000) / 1000;
  return { x: at(x, width), y: at(y, height) };
}
