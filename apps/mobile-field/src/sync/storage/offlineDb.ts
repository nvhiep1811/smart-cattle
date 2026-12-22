import * as SQLite from 'expo-sqlite';
import type { KeyValueStorage, QueryStore } from './types';

/**
 * The phone's offline database (SQLite): the queue of work done with no signal (kv) and the screens' last answers
 * (query_cache). The web build has its own, in the browser's storage (offlineDb.web.ts).
 */
const SCHEMA = `
PRAGMA journal_mode = WAL;
CREATE TABLE IF NOT EXISTS kv (
  key TEXT PRIMARY KEY NOT NULL,
  value TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS query_cache (
  owner TEXT NOT NULL,
  hash TEXT NOT NULL,
  data TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY (owner, hash)
);
CREATE INDEX IF NOT EXISTS query_cache_updated ON query_cache (updated_at);
`;

let opening: Promise<SQLite.SQLiteDatabase> | null = null;

const db = () =>
  (opening ??= (async () => {
    const d = await SQLite.openDatabaseAsync('smartcattle-offline.db');
    await d.execAsync(SCHEMA);
    return d;
  })().catch((e: unknown) => {
    // Tried again on the next use rather than broken for the whole run.
    opening = null;
    throw e;
  }));

// Expo's exclusive cache transaction uses a separate SQLite connection.
// WAL still permits just one writer. Queue all writers for this file, not
// reads or network calls. Only the caller of a failed operation sees its error.
let writing = Promise.resolve();
function writeOffline(run: (connection: SQLite.SQLiteDatabase) => Promise<void>) {
  const operation = writing.then(async () => run(await db()));
  writing = operation.catch(() => {});
  return operation;
}

export const kvStorage: KeyValueStorage = {
  getItem: async (key) =>
    (await (await db()).getFirstAsync<{ value: string }>('SELECT value FROM kv WHERE key = ?', key))
      ?.value ?? null,
  setItem: (key, value) =>
    writeOffline(async (connection) => {
      await connection.runAsync(
        'INSERT INTO kv (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value',
        key,
        value,
      );
    }),
  removeItem: (key) =>
    writeOffline(async (connection) => {
      await connection.runAsync('DELETE FROM kv WHERE key = ?', key);
    }),
};

export const queryStore: QueryStore = {
  read: async (owner, hash) => {
    const row = await (
      await db()
    ).getFirstAsync<{ data: string; updated_at: number }>(
      'SELECT data, updated_at FROM query_cache WHERE owner = ? AND hash = ?',
      owner,
      hash,
    );
    return row ? { hash, data: row.data, updatedAt: row.updated_at } : null;
  },
  write: (owner, rows) =>
    writeOffline(async (d) => {
      await d.withExclusiveTransactionAsync(async (tx) => {
        for (const r of rows)
          await tx.runAsync(
            `INSERT INTO query_cache (owner, hash, data, updated_at) VALUES (?, ?, ?, ?)
           ON CONFLICT(owner, hash) DO UPDATE SET data = excluded.data, updated_at = excluded.updated_at`,
            owner,
            r.hash,
            r.data,
            r.updatedAt,
          );
      });
    }),
  clear: (owner) =>
    writeOffline(async (d) => {
      if (owner) await d.runAsync('DELETE FROM query_cache WHERE owner = ?', owner);
      else await d.runAsync('DELETE FROM query_cache');
    }),
  prune: (olderThan) =>
    writeOffline(async (d) => {
      await d.runAsync('DELETE FROM query_cache WHERE updated_at < ?', olderThan);
    }),
};
