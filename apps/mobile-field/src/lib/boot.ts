import { Platform } from 'react-native';

/**
 * TEMP dev-only startup trace (Android startup takes ~35 s on a Redmi; iPhone < 1 s).
 * Times every module Metro initialises after this one and reports the slowest at first render.
 * Remove once the cause is fixed.
 */
const BOOT = Date.now();
const now = () => globalThis.performance?.now?.() ?? Date.now();

export const bootLog = (step: string) => {
  if (__DEV__) console.log(`[boot +${Date.now() - BOOT}ms] ${step}`);
};

type Frame = { name: string; start: number; children: number };
type Tracer = { beginEvent: (name: string) => void; endEvent: () => void };

const stack: Frame[] = [];
const selfMs = new Map<string, number>();
const totalMs = new Map<string, number>();

if (__DEV__) {
  // Metro's dev require() calls global.__SYSTRACE.beginEvent('JS_require_<path>') around each module.
  const g = globalThis as unknown as { __SYSTRACE?: Tracer };
  const previous = g.__SYSTRACE;
  g.__SYSTRACE = {
    beginEvent(name: string) {
      previous?.beginEvent(name);
      stack.push({ name, start: now(), children: 0 });
    },
    endEvent() {
      previous?.endEvent();
      const frame = stack.pop();
      if (!frame) return;
      const took = now() - frame.start;
      const parent = stack[stack.length - 1];
      if (parent) parent.children += took;
      const name = frame.name.replace(/^JS_require_/, '');
      selfMs.set(name, (selfMs.get(name) ?? 0) + took - frame.children);
      totalMs.set(name, (totalMs.get(name) ?? 0) + took);
    },
  };
}

const short = (path: string) =>
  path.replace(/^.*node_modules\/(\.pnpm\/[^/]+\/node_modules\/)?/, '');

let reported = false;

/** Logs the modules that cost the most to initialise so far (own time, then with dependencies). */
export function reportSlowModules() {
  if (!__DEV__ || reported) return;
  reported = true;
  const top = (map: Map<string, number>, n: number) =>
    [...map.entries()]
      .sort((a, b) => b[1] - a[1])
      .slice(0, n)
      .map(([name, ms]) => `${Math.round(ms)}ms ${short(name)}`)
      .join('\n  ');
  console.log(`[boot] ${selfMs.size} modules timed. Slowest own time:\n  ${top(selfMs, 15)}`);
  console.log(`[boot] Slowest including dependencies:\n  ${top(totalMs, 15)}`);
}

bootLog(`JS started on ${Platform.OS} ${String(Platform.Version)}`);

// A heartbeat for the first 8 s: if it stops, the JS thread is blocked rather than waiting on I/O.
if (__DEV__) {
  let beats = 0;
  const heartbeat = setInterval(() => {
    bootLog(`tick ${++beats}`);
    if (beats >= 8) clearInterval(heartbeat);
  }, 1000);
}
