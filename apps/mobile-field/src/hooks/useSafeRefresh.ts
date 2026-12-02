import { onlineManager } from '@tanstack/react-query';
import { useCallback, useRef, useState } from 'react';
import { withTimeout } from '@/lib/timeout';
import { probeNow } from '@/sync';

/**
 * Offline-safe pull-to-refresh hook:
 * - If offline, runs one fast connectivity probe (`probeNow`, 2.5s cap) and exits immediately if still offline.
 * - Bounds `onRefresh` by `timeoutMs` (default 4000ms) so the spinner NEVER hangs indefinitely on slow 4G.
 */
export function useSafeRefresh(
  onRefresh: () => Promise<unknown>,
  { timeoutMs = 4000, label = 'Pull to refresh' }: { timeoutMs?: number; label?: string } = {},
) {
  const [refreshing, setRefreshing] = useState(false);
  const activeRef = useRef(false);

  const refresh = useCallback(async () => {
    if (activeRef.current) return;
    activeRef.current = true;
    setRefreshing(true);
    try {
      if (!onlineManager.isOnline()) {
        const back = await probeNow();
        if (!back) return;
      }
      await withTimeout(
        Promise.resolve(onRefresh()).catch(() => undefined),
        timeoutMs,
        undefined,
        label,
      );
    } finally {
      activeRef.current = false;
      setRefreshing(false);
    }
  }, [onRefresh, timeoutMs, label]);

  return { refreshing, refresh };
}
