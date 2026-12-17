export async function pollPhoto(
  read: () => Promise<string | undefined>,
  wait: (ms: number) => Promise<unknown>,
  retry: (error: unknown) => boolean,
) {
  let failures = 0;
  let delay = 250;
  for (let attempt = 0; attempt < 95; attempt++) {
    let state: string | undefined;
    try {
      state = await read();
    } catch (error) {
      if (!retry(error)) throw error;
    }
    // The HTTP client may return an empty body if the connection drops after headers.
    failures = state ? 0 : failures + 1;
    if (failures >= 3) return 'timeout';
    if (state === 'READY' || state === 'BOUND') return 'ready';
    if (state === 'REJECTED' || state === 'DELETED') return 'rejected';
    await wait(delay);
    delay = Math.min(Math.round(delay * 1.4), 1000);
  }
  return 'timeout';
}
