/** Where the phone keeps things for working with no signal (SQLite on a phone, the browser's storage on the web). */

/** Text by key: the outbox queue and the first-download snapshot. */
export interface KeyValueStorage {
  getItem(key: string): Promise<string | null> | string | null;
  setItem(key: string, value: string): Promise<void> | void;
  removeItem(key: string): Promise<void> | void;
}

/** One screen's last answer from the server, as kept: its query hash, JSON text and the time it was read. */
export type CachedQuery = { hash: string; data: string; updatedAt: number };

/** The screens' last answers, kept per signed-in person. */
export interface QueryStore {
  read(owner: string, hash: string): Promise<CachedQuery | null>;
  write(owner: string, rows: CachedQuery[]): Promise<void>;
  /** Everyone's, or one person's: on sign-out the farm's data leaves the phone with them. */
  clear(owner?: string): Promise<void>;
  prune(olderThan: number): Promise<void>;
}
