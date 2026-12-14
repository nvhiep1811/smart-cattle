/** A rectangle on the screen, in window points. */
export interface GuideBox {
  top: number;
  left: number;
  width: number;
  height: number;
}

interface Size {
  width: number;
  height: number;
}

const GAP = 14;
const EDGE = 16;
/** Less than this much of a control on screen is not worth lighting: the card stands alone instead. */
const MIN_VISIBLE = 24;

/**
 * Where the guide card goes: under the lit control when it fits, else above it, else kept on screen; centred when
 * nothing is lit. Phones get a card as wide as the screen allows, so it is always centred across.
 */
export function placeGuideCard(
  target: GuideBox | null,
  view: Size,
  card: Size,
): { top: number; left: number } {
  const left = Math.max(EDGE, (view.width - card.width) / 2);
  const maxTop = view.height - card.height - EDGE;
  if (!target) return { top: Math.max(EDGE, (view.height - card.height) / 2), left };
  const below = target.top + target.height + GAP;
  if (below <= maxTop) return { top: below, left };
  const above = target.top - GAP - card.height;
  if (above >= EDGE) return { top: above, left };
  return { top: Math.max(EDGE, maxTop), left };
}

/** The part of a control inside the screen, or null when too little of it shows to point at. */
export function visibleGuideBox(box: GuideBox, view: Size): GuideBox | null {
  const top = Math.max(0, box.top);
  const left = Math.max(0, box.left);
  const bottom = Math.min(view.height, box.top + box.height);
  const right = Math.min(view.width, box.left + box.width);
  if (right - left < 2 || bottom - top < MIN_VISIBLE) return null;
  return { top, left, width: right - left, height: bottom - top };
}

/** Same place within half a point, so the tracker re-renders only when the control really moved. */
export function sameGuideBox(a: GuideBox | null, b: GuideBox | null): boolean {
  if (!a || !b) return a === b;
  return (
    Math.abs(a.top - b.top) < 0.5 &&
    Math.abs(a.left - b.left) < 0.5 &&
    Math.abs(a.width - b.width) < 0.5 &&
    Math.abs(a.height - b.height) < 0.5
  );
}
