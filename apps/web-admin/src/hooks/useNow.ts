import { useEffect, useState } from 'react';

/** Current time in ms, refreshed every `intervalMs` (for countdowns rendered from state, not Date.now()). */
export const useNow = (intervalMs: number) => {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), intervalMs);
    return () => window.clearInterval(timer);
  }, [intervalMs]);
  return now;
};
