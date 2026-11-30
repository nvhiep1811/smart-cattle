/**
 * Pure geometry and dock-state helpers for the draggable floating mascot button.
 * Keeps the mascot clamped inside safe container bounds, snaps magnetically to the nearest horizontal edge,
 * and flips its speech bubble inward so it never overflows the screen.
 */

export type DockSide = 'left' | 'right';

export interface MascotDock {
  side: DockSide;
  /** Vertical position ratio inside [minY, maxY]: 0 = top edge, 1 = bottom edge. */
  yRatio: number;
}

export interface MascotBoundsInput {
  width: number;
  height: number;
  size: number;
  marginX: number;
  marginTop: number;
  marginBottom: number;
}

export interface MascotBounds {
  minX: number;
  maxX: number;
  minY: number;
  maxY: number;
  width: number;
  height: number;
  size: number;
}

export interface SnappedMascot extends MascotDock {
  x: number;
  y: number;
}

export const MASCOT_DOCK_STORAGE_KEY = 'smartcattle:mascot-dock:v1';
export const MASCOT_BUBBLE_AUTO_HIDE_MS = 4500;

const VELOCITY_X_FACTOR = 0.08;
const VELOCITY_Y_FACTOR = 0.06;

export function clampNumber(value: number, min: number, max: number): number {
  'worklet';
  if (value < min) return min;
  if (value > max) return max;
  return value;
}

export function defaultMascotDock(): MascotDock {
  'worklet';
  return { side: 'right', yRatio: 1 };
}

export function mascotBounds(input: MascotBoundsInput): MascotBounds {
  'worklet';
  const minX = input.marginX;
  const maxX = Math.max(minX, input.width - input.marginX - input.size);
  const minY = input.marginTop;
  const maxY = Math.max(minY, input.height - input.marginBottom - input.size);
  return {
    minX,
    maxX,
    minY,
    maxY,
    width: input.width,
    height: input.height,
    size: input.size,
  };
}

export function resolveMascotPosition(dock: MascotDock, bounds: MascotBounds): { x: number; y: number } {
  'worklet';
  const ratio = Number.isFinite(dock.yRatio) ? clampNumber(dock.yRatio, 0, 1) : 1;
  return {
    x: dock.side === 'left' ? bounds.minX : bounds.maxX,
    y: bounds.minY + ratio * (bounds.maxY - bounds.minY),
  };
}

export function snapMascotDock(
  x: number,
  y: number,
  vx: number,
  vy: number,
  bounds: MascotBounds,
): SnappedMascot {
  'worklet';
  const projectedX = x + vx * VELOCITY_X_FACTOR;
  const projectedY = y + vy * VELOCITY_Y_FACTOR;
  const side: DockSide = projectedX + bounds.size / 2 < bounds.width / 2 ? 'left' : 'right';
  const clampedY = clampNumber(projectedY, bounds.minY, bounds.maxY);
  const spanY = bounds.maxY - bounds.minY;
  const yRatio = spanY > 0 ? clampNumber((clampedY - bounds.minY) / spanY, 0, 1) : 1;
  return {
    side,
    yRatio,
    x: side === 'left' ? bounds.minX : bounds.maxX,
    y: clampedY,
  };
}

export function bubblePlacement(input: {
  side: DockSide;
  width: number;
  size: number;
  marginX: number;
  gap: number;
  maxWidth: number;
}): { bubbleSide: DockSide; maxWidth: number } {
  const available = Math.max(0, input.width - input.marginX * 2 - input.size - input.gap);
  return {
    bubbleSide: input.side === 'right' ? 'left' : 'right',
    maxWidth: Math.min(input.maxWidth, available),
  };
}

export function serializeMascotDock(dock: MascotDock): string {
  return JSON.stringify({
    side: dock.side,
    yRatio: clampNumber(Number.isFinite(dock.yRatio) ? dock.yRatio : 1, 0, 1),
  });
}

export function parseMascotDock(raw: string | null | undefined): MascotDock | null {
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object') return null;
    const candidate = parsed as { side?: unknown; yRatio?: unknown };
    if (candidate.side !== 'left' && candidate.side !== 'right') return null;
    if (typeof candidate.yRatio !== 'number' || !Number.isFinite(candidate.yRatio)) return null;
    return {
      side: candidate.side,
      yRatio: clampNumber(candidate.yRatio, 0, 1),
    };
  } catch {
    return null;
  }
}

const MASCOT_STATIC_ROUTES = new Set(['/', '/home', '/herd', '/month', '/history', '/bell', '/ask']);
const MASCOT_COW_DETAIL_ROUTE = /^\/cow\/[^/]+$/;

function normalizeRoutePath(pathname: string | null | undefined): string {
  if (!pathname) return '';
  const withoutQuery = pathname.split('?')[0]?.split('#')[0] ?? '';
  if (!withoutQuery) return '';
  return withoutQuery.length > 1 && withoutQuery.endsWith('/')
    ? withoutQuery.slice(0, -1)
    : withoutQuery;
}

/**
 * Floating draggable mascot appears only on operational lookup & coordination routes; hidden on camera,
 * step-run tasks, forms, support chats, and settings so it never obstructs primary field controls.
 */
export function mascotVisibleForPath(pathname: string | null | undefined): boolean {
  const path = normalizeRoutePath(pathname);
  if (!path) return false;
  return MASCOT_STATIC_ROUTES.has(path) || MASCOT_COW_DETAIL_ROUTE.test(path);
}

/** Auto-pop reminder speech bubble only on Home so switching tabs keeps a quiet compact button. */
export function mascotBubbleAllowedForPath(pathname: string | null | undefined): boolean {
  const path = normalizeRoutePath(pathname);
  return path === '/' || path === '/home';
}
