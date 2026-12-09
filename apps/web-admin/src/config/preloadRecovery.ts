const KEY = 'smartcattle:preload-recovery';
const RELOAD_WINDOW_MS = 60_000;

/** Reload once across a new deploy while letting persistent failures reach the error boundary. */
export function recoverPreload(
  storage: Pick<Storage, 'getItem' | 'setItem'>,
  path: string,
  now = Date.now(),
): boolean {
  try {
    const value = storage.getItem(KEY);
    if (value) {
      const previous: unknown = JSON.parse(value);
      if (
        typeof previous === 'object' &&
        previous !== null &&
        'path' in previous &&
        previous.path === path &&
        'at' in previous &&
        typeof previous.at === 'number' &&
        now - previous.at < RELOAD_WINDOW_MS
      ) {
        return false;
      }
    }
    storage.setItem(KEY, JSON.stringify({ path, at: now }));
    return true;
  } catch {
    // Without session storage the one-reload limit cannot survive navigation.
    return false;
  }
}
