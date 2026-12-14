/**
 * Pure calculation of how much of a container is actually covered by the soft keyboard.
 *
 * - On Android with `adjustResize`, the OS may shrink the container itself (`shrankBy > 0`),
 *   so we only add the uncovered remainder (zero double-padding).
 * - On Android 15 edge-to-edge, MIUI, Expo Go, or translucent modals where the container is NOT
 *   resized (`shrankBy === 0`), we add `keyboardHeight - bottomChromeGap`.
 * - Inside a tabbed layout on iOS, subtracting `bottomChromeGap` avoids double-padding above the tab bar.
 */
export function computeKeyboardOverlap(
  keyboardHeight: number,
  bottomChromeGap: number,
  shrankBy = 0,
): number {
  if (!Number.isFinite(keyboardHeight) || keyboardHeight <= 0) return 0;
  const safeGap = Math.max(0, Number.isFinite(bottomChromeGap) ? bottomChromeGap : 0);
  const safeShrank = Math.max(0, Number.isFinite(shrankBy) ? shrankBy : 0);
  return Math.max(0, Math.round(keyboardHeight - Math.max(safeGap, safeShrank)));
}

/**
 * UI-thread-friendly calculation of how much bottom padding a container needs to stay clear of the
 * soft keyboard, using absolute container bottom vs unshrunk viewport height.
 *
 * Works uniformly across Android `adjustResize`, Android 15 Edge-to-Edge, translucent Modals,
 * Android Tabs (even when TabBar unmounts), and iOS Tabs — with zero reliance on fragile `shrankBy` deltas.
 */
export function computeAnimatedKeyboardPadding({
  keyboardHeight,
  containerBottom,
  restViewportHeight,
  extraOffset = 0,
}: {
  keyboardHeight: number;
  containerBottom: number;
  restViewportHeight: number;
  extraOffset?: number;
}): number {
  'worklet';
  if (!Number.isFinite(keyboardHeight) || keyboardHeight <= 0) return 0;
  if (!Number.isFinite(restViewportHeight) || restViewportHeight <= 0) return 0;
  const safeBottom =
    Number.isFinite(containerBottom) && containerBottom > 0 ? containerBottom : restViewportHeight;
  const keyboardTop = restViewportHeight - keyboardHeight;
  const covered = safeBottom - keyboardTop;
  if (covered <= 0) return 0;
  return Math.max(0, Math.round(covered + (Number.isFinite(extraOffset) ? extraOffset : 0)));
}

/**
 * Computes how many additional pixels a ScrollView needs to scroll down so a focused input sits
 * comfortably above the soft keyboard with `clearance` breathing room.
 */
export function computeScrollIntoViewDelta({
  inputBottom,
  viewportHeight,
  keyboardHeight,
  clearance = 28,
}: {
  inputBottom: number;
  viewportHeight: number;
  keyboardHeight: number;
  clearance?: number;
}): number {
  if (!Number.isFinite(keyboardHeight) || keyboardHeight <= 0) return 0;
  if (!Number.isFinite(viewportHeight) || viewportHeight <= 0) return 0;
  if (!Number.isFinite(inputBottom)) return 0;
  const keyboardTop = viewportHeight - keyboardHeight;
  const desiredBottom = inputBottom + Math.max(0, clearance);
  return desiredBottom > keyboardTop ? Math.round(desiredBottom - keyboardTop) : 0;
}

/**
 * Computes safe half/full sheet heights inside a modal container so the sheet header NEVER
 * gets shoved above the device status bar when the soft keyboard opens on Android or iOS.
 */
export function computeSheetBounds({
  screenHeight,
  containerHeight,
  keyboardOverlap,
  safeTop,
  topGap = 8,
  halfRatio = 0.62,
}: {
  screenHeight: number;
  containerHeight: number;
  keyboardOverlap: number;
  safeTop: number;
  topGap?: number;
  halfRatio?: number;
}): { half: number; full: number } {
  const baseHeight = containerHeight > 0 ? containerHeight : screenHeight;
  const visibleAboveKeyboard = Math.max(220, baseHeight - Math.max(0, keyboardOverlap));
  const full = Math.max(220, Math.round(visibleAboveKeyboard - Math.max(0, safeTop) - topGap));
  const desiredHalf = Math.round(screenHeight * halfRatio);
  const half = Math.min(desiredHalf, full);
  return { half, full };
}

/** In a full-screen translucent Android modal, keyboard.height can exclude the navigation bar. */
export function modalKeyboardOverlap(measured: number, containerHeight: number, top?: number) {
  if (top == null || !Number.isFinite(top) || top <= 0) return measured;
  return Math.max(measured, Math.ceil(containerHeight - top));
}
