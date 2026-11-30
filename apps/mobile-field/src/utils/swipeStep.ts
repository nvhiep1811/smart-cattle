/**
 * Pure horizontal-swipe step decision (UI-thread worklet safe):
 * - Swipe right (dx > 0): previous step (-1) when dragged past 25% width or velocity > 600, if `canPrev`.
 * - Swipe left (dx < 0): next step (+1) when dragged past 25% width or velocity < -600, if `canNext`.
 * - Otherwise 0 (spring back).
 */
export function swipeDecision(
  dx: number,
  vx: number,
  width: number,
  canPrev: boolean,
  canNext: boolean,
): -1 | 0 | 1 {
  'worklet';
  const threshold = Math.max(1, width) * 0.25;
  if (dx > 0 && (dx > threshold || vx > 600)) return canPrev ? -1 : 0;
  if (dx < 0 && (-dx > threshold || vx < -600)) return canNext ? 1 : 0;
  return 0;
}
