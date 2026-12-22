import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { unlinkSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { Outbox } from '../sync/outbox/outbox.ts';

// Execute the native adapter's SQL on a real WAL database. Expo opens another
// connection for exclusive transactions. Hold that writer until the test releases it.
test('a cache transaction cannot deny an Outbox write, even after the busy retry', async (t) => {
  const file = join(tmpdir(), 'smartcattle-test-' + randomUUID() + '.db');
  const primary = new DatabaseSync(file);
  const cache = new DatabaseSync(file);
  t.after(() => {
    cache.close();
    primary.close();
    unlinkSync(file);
  });
  const entered = Promise.withResolvers<void>();
  const release = Promise.withResolvers<void>();
  const handle = (d: DatabaseSync) => ({
    execAsync: async (sql: string) => d.exec(sql),
    runAsync: async (sql: string, ...values: (string | number)[]) => d.prepare(sql).run(...values),
    getFirstAsync: async (sql: string, ...keys: string[]) => d.prepare(sql).get(...keys),
  });
  const sqlite = {
    openDatabaseAsync: async () => ({
      ...handle(primary),
      async withExclusiveTransactionAsync(write: (tx: ReturnType<typeof handle>) => Promise<void>) {
        cache.exec('BEGIN');
        try {
          await write(handle(cache));
          entered.resolve();
          await release.promise;
          cache.exec('COMMIT');
        } catch (error) {
          cache.exec('ROLLBACK');
          throw error;
        }
      },
    }),
  };
  const load = createRequire(import.meta.url);
  const { transformFileSync } = load('@babel/core');
  const { code } = transformFileSync(load.resolve('../sync/storage/offlineDb.ts'), {
    // Only transpile the adapter; the app's Lingui plugin depends on the launch directory.
    configFile: false,
    babelrc: false,
    presets: [load.resolve('babel-preset-expo')],
    caller: { name: 'metro', platform: 'android' },
  });
  const store = {} as typeof import('../sync/storage/offlineDb.ts');
  const nativeRequire = createRequire(load.resolve('react-native'));
  compileFunction(code, ['require', 'exports'])(
    (name: string) => (name === 'expo-sqlite' ? sqlite : nativeRequire(name)),
    store,
  );
  const box = new Outbox(store.kvStorage);
  box.setOwner('worker:farm');
  await box.load();
  const caching = store.queryStore.write('worker:farm', [
    { hash: 'sample', data: '{}', updatedAt: 1 },
  ]);
  await Promise.race([entered.promise, caching]);
  const saving = box.add({
    id: 'edit',
    farmId: 'farm',
    kind: 'task-progress',
    taskId: 'task',
    label: 'sample',
    request: {
      method: 'PATCH',
      path: '/work-tasks/task/progress',
      body: { expectedVersion: 5, progressNote: 'P6', progressPercent: 52 },
    },
  });
  const complete = Promise.all([caching, saving]);
  const timer = setTimeout(() => release.resolve(), 350);
  try {
    await complete;
  } finally {
    clearTimeout(timer);
    release.resolve();
    await caching;
  }
  const restarted = new Outbox(store.kvStorage);
  restarted.setOwner('worker:farm');
  await restarted.load();
  assert.deepEqual(
    restarted.items().map((i) => [i.id, i.request.body]),
    [['edit', { expectedVersion: 5, progressNote: 'P6', progressPercent: 52 }]],
  );

  // A failed cache batch must roll back without poisoning the next KV write.
  primary.exec(
    "CREATE TRIGGER reject_cache BEFORE INSERT ON query_cache WHEN NEW.hash = 'bad' BEGIN SELECT RAISE(ABORT, 'cache failure'); END",
  );
  const rejected = store.queryStore.write('worker:farm', [
    { hash: 'other', data: '{}', updatedAt: 2 },
    { hash: 'bad', data: '{}', updatedAt: 3 },
  ]);
  const next = store.kvStorage.setItem('another', 'ok');
  await assert.rejects(rejected, /cache failure/);
  await next;
  assert.equal(await store.queryStore.read('worker:farm', 'other'), null);
  assert.deepEqual(await store.queryStore.read('worker:farm', 'sample'), {
    hash: 'sample',
    data: '{}',
    updatedAt: 1,
  });
  assert.equal(await store.kvStorage.getItem('another'), 'ok');
});
