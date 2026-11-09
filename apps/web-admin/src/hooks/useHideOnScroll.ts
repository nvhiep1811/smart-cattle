import { useCallback, useRef, useState } from 'react';

// A small scroll down hides the bar; a smaller scroll up brings it back (Instagram-like).
const HIDE_AFTER = 8;
const SHOW_AFTER = 4;

/**
 * Hides a sticky toolbar while its list scrolls down and shows it again on a slight scroll up. Put `onScroll`
 * on the scroller and slide the bar out of view (transform, not height, so the scroller never resizes).
 * `stuckAt()` is where the bar starts sticking: above it the bar always shows, and `stuck` tells whether it
 * sticks now. `show` brings it back from anywhere (a shortcut); `locked` keeps it shown. State only changes
 * when it flips, so scrolling does not re-render.
 */
export const useHideOnScroll = (stuckAt: () => number, locked = false) => {
  const [hidden, setHidden] = useState(false);
  const [stuck, setStuck] = useState(false);
  const last = useRef(0);
  const onScroll = useCallback(
    (e: React.UIEvent<HTMLElement>) => {
      const el = e.currentTarget;
      const top = el.scrollTop;
      const delta = top - last.current;
      const at = stuckAt();
      // A bounce at the end of the list reads as a scroll up.
      const atBottom = top + el.clientHeight >= el.scrollHeight - 2;
      setStuck(top > at);
      if (top <= at || locked) setHidden(false);
      else if (delta > HIDE_AFTER) setHidden(true);
      else if (delta < -SHOW_AFTER && !atBottom) setHidden(false);
      // Track only meaningful moves so slow scrolling still adds up past the thresholds.
      if (Math.abs(delta) > SHOW_AFTER) last.current = top;
    },
    [stuckAt, locked],
  );
  const show = useCallback(() => setHidden(false), []);
  return { hidden: hidden && !locked, stuck, onScroll, show };
};
