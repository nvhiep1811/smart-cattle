import React from 'react';

// A cow's latest readings waiting for the owner's decision (any "Cập nhật thông số" from the field) are its state until
// the owner accepts or refuses them: every value they hold glows, red what they say is not well, green the rest. A dot
// sends a ripple out around itself; a value lights up in a wash and glow. Both breathe at 1.4 s, never a hard flash, and
// stand still (plain colour) when the viewer asks for reduced motion. The keyframes are put on the page once by
// <WaitingGlowStyles /> at the app's root.

const KEYFRAMES = `
@keyframes sc-ripple {
  0% { box-shadow: 0 0 0 0 rgba(225, 29, 72, 0.75); }
  70% { box-shadow: 0 0 0 11px rgba(225, 29, 72, 0); }
  100% { box-shadow: 0 0 0 0 rgba(225, 29, 72, 0); }
}
@keyframes sc-glow {
  0%, 100% { background-color: rgba(225, 29, 72, 0); text-shadow: 0 0 0 rgba(225, 29, 72, 0); }
  50% { background-color: rgba(225, 29, 72, 0.16); text-shadow: 0 0 12px rgba(225, 29, 72, 0.85); }
}
@keyframes sc-ripple-held {
  0% { box-shadow: 0 0 0 0 rgba(0, 135, 90, 0.7); }
  70% { box-shadow: 0 0 0 11px rgba(0, 135, 90, 0); }
  100% { box-shadow: 0 0 0 0 rgba(0, 135, 90, 0); }
}
@keyframes sc-glow-held {
  0%, 100% { background-color: rgba(0, 135, 90, 0); text-shadow: 0 0 0 rgba(0, 135, 90, 0); }
  50% { background-color: rgba(0, 135, 90, 0.14); text-shadow: 0 0 12px rgba(0, 135, 90, 0.7); }
}
`;

export const WaitingGlowStyles: React.FC = () => <style>{KEYFRAMES}</style>;

/** A ripple spreading out around anything (it follows the element's own rounding). */
export const glowRipple = 'motion-safe:animate-[sc-ripple_1.4s_ease-out_infinite]';

/** A dot (or a small bar) waiting: solid red with a ripple spreading out. */
export const glowDot = `bg-danger ${glowRipple}`;

/** A value waiting: red, in a breathing red wash and glow (pads a little so the wash has room). */
export const glowValue =
  'rounded-md -mx-1 px-1 font-semibold text-danger motion-safe:animate-[sc-glow_1.4s_ease-in-out_infinite]';

/** The same ripple in green: waiting, nothing wrong said. */
export const heldRipple = 'motion-safe:animate-[sc-ripple-held_1.4s_ease-out_infinite]';

/** A dot waiting, nothing wrong said: solid green with a green ripple. */
export const heldDot = `bg-brand ${heldRipple}`;

/** A value waiting, nothing wrong said: green, in a breathing green wash and glow. */
export const heldValue =
  'rounded-md -mx-1 px-1 font-semibold text-brand-ink motion-safe:animate-[sc-glow-held_1.4s_ease-in-out_infinite]';
