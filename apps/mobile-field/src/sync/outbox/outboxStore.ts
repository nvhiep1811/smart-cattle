import { File, Paths } from 'expo-file-system';
import { Platform } from 'react-native';
import type { KeyValueStorage } from '../storage/types';
import { kvStorage } from '../storage/offlineDb';
import { Outbox } from './outbox';

/**
 * The queue lives in the phone's offline database (SQLite, kept across restarts and low memory), in the browser's
 * storage on the web build. A queue an older build left in a file is taken over once.
 */
const withOldFile = (storage: KeyValueStorage): KeyValueStorage => ({
  ...storage,
  getItem: async (key) => {
    const kept = await storage.getItem(key);
    if (kept !== null) return kept;
    const old = new File(Paths.document, `${key}.json`);
    if (!old.exists) return null;
    const text = old.textSync();
    await storage.setItem(key, text);
    old.delete();
    return text;
  },
});

/** The one queue of work done with no signal, for the whole app. */
export const outbox = new Outbox(Platform.OS === 'web' ? kvStorage : withOldFile(kvStorage));

// The sender (providers/OutboxRunner) registers here, so a "Gửi ngay" anywhere sends at once.
let flusher: (() => Promise<void>) | null = null;
export const setOutboxFlusher = (f: (() => Promise<void>) | null) => {
  flusher = f;
};
export const flushOutbox = () => flusher?.() ?? Promise.resolve();
