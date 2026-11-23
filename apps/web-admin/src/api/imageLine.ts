// Photos the server gives one person with their token (skin scans, step photos): every such read of the portal goes
// through here. Reads wait their turn in two lanes, in the order asked: diagnosis photos two at once (the server's
// download slots for one person, so none is refused), the others six at once; one refused for asking too fast (429)
// waits as long as the server says (Retry-After) and tries again. Each photo read is kept for the session, by what was asked (the photo and its size), so a
// photo shown again — the panel opened again, the same cow in another list — shows at once and is never read twice;
// reads of the same photo at once share one request. The least recently used beyond MAX_KEPT are let go.

const TRIES = 4;
const MAX_KEPT = 400;

export type Lane = 'diagnosis' | 'other';
const lanes: Record<Lane, { atOnce: number; running: number; waiting: (() => void)[] }> = {
  diagnosis: { atOnce: 2, running: 0, waiting: [] },
  other: { atOnce: 6, running: 0, waiting: [] },
};

const pause = (ms: number) => new Promise((done) => setTimeout(done, ms));

/** The server's window for its rate limits: no refusal is worth waiting longer than this. */
const WINDOW_MS = 60_000;

/**
 * How long to wait after a 429: the seconds the server names in Retry-After (when its window frees a slot), at least a
 * second and at most its window; when it names none, a little more each time.
 */
export function retryDelay(retryAfter: string | null, attempt: number): number {
  const seconds = Number(retryAfter?.trim());
  if (retryAfter == null || retryAfter.trim() === '' || !Number.isFinite(seconds))
    return 1000 * (attempt + 1);
  return Math.min(WINDOW_MS, Math.max(1000, seconds * 1000));
}

function inTurn<T>(lane: Lane, job: () => Promise<T>): Promise<T> {
  const line = lanes[lane];
  return new Promise<T>((resolve, reject) => {
    const go = () => {
      line.running += 1;
      job()
        .then(resolve, reject)
        .finally(() => {
          line.running -= 1;
          line.waiting.shift()?.();
        });
    };
    if (line.running < line.atOnce) go();
    else line.waiting.push(go);
  });
}

/** Reads a protected photo into an object URL, in turn in its lane, waiting out a 429 as long as the server says. */
export const readPhoto = (read: () => Promise<Response>, lane: Lane = 'other') =>
  inTurn(lane, async () => {
    for (let i = 0; ; i++) {
      const response = await read();
      if (response.ok) return URL.createObjectURL(await response.blob());
      if (response.status !== 429 || i >= TRIES - 1) throw new Error(String(response.status));
      await pause(retryDelay(response.headers.get('Retry-After'), i));
    }
  });

const kept = new Map<string, Promise<string>>();
const ready = new Map<string, string>();

/** The photo for a key, read once a session (see above); a failed read is forgotten, so it is asked again later. */
export function photo(key: string, read: () => Promise<string>): Promise<string> {
  const hit = kept.get(key);
  if (hit) {
    kept.delete(key);
    kept.set(key, hit);
    return hit;
  }
  const asked = read();
  kept.set(key, asked);
  asked.then(
    (url) => ready.set(key, url),
    () => kept.delete(key),
  );
  while (kept.size > MAX_KEPT) {
    const oldest = kept.keys().next().value!;
    const gone = kept.get(oldest)!;
    kept.delete(oldest);
    ready.delete(oldest);
    gone.then(URL.revokeObjectURL, () => undefined);
  }
  return asked;
}

/** The photo's URL when it is read already: shown at once, with no wait and no placeholder. */
export const photoNow = (key: string) => ready.get(key) ?? null;

/** Lets every kept photo go (signing out, another farm). */
export function forgetPhotos() {
  ready.forEach((url) => URL.revokeObjectURL(url));
  ready.clear();
  kept.clear();
}
