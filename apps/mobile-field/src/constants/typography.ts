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

/**
 * The iOS text styles (Human Interface Guidelines, default Dynamic Type size): one scale for the whole app, light by
 * default. Regular for reading, semibold for what leads (headlines, buttons, section heads), bold only for the large
 * title and big figures. Line heights are Apple's, opened a little where Vietnamese stacks its marks.
 */
export const IOS = {
  largeTitle: { size: 34, line: 41, weight: '700' },
  title1: { size: 28, line: 34, weight: '600' },
  title2: { size: 22, line: 28, weight: '600' },
  title3: { size: 20, line: 25, weight: '600' },
  headline: { size: 17, line: 22, weight: '600' },
  body: { size: 17, line: 22, weight: '400' },
  callout: { size: 16, line: 21, weight: '400' },
  subheadline: { size: 15, line: 20, weight: '400' },
  footnote: { size: 13, line: 18, weight: '400' },
  caption1: { size: 12, line: 16, weight: '400' },
  caption2: { size: 11, line: 13, weight: '400' },
} as const;

export type TextRole = keyof typeof IOS;
export type FontWeight = '400' | '500' | '600' | '700';

/** One iOS text style, scaled; `weight` emphasises it (iOS "emphasized" variants) without leaving the scale. */
export function iosText(u: (n: number) => number, role: TextRole, weight?: FontWeight) {
  const s = IOS[role];
  const fontSize = u(s.size);
  return {
    fontSize,
    lineHeight: Math.max(u(s.line), Math.round(fontSize * 1.22)),
    fontWeight: weight ?? s.weight,
  };
}

/** Display headlines: canvas -0.05em, eased so Vietnamese letters never touch. */
export const DISPLAY_TRACKING = -0.03;

/** Cap for user font scaling inside drawn layouts; past this the canvas proportions break. */
export const MAX_SCALE = 1.2;
