import type { Query, QueryClient } from '@tanstack/react-query';
import type { CachedQuery, QueryStore } from '../storage/types';

/**
 * The screens' last answers from the server, kept on the phone (SQLite) so the app opens with today's work, the barn
 * and the cows when there is no signal. Each query is kept under its own key as soon as it is read; a screen opened
 * with no data in memory gets the kept copy at once, marked with the time it was read, and refreshes when online.
 */

/** Older answers are dropped: a week-old list would mislead more than an empty one. */
export const KEEP_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_CHARS = 512 * 1024;
/** Not data of the farm: the bearer token, and the first download that fills the snapshot. */
const NEVER = new Set(['auth-token', 'first-sync']);

export const keptOffline = (query: Pick<Query, 'queryKey' | 'meta'>) =>
  typeof query.queryKey[0] === 'string' &&
  !NEVER.has(query.queryKey[0]) &&
  query.meta?.offline !== false;

/**
 * JSON text of the data, or null when it would not come back the same (a Map, Set, Date or function built by the
 * screen) or is too big to be worth it.
 */
export function toStored(data: unknown): string | null {
  if (data === undefined) return null;
  let plain = true;
  const text = JSON.stringify(data, function (this: Record<string, unknown>, key, value) {
    const raw = this[key];
    if (
      raw instanceof Map ||
      raw instanceof Set ||
      raw instanceof Date ||
      typeof raw === 'function'
    )
      plain = false;
    return value;
  });
  return plain && text !== undefined && text.length <= MAX_CHARS ? text : null;
}

/**
 * Keeps the signed-in person's answers in the store while it runs; returns the stop. Writes are batched (one
 * transaction a moment after the last answer), and nothing it restored is written back.
 */
export function keepQueriesOffline(
  client: QueryClient,
  store: QueryStore,
  owner: string,
  { now = Date.now, delayMs = 400 }: { now?: () => number; delayMs?: number } = {},
): () => void {
  const cache = client.getQueryCache();
  // The time each restored copy was read: the same answer coming back unchanged is not written again.
  const restored = new Map<string, number>();
  const pending = new Map<string, CachedQuery>();
  let timer: ReturnType<typeof setTimeout> | null = null;
  let stopped = false;

  const flush = async () => {
    timer = null;
    if (stopped || pending.size === 0) return;
    const rows = [...pending.values()];
    pending.clear();
    try {
      await store.write(owner, rows);
    } catch {
      // The phone's storage refused (full, locked): the screens still work online.
    }
  };

  const restore = async (query: Query) => {
    try {
      const row = await store.read(owner, query.queryHash);
      if (stopped || !row || query.state.data !== undefined) return;
      if (row.updatedAt < now() - KEEP_MS) return;
      const data: unknown = JSON.parse(row.data);
      restored.set(query.queryHash, row.updatedAt);
      client.setQueryData(query.queryKey, data, { updatedAt: row.updatedAt });
    } catch {
      // A damaged row is read again from the server when online.
    }
  };

  void store.prune(now() - KEEP_MS).catch(() => undefined);

  const unsubscribe = cache.subscribe((event) => {
    const query = event.query;
    if (!keptOffline(query)) return;
    if (event.type === 'added') {
      if (query.state.data === undefined) void restore(query);
      return;
    }
    if (event.type !== 'updated' || event.action.type !== 'success') return;
    if (restored.get(query.queryHash) === query.state.dataUpdatedAt) return;
    const text = toStored(query.state.data);
    if (text === null) return;
    pending.set(query.queryHash, {
      hash: query.queryHash,
      data: text,
      updatedAt: query.state.dataUpdatedAt,
    });
    timer ??= setTimeout(() => void flush(), delayMs);
  });

  // Screens already open when it starts (the first render builds their queries before effects run).
  for (const query of cache.getAll())
    if (keptOffline(query) && query.state.data === undefined) void restore(query);

  // Stopping means the person signed out: answers not yet written are dropped, not written after the wipe.
  return () => {
    stopped = true;
    unsubscribe();
    if (timer) clearTimeout(timer);
    pending.clear();
  };
}
