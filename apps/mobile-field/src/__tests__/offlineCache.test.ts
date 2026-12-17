import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { QueryClient, QueryObserver } from '@tanstack/react-query';
import { KEEP_MS, keepQueriesOffline, toStored } from '../sync/cache/offlineCache.ts';
import type { CachedQuery, QueryStore } from '../sync/storage/types.ts';

/** The phone's database, in memory: rows by person and query. */
const memoryStore = () => {
  const rows = new Map<string, CachedQuery & { owner: string }>();
  const id = (owner: string, hash: string) => `${owner}|${hash}`;
  const store: QueryStore & { rows: typeof rows; writes: number } = {
    rows,
    writes: 0,
    read: async (owner, hash) => rows.get(id(owner, hash)) ?? null,
    write: async (owner, list) => {
      store.writes++;
      for (const r of list) rows.set(id(owner, r.hash), { ...r, owner });
    },
    clear: async (owner) => {
      for (const [k, r] of rows) if (!owner || r.owner === owner) rows.delete(k);
    },
    prune: async (before) => {
      for (const [k, r] of rows) if (r.updatedAt < before) rows.delete(k);
    },
  };
  return store;
};
const tick = (ms = 0) => new Promise((r) => setTimeout(r, ms));
const today = ['work-tasks', 'farm', 'today', 'm1', '2026-11-23'];
const hashOf = (key: unknown[]) => JSON.stringify(key);
const newClient = () => new QueryClient({ defaultOptions: { queries: { retry: false } } });

describe("the screens' last answers kept on the phone", () => {
  it('keeps what a screen read, and gives it back with its read time when the app opens with no signal', async () => {
    const store = memoryStore();
    const online = newClient();
    const stop = keepQueriesOffline(online, store, 'bao', { delayMs: 5 });
    await online.fetchQuery({
      queryKey: today,
      queryFn: async () => [{ id: 't1', title: 'Kiểm tra đàn' }],
    });
    await tick(20);
    stop();
    const readAt = online.getQueryState(today)?.dataUpdatedAt;

    // The app closed; it opens again with no signal.
    const offline = newClient();
    const stop2 = keepQueriesOffline(offline, store, 'bao', { delayMs: 5 });
    const observer = new QueryObserver(offline, {
      queryKey: today,
      queryFn: () => Promise.reject(Object.assign(new Error('fetch failed'), { status: 0 })),
    });
    const off = observer.subscribe(() => undefined);
    await tick(20);
    assert.deepEqual(offline.getQueryData(today), [{ id: 't1', title: 'Kiểm tra đàn' }]);
    assert.equal(offline.getQueryState(today)?.dataUpdatedAt, readAt);
    off();
    stop2();
  });

  it("never shows one worker's farm data to another", async () => {
    const store = memoryStore();
    const a = newClient();
    const stop = keepQueriesOffline(a, store, 'bao', { delayMs: 5 });
    await a.fetchQuery({ queryKey: today, queryFn: async () => ['bao-only'] });
    await tick(20);
    stop();

    const b = newClient();
    const stop2 = keepQueriesOffline(b, store, 'an', { delayMs: 5 });
    b.getQueryCache().build(b, { queryKey: today });
    await tick(20);
    assert.equal(b.getQueryData(today), undefined);
    stop2();
  });

  it('drops answers older than a week instead of showing them', async () => {
    const store = memoryStore();
    store.rows.set(`bao|${hashOf(today)}`, {
      owner: 'bao',
      hash: hashOf(today),
      data: '["old"]',
      updatedAt: Date.now() - KEEP_MS - 1000,
    });
    const client = newClient();
    const stop = keepQueriesOffline(client, store, 'bao', { delayMs: 5 });
    client.getQueryCache().build(client, { queryKey: today });
    await tick(20);
    assert.equal(client.getQueryData(today), undefined);
    assert.equal(store.rows.size, 0);
    stop();
  });

  it('keeps work changed with no signal (a cow marked done) for the next opening too', async () => {
    const store = memoryStore();
    const client = newClient();
    const stop = keepQueriesOffline(client, store, 'bao', { delayMs: 5 });
    const targets = ['work-tasks', 'farm', 'targets', 't1'];
    client.setQueryData(targets, [{ cattleId: 'c1', doneAt: null }]);
    client.setQueryData(targets, [{ cattleId: 'c1', doneAt: '2026-11-23T08:00:00' }]);
    await tick(20);
    assert.deepEqual(JSON.parse(store.rows.get(`bao|${hashOf(targets)}`)!.data), [
      { cattleId: 'c1', doneAt: '2026-11-23T08:00:00' },
    ]);
    // Both changes went in one write.
    assert.equal(store.writes, 1);
    stop();
  });

  it('keeps no token, nothing a screen built that would not come back the same, and nothing after sign-out', async () => {
    const store = memoryStore();
    const client = newClient();
    const stop = keepQueriesOffline(client, store, 'bao', { delayMs: 5 });
    client.setQueryData(['auth-token'], 'secret');
    client.setQueryData(['work-tasks', 'farm', 'cow-photos', 't1'], new Map([['SC-1', 'x']]));
    client.setQueryData(['farm', 'farm'], { name: 'Đồng Xanh' });
    stop();
    await tick(20);
    assert.equal(store.rows.size, 0);
    assert.equal(toStored({ at: new Date() }), null);
    assert.equal(toStored({ name: 'Đồng Xanh' }), '{"name":"Đồng Xanh"}');
  });
});
