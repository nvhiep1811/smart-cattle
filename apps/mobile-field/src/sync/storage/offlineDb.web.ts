import type { KeyValueStorage, QueryStore } from './types';

/**
 * The web test build keeps the same things in the browser's storage (SQLite in the browser needs extra headers the
 * dev server does not send). Same shape as the phone's database (offlineDb.ts).
 */
const PREFIX = 'smartcattle_qc:';
const ls = () => (typeof localStorage === 'undefined' ? null : localStorage);
const rowKey = (owner: string, hash: string) => `${PREFIX}${owner}:${hash}`;
const keys = () => {
  const s = ls();
  if (!s) return [];
  return Array.from({ length: s.length }, (_, i) => s.key(i)).filter(
    (k): k is string => !!k && k.startsWith(PREFIX),
  );
};

export const kvStorage: KeyValueStorage = {
  getItem: (key) => localStorage.getItem(key),
  setItem: (key, value) => localStorage.setItem(key, value),
  removeItem: (key) => ls()?.removeItem(key),
};

export const queryStore: QueryStore = {
  read: async (owner, hash) => {
    const raw = ls()?.getItem(rowKey(owner, hash));
    if (!raw) return null;
    const { data, updatedAt } = JSON.parse(raw) as { data: string; updatedAt: number };
    return { hash, data, updatedAt };
  },
  write: async (owner, rows) => {
    for (const r of rows) {
      try {
        ls()?.setItem(
          rowKey(owner, r.hash),
          JSON.stringify({ data: r.data, updatedAt: r.updatedAt }),
        );
      } catch {
        // Browser storage full: this answer is not kept.
      }
    }
  },
  clear: async (owner) => {
    for (const k of keys()) if (!owner || k.startsWith(`${PREFIX}${owner}:`)) ls()?.removeItem(k);
  },
  prune: async (olderThan) => {
    for (const k of keys()) {
      try {
        const { updatedAt } = JSON.parse(ls()?.getItem(k) ?? '{}') as { updatedAt?: unknown };
        if (typeof updatedAt !== 'number' || updatedAt < olderThan) ls()?.removeItem(k);
      } catch {
        ls()?.removeItem(k);
      }
    }
  },
};
