import { focusManager, onlineManager } from '@tanstack/react-query';
import { useSyncExternalStore } from 'react';
import { AppState } from 'react-native';
import { API_URL } from '@/config';
import { isOffline } from '../outbox/outbox';

/**
 * Whether the server can be reached. A phone gives the query client no signal of its own, so the app tells it: a call
 * that gets no answer marks it offline (screens keep their kept data, reads wait instead of failing), any answer marks
 * it online, and while offline the server is tried every 15 s and when the app comes back to the front.
 */
const PROBE_EVERY_MS = 15_000;
const PROBE_TIMEOUT_MS = 8_000;

export const noteAnswer = () => onlineManager.setOnline(true);

export const noteFailure = (e: unknown) => {
  if (isOffline(e)) onlineManager.setOnline(false);
};

/** Reads that get no answer wait for the signal (paused, data kept); other failures are tried once more, as before. */
export const retryRead = (failures: number, e: unknown) => {
  if (isOffline(e)) {
    onlineManager.setOnline(false);
    return true;
  }
  return failures < 1;
};

/** Any HTTP answer at all means the server is there again. */
async function probe() {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), PROBE_TIMEOUT_MS);
  try {
    // no-cors: in the browser an answer without CORS headers still counts (a phone ignores the mode).
    await fetch(API_URL, { method: 'GET', mode: 'no-cors', signal: abort.signal });
    onlineManager.setOnline(true);
  } catch {
    onlineManager.setOnline(false);
  } finally {
    clearTimeout(timer);
  }
}

/** Runs the tries while offline; returns the stop. */
export function watchConnectivity(): () => void {
  let timer: ReturnType<typeof setInterval> | null = null;
  const sync = () => {
    const offline = !onlineManager.isOnline();
    if (offline && !timer) timer = setInterval(() => void probe(), PROBE_EVERY_MS);
    if (!offline && timer) {
      clearInterval(timer);
      timer = null;
    }
  };
  const unsubscribe = onlineManager.subscribe(sync);
  const app = AppState.addEventListener('change', (s) => {
    // Back in front: what changed meanwhile (work sent back, handed over) is read again at once.
    focusManager.setFocused(s === 'active');
    if (s === 'active' && !onlineManager.isOnline()) void probe();
  });
  sync();
  return () => {
    unsubscribe();
    app.remove();
    if (timer) clearInterval(timer);
  };
}

const subscribe = (fn: () => void) => onlineManager.subscribe(fn);
const isOnline = () => onlineManager.isOnline();

/** The server answers (true), or the app works from what it kept (false). */
export const useOnline = () => useSyncExternalStore(subscribe, isOnline, isOnline);
