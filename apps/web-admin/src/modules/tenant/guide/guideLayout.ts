/** Plain geometry and matching for the guided tour, kept free of React and the DOM so it can be tested on its own. */

export interface Box {
  top: number;
  left: number;
  width: number;
  height: number;
}

/** Room kept between the lit control and the card, and between the card and the window's edge. */
const GAP = 14;
const EDGE = 16;
/** A control further left than this sits in the navigation column: the card opens to its right. */
const NAV_EDGE = 300;

const squash = (s: string) => s.replace(/\s+/g, ' ').trim().toLocaleLowerCase('vi');

/**
 * How well a control's name answers the step's label: 2 for the same words, 1 when the name starts with them (a tab
 * that carries its count, "Mọi việc12"), 0 otherwise. Case and spacing do not count.
 */
export function labelScore(name: string, label: string): 0 | 1 | 2 {
  const a = squash(name);
  const b = squash(label);
  if (!a || !b) return 0;
  if (a === b) return 2;
  return a.startsWith(b) ? 1 : 0;
}

/**
 * Where the card goes: to the right of a navigation item, else under the lit control when it fits, else above it,
 * always inside the window. No control (a welcome step, or one the page does not show) puts it in the middle.
 */
export function placeCard(
  target: Box | null,
  view: { width: number; height: number },
  card: { width: number; height: number },
): { top: number; left: number } {
  const clampX = (x: number) => Math.min(Math.max(x, EDGE), view.width - card.width - EDGE);
  const clampY = (y: number) => Math.min(Math.max(y, EDGE), view.height - card.height - EDGE);
  if (!target) {
    return {
      top: clampY((view.height - card.height) / 2),
      left: clampX((view.width - card.width) / 2),
    };
  }
  if (target.left + target.width < NAV_EDGE) {
    return {
      top: clampY(target.top + target.height / 2 - card.height / 2),
      left: clampX(target.left + target.width + GAP),
    };
  }
  const left = clampX(target.left + target.width / 2 - card.width / 2);
  const below = target.top + target.height + GAP;
  if (below + card.height <= view.height - EDGE) return { top: below, left };
  const above = target.top - GAP - card.height;
  if (above >= EDGE) return { top: above, left };
  return { top: clampY(below), left };
}

/** The browser remembers, per account, that its owner has walked the first tour. */
export const guideDoneKey = (userId: string) => `sc.guide.v1.done:${userId}`;

/** The smallest box holding both, e.g. a ⋯ trigger and the item in its open menu. */
export function unionBox(a: Box, b: Box): Box {
  const top = Math.min(a.top, b.top);
  const left = Math.min(a.left, b.left);
  return {
    top,
    left,
    width: Math.max(a.left + a.width, b.left + b.width) - left,
    height: Math.max(a.top + a.height, b.top + b.height) - top,
  };
}

/** Same place within half a pixel, so a tracker re-renders only when the control really moved. */
export function sameBox(a: Box | null, b: Box | null): boolean {
  if (!a || !b) return a === b;
  return (
    Math.abs(a.top - b.top) < 0.5 &&
    Math.abs(a.left - b.left) < 0.5 &&
    Math.abs(a.width - b.width) < 0.5 &&
    Math.abs(a.height - b.height) < 0.5
  );
}
