export type TextStyleProps = {
  fontSize: number;
  lineHeight: number;
  letterSpacing: number;
};

/**
 * Text at canvas size `px`, scaled. Vietnamese stacks marks above and below letters (ễ, ộ, ự):
 * the canvas's tight 1.05 line height and -0.05em tracking make lines and letters touch on a
 * phone, so display text gets 1.16× lines and lighter tracking; everything else keeps the canvas.
 */
export function type(
  u: (n: number) => number,
  px: number,
  lineHeight?: number,
  tracking = 0,
): TextStyleProps {
  const fontSize = u(px);
  return {
    fontSize,
    lineHeight: Math.max(u(lineHeight ?? px * 1.3), Math.round(fontSize * 1.16)),
    letterSpacing: Math.round(fontSize * tracking * 100) / 100,
  };
}

/** Display headlines: canvas -0.05em, eased so Vietnamese letters never touch. */
export const DISPLAY_TRACKING = -0.03;

/** Cap for user font scaling inside drawn layouts; past this the canvas proportions break. */
export const MAX_SCALE = 1.2;

