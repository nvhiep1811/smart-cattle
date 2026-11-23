import { useWindowDimensions } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

export { type, DISPLAY_TRACKING, MAX_SCALE } from './typography';
export { iosText, IOS, type TextRole } from '@/constants/typography';

/** The canvas frame every screen was drawn on, and the safe areas it assumed (iPhone 14). */
const FRAME = { width: 390, height: 844, top: 47, bottom: 34 };

/**
 * Canvas-faithful scaling. Every screen keeps the canvas's elements and positions; only their
 * size changes. One factor `s` fits the drawn frame into this phone's safe area, so a 360-wide
 * Android or an SE shrinks everything evenly and a Pro Max grows it slightly — nothing reflows.
 *
 * - `u(n)`: any canvas length (font size, padding, width) on this phone.
 * - `top(y)`: a canvas y measured from the top edge (status bar included).
 * - `bottom(b)`: a canvas distance from the bottom edge (home indicator included).
 */
export function useDesign() {
  const { width, height } = useWindowDimensions();
  const insets = useSafeAreaInsets();
  const safeTop = Math.max(insets.top, 20);
  const safeBottom = Math.max(insets.bottom, 16);
  const s = Math.min(
    1.15,
    Math.max(
      0.74,
      Math.min(
        width / FRAME.width,
        (height - safeTop - safeBottom) / (FRAME.height - FRAME.top - FRAME.bottom),
      ),
    ),
  );
  const u = (n: number) => Math.round(n * s * 2) / 2;
  return {
    s,
    u,
    width,
    height,
    top: (y: number) => safeTop + u(y - FRAME.top),
    bottom: (b: number) => safeBottom + u(b - FRAME.bottom),
  };
}
