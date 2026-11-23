const SYNODIC_DAYS = 29.530588853;
// A known new moon: 2000-01-06 18:14 UTC.
const NEW_MOON_EPOCH = Date.UTC(2000, 0, 6, 18, 14);

/** Phase in [0, 1): 0 new, 0.25 first quarter, 0.5 full, 0.75 last quarter. */
export function moonPhase(date: Date): number {
  const days = (date.getTime() - NEW_MOON_EPOCH) / 86_400_000;
  const phase = (days / SYNODIC_DAYS) % 1;
  return phase < 0 ? phase + 1 : phase;
}

/**
 * Outline of the sunlit part of a moon disc at (cx, cy) with radius r, lit from the right while
 * waxing and from the left while waning (as seen from the northern hemisphere).
 */
export function litMoonPath(cx: number, cy: number, r: number, phase: number): string {
  const t = Math.cos(2 * Math.PI * phase);
  const waxing = phase < 0.5;
  const limbSweep = waxing ? 1 : 0;
  // The terminator is a half-ellipse; it bulges toward the lit limb at crescent, away from it at gibbous.
  const terminatorSweep = waxing ? (t > 0 ? 0 : 1) : t > 0 ? 1 : 0;
  const rx = Math.max(Math.abs(t) * r, 0.01);
  return (
    `M ${cx} ${cy - r} A ${r} ${r} 0 0 ${limbSweep} ${cx} ${cy + r} ` +
    `A ${rx} ${r} 0 0 ${terminatorSweep} ${cx} ${cy - r} Z`
  );
}
