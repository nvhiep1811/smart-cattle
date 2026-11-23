/** The server's window for its rate limits: no refusal is worth waiting longer than this. */
const WINDOW_MS = 60_000;

/**
 * How long to wait before asking again after a 429: the seconds the server names in Retry-After (when its window frees
 * a slot), at least a second and at most its window; when it names none, a little more each time.
 */
export function retryDelay(retryAfter: string | null, attempt: number): number {
  const seconds = Number(retryAfter?.trim());
  if (retryAfter == null || retryAfter.trim() === '' || !Number.isFinite(seconds))
    return 1000 * (attempt + 1);
  return Math.min(WINDOW_MS, Math.max(1000, seconds * 1000));
}
