/**
 * Resolves with `fallback` if `work` has not settled after `ms`. Used at startup, where a storage
 * read that never answers (seen on some Android keystores) would otherwise keep the splash up.
 */
export function withTimeout<T>(
  work: Promise<T>,
  ms: number,
  fallback: T,
  label: string,
): Promise<T> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      console.warn(`${label} did not answer within ${ms} ms; continuing without it.`);
      resolve(fallback);
    }, ms);
    work.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      (err: unknown) => {
        clearTimeout(timer);
        reject(err);
      },
    );
  });
}
