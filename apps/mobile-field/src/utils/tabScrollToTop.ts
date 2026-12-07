/** Lightweight pub/sub so tapping an already-active bottom tab smoothly scrolls that screen to top. */

type Listener = () => void;
const listeners = new Map<string, Set<Listener>>();

export function emitTabScrollToTop(tabRoute: string) {
  listeners.get(tabRoute)?.forEach((fn) => fn());
}

export function subscribeTabScrollToTop(tabRoute: string, listener: Listener): () => void {
  const set = listeners.get(tabRoute) ?? new Set<Listener>();
  set.add(listener);
  listeners.set(tabRoute, set);
  return () => {
    set.delete(listener);
  };
}
