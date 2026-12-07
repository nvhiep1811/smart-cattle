export interface SseEvent {
  event: string;
  data: string;
}

/**
 * Incremental Server-Sent Events parser.
 * Ignores comment lines (`: connected`, `: ping`) and keeps any incomplete trailing frame in `remainder`.
 */
export function parseSseChunk(
  buffer: string,
  chunk: string,
): { events: SseEvent[]; remainder: string } {
  const normalized = (buffer + chunk).replace(/\r\n/g, '\n');
  const blocks = normalized.split('\n\n');
  const remainder = blocks.pop() ?? '';
  const events: SseEvent[] = [];

  for (const block of blocks) {
    if (!block.trim()) continue;
    let event = '';
    const dataLines: string[] = [];
    for (const rawLine of block.split('\n')) {
      if (!rawLine || rawLine.startsWith(':')) continue;
      if (rawLine.startsWith('event:')) {
        event = rawLine.slice(6).trim();
      } else if (rawLine.startsWith('data:')) {
        const value = rawLine.slice(5);
        dataLines.push(value.startsWith(' ') ? value.slice(1) : value);
      }
    }
    if (event || dataLines.length > 0) {
      events.push({ event: event || 'message', data: dataLines.join('\n') });
    }
  }

  return { events, remainder };
}

export interface SessionEventsOptions {
  url: string;
  farmId: string;
  getToken: () => Promise<string | null>;
  ensureFreshSession: () => Promise<void>;
  onRevoked: (farmId: string) => void;
  onForbidden: (farmId: string, errorCode?: string) => void;
}

const RECONNECT_DELAYS_MS = [1_000, 2_000, 5_000, 15_000, 30_000] as const;

/**
 * Opens a lightweight foreground SSE stream using XMLHttpRequest `onprogress`, which streams
 * incrementally on both Android (OkHttp) and iOS (NSURLSession) including inside Expo Go.
 * Returns a cleanup handle that immediately aborts the socket and cancels any retry timer.
 */
export function subscribeSessionEvents(options: SessionEventsOptions): () => void {
  const { url, farmId, getToken, ensureFreshSession, onRevoked, onForbidden } = options;
  let closed = false;
  let activeXhr: XMLHttpRequest | null = null;
  let retryTimer: ReturnType<typeof setTimeout> | null = null;
  let attempt = 0;

  const clearTimer = () => {
    if (retryTimer) {
      clearTimeout(retryTimer);
      retryTimer = null;
    }
  };

  const scheduleReconnect = (delayMs?: number) => {
    if (closed) return;
    clearTimer();
    const wait =
      delayMs ?? RECONNECT_DELAYS_MS[Math.min(attempt, RECONNECT_DELAYS_MS.length - 1)];
    attempt += 1;
    retryTimer = setTimeout(() => {
      retryTimer = null;
      void connect();
    }, wait);
  };

  const connect = async () => {
    if (closed) return;
    const token = await getToken().catch(() => null);
    if (!token || closed) return;

    const xhr = new XMLHttpRequest();
    activeXhr = xhr;
    let processedLen = 0;
    let buffer = '';

    xhr.open('GET', url, true);
    xhr.setRequestHeader('Authorization', `Bearer ${token}`);
    xhr.setRequestHeader('X-Farm-Id', farmId);
    xhr.setRequestHeader('Accept', 'text/event-stream');
    xhr.setRequestHeader('Cache-Control', 'no-cache');

    xhr.onprogress = () => {
      if (closed || xhr.status !== 200) return;
      attempt = 0;
      const text = xhr.responseText ?? '';
      if (text.length <= processedLen) return;
      const chunk = text.slice(processedLen);
      processedLen = text.length;
      const { events, remainder } = parseSseChunk(buffer, chunk);
      buffer = remainder;
      for (const ev of events) {
        if (ev.event === 'session_revoked') {
          closed = true;
          clearTimer();
          xhr.abort();
          onRevoked(farmId);
          return;
        }
      }
    };

    xhr.onreadystatechange = () => {
      if (xhr.readyState !== XMLHttpRequest.DONE || closed) return;
      if (activeXhr === xhr) activeXhr = null;

      if (xhr.status === 403) {
        let code: string | undefined;
        try {
          const parsed = JSON.parse(xhr.responseText || '{}') as { code?: unknown };
          if (typeof parsed.code === 'string') code = parsed.code;
        } catch {
          // Non-JSON 403 body.
        }
        closed = true;
        clearTimer();
        onForbidden(farmId, code);
        return;
      }

      if (xhr.status === 401) {
        void ensureFreshSession()
          .then(() => {
            if (!closed) scheduleReconnect(500);
          })
          .catch(() => {
            // ensureFreshSession already triggers onSessionEnded if refresh was refused;
            // if offline, retry gently later.
            if (!closed) scheduleReconnect();
          });
        return;
      }

      // Clean 5-minute server rotation (HTTP 200) reconnects quickly; network drops use backoff.
      if (xhr.status === 200) {
        attempt = 0;
        scheduleReconnect(500);
        return;
      }

      scheduleReconnect();
    };

    xhr.send();
  };

  void connect();

  return () => {
    closed = true;
    clearTimer();
    if (activeXhr) {
      activeXhr.abort();
      activeXhr = null;
    }
  };
}
