import { glowDot, glowRipple, glowValue, heldDot, heldRipple, heldValue } from './waitingGlow';

type Readout = 'TEMPERATURE' | 'WEIGHT' | 'SKIN' | 'SIGNS';

/**
 * How a cow's readout shows while its latest readings wait (held: what they hold; pending: what they say is not well):
 * the value class, the dot class, or null when nothing waits on it.
 */
export const waitGlow = (
  cow: { held?: readonly Readout[]; pending: readonly Readout[] },
  readout: Readout,
): { value: string; dot: string; ripple: string } | null =>
  cow.pending.includes(readout)
    ? { value: glowValue, dot: glowDot, ripple: glowRipple }
    : (cow.held ?? []).includes(readout)
      ? { value: heldValue, dot: heldDot, ripple: heldRipple }
      : null;
