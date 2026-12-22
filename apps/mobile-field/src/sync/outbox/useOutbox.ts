import { useMemo, useSyncExternalStore } from 'react';
import type { OutboxItem } from './outbox';
import { outbox } from './outboxStore';

const subscribe = (fn: () => void) => outbox.subscribe(fn);
let snapshot: OutboxItem[] = [];
let version = -1;
let seen = 0;
outbox.subscribe(() => {
  seen++;
});
const read = () => {
  if (version !== seen) {
    version = seen;
    snapshot = outbox.items();
  }
  return snapshot;
};

/** The farm's queued work: waiting for a signal, and refused by the server (to show the worker). */
export function useOutbox(farmId: string | undefined) {
  const all = useSyncExternalStore(subscribe, read, read);
  return useMemo(() => {
    const items = farmId ? all.filter((i) => i.farmId === farmId) : [];
    return {
      items,
      storageFailed: outbox.storageFailed,
      restoring: !outbox.restored && !outbox.storageFailed,
      waiting: items.filter((i) => i.state === 'waiting').length,
      failed: items.filter((i) => i.state === 'failed').length,
    };
  }, [all, farmId]);
}
