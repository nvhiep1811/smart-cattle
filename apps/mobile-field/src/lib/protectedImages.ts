import { Directory, File, Paths } from 'expo-file-system';
import { Platform } from 'react-native';
import { retryDelay } from './retryAfter';

// Photos the server only gives with the person's token (a skin scan's, an intake scan's), read once and kept. The
// server lets a person read two diagnosis photos at a time and asks the browser not to keep them, so a pile of eight
// asked for at once came back mostly refused (429), and came back again on every visit. Here every such photo of the
// app goes through two lanes, in the order asked (the top of a pile first): diagnosis photos two at a time (the
// server's slots, so none is refused), the others six; a read refused for asking too fast waits as long as the server
// says (Retry-After) and tries again, a photo the server has not got is given up at once. A photo read is kept, by its
// address: on the phone in the cache folder (these photos never change), in a browser for the session. Signing out
// forgets them all.

const TRIES = 4;
const WEB_KEEP = 60;

export type ImageEntry = { state: 'loading' | 'ready' | 'failed'; uri: string | null };

const LOADING: ImageEntry = { state: 'loading', uri: null };
const entries = new Map<string, ImageEntry>();
const listeners = new Map<string, Set<() => void>>();
const lanes = {
  diagnosis: { atOnce: 2, running: 0, queue: [] as (() => void)[] },
  other: { atOnce: 6, running: 0, queue: [] as (() => void)[] },
};
// Bumped by forgetting: a read already under way for the person before does not land in the cache after.
let era = 0;

const pause = (ms: number) => new Promise((done) => setTimeout(done, ms));
const folder = () => new Directory(Paths.cache, 'protected-images');
/** The file a photo is kept in, named after its address without the server ("diagnoses-<id>-image.img"). */
const fileOf = (url: string) =>
  new File(folder(), `${url.replace(/^https?:\/\/[^/]+/, '').replace(/[^A-Za-z0-9-]+/g, '-')}.img`);

function set(url: string, entry: ImageEntry) {
  entries.set(url, entry);
  listeners.get(url)?.forEach((l) => l());
}

/** Runs the job when a turn of the photo's lane is free. */
function inTurn<T>(url: string, job: () => Promise<T>): Promise<T> {
  const line = url.includes('/diagnoses/') ? lanes.diagnosis : lanes.other;
  return new Promise<T>((resolve, reject) => {
    const go = () => {
      line.running += 1;
      job()
        .then(resolve, reject)
        .finally(() => {
          line.running -= 1;
          line.queue.shift()?.();
        });
    };
    if (line.running < line.atOnce) go();
    else line.queue.push(go);
  });
}

async function readWeb(url: string, headers: Record<string, string>): Promise<string> {
  for (let i = 0; ; i++) {
    const res = await fetch(url, { headers });
    if (res.ok) {
      const uri = URL.createObjectURL(await res.blob());
      // Keep the latest few in memory; the oldest give theirs back.
      const kept = [...entries].filter(([, e]) => e.uri?.startsWith('blob:'));
      if (kept.length >= WEB_KEEP) {
        const [oldUrl, old] = kept[0];
        URL.revokeObjectURL(old.uri!);
        entries.delete(oldUrl);
      }
      return uri;
    }
    // Only a refusal for asking too fast is worth waiting out, as long as the server says; a photo the server has not
    // got stays missing.
    if (res.status !== 429 || i >= TRIES - 1) throw new Error(`HTTP ${res.status}`);
    await pause(retryDelay(res.headers.get('Retry-After'), i));
  }
}

async function readNative(
  url: string,
  headers: Record<string, string>,
  asked: number,
): Promise<string> {
  folder().create({ intermediates: true, idempotent: true });
  const file = fileOf(url);
  if (file.exists && file.size > 0) return file.uri;
  // Read with fetch, not a download, so a refusal's status and Retry-After can be read and waited out like on the web.
  for (let i = 0; ; i++) {
    let res: Response | null = null;
    try {
      res = await fetch(url, { headers });
    } catch (e) {
      if (i >= TRIES - 1) throw e;
      await pause(retryDelay(null, i));
      continue;
    }
    if (res.ok) {
      const bytes = new Uint8Array(await res.arrayBuffer());
      // Signed out meanwhile: the photo is not kept for whoever comes next.
      if (asked !== era) throw new Error('Signed out');
      file.write(bytes);
      return file.uri;
    }
    if (res.status !== 429 || i >= TRIES - 1) throw new Error(`HTTP ${res.status}`);
    await pause(retryDelay(res.headers.get('Retry-After'), i));
  }
}

/** Asks for the photo unless it is kept or on its way; one that failed is asked again. */
export function loadImage(url: string, headers: Record<string, string>) {
  const now = entries.get(url);
  if (now && now.state !== 'failed') return;
  set(url, LOADING);
  const asked = era;
  inTurn(url, () =>
    Platform.OS === 'web' ? readWeb(url, headers) : readNative(url, headers, asked),
  ).then(
    (uri) => {
      if (asked === era) set(url, { state: 'ready', uri });
      else if (uri.startsWith('blob:')) URL.revokeObjectURL(uri);
    },
    () => {
      if (asked === era) set(url, { state: 'failed', uri: null });
    },
  );
}

export const imageEntry = (url: string): ImageEntry => entries.get(url) ?? LOADING;

export function watchImage(url: string, listener: () => void) {
  const set = listeners.get(url) ?? new Set();
  set.add(listener);
  listeners.set(url, set);
  return () => {
    set.delete(listener);
  };
}

/** Forgets every photo kept (signing out): the next person reads their own. */
export function forgetImages() {
  era += 1;
  for (const e of entries.values()) if (e.uri?.startsWith('blob:')) URL.revokeObjectURL(e.uri);
  const shown = [...entries.keys()];
  entries.clear();
  shown.forEach((url) => listeners.get(url)?.forEach((l) => l()));
  if (Platform.OS !== 'web')
    try {
      const dir = folder();
      if (dir.exists) dir.delete();
    } catch {
      // Already gone.
    }
}
