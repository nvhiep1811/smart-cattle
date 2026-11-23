/**
 * Promise-level timeout fallback wrapper.
 * Returns work value if resolved within ms, otherwise returns fallback.
 */
export async function withTimeout<T>(
  label: string,
  work: Promise<T>,
  fallback: T,
  ms = 1800,
): Promise<T> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timeoutPromise = new Promise<T>((resolve) => {
    timer = setTimeout(() => {
      console.warn(`[Timeout] ${label} did not answer within ${ms} ms; continuing with fallback.`);
      resolve(fallback);
    }, ms);
  });

  try {
    const result = await Promise.race([work, timeoutPromise]);
    return result;
  } finally {
    if (timer) clearTimeout(timer);
  }
}

