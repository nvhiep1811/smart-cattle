/** The last successful list (even []) is usable while a refresh fails or waits for a connection. */
export function listReadState(query: {
  data: unknown;
  fetchStatus: 'fetching' | 'paused' | 'idle';
  isError: boolean;
}): 'ready' | 'offline' | 'error' | 'loading' {
  if (query.data !== undefined) return 'ready';
  if (query.fetchStatus === 'paused') return 'offline';
  if (query.fetchStatus === 'idle' && query.isError) return 'error';
  return 'loading';
}
