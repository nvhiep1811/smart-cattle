/**
 * Pure timing and concurrency controller for the fullscreen Instagram-style brand launch transition.
 * Kept free of Expo/RN imports so Node's built-in test runner verifies every bound directly.
 */

/** Minimum time the brand mark stays visible so fast networks never cause a jarring 50ms flash. */
export const MIN_VISIBLE_MS = 380;

/** Hard upper bound for login transitions so offline or stalled networks open Home from cache promptly. */
export const MAX_HOLD_MS = 2200;

/** Shorter upper bound for cold-launch handoff from Native Splash (SQLite cache is already warm). */
export const COLD_LAUNCH_MAX_HOLD_MS = 900;

export function computeRemainingHoldMs(elapsedMs: number, minVisibleMs = MIN_VISIBLE_MS): number {
  const safeElapsed = Math.max(0, elapsedMs);
  return Math.max(0, minVisibleMs - safeElapsed);
}

/** Release the native splash once, after either the entry route or a direct route commits. */
export function createNativeSplashHandoff(
  nextFrame: (callback: () => void) => void,
  hide: () => void,
) {
  let scheduled = false;
  const release = () => {
    if (scheduled) return;
    scheduled = true;
    nextFrame(hide);
  };

  return {
    afterEntry: release,
    afterNavigation(pathname: string, navigationReady: boolean, sessionReady: boolean) {
      if (pathname !== '/' && navigationReady && sessionReady) release();
    },
  };
}

const wait = (ms: number) =>
  ms <= 0 ? Promise.resolve() : new Promise<void>((resolve) => setTimeout(resolve, ms));

export interface TransitionRunOptions {
  /** Skip entrance animation (used for pixel-exact handoff from Native Splash). */
  immediate?: boolean;
  /** Minimum visible duration before dissolving (default: MIN_VISIBLE_MS). */
  minVisibleMs?: number;
  /** Hard timeout cap before releasing into the target screen (default: MAX_HOLD_MS). */
  maxHoldMs?: number;
  /**
   * When true, errors thrown by `work` abort the overlay immediately and propagate to the caller
   * (e.g. biometric sign-in failure that must show an inline error on the login form).
   */
  propagateError?: boolean;
}

export interface TransitionHooks {
  onShow: (options?: { immediate?: boolean }) => void;
  onExit: () => void;
  onAbort: () => void;
}

export interface TransitionController {
  run: (work: () => Promise<void>, options?: TransitionRunOptions) => Promise<void>;
  abort: () => void;
}

/**
 * Coordinates overlapping launch transitions using a monotonic generation token:
 * if a newer transition begins, any earlier in-flight completion becomes a no-op.
 */
export function createTransitionController(hooks: TransitionHooks): TransitionController {
  let generation = 0;

  const abort = () => {
    generation += 1;
    hooks.onAbort();
  };

  const run = async (work: () => Promise<void>, options: TransitionRunOptions = {}) => {
    const token = ++generation;
    const minVisibleMs = options.minVisibleMs ?? MIN_VISIBLE_MS;
    const maxHoldMs = options.maxHoldMs ?? MAX_HOLD_MS;
    const startedAt = Date.now();

    hooks.onShow({ immediate: options.immediate });

    let timer: ReturnType<typeof setTimeout> | null = null;
    try {
      let workPromise: Promise<void>;
      try {
        workPromise = Promise.resolve(work());
      } catch (syncErr) {
        workPromise = Promise.reject(syncErr);
      }
      const bounded = new Promise<void>((resolve, reject) => {
        timer = setTimeout(() => resolve(), maxHoldMs);
        workPromise.then(
          () => resolve(),
          (err) => {
            if (options.propagateError) reject(err);
            else resolve();
          },
        );
      });
      await bounded;
    } catch (err) {
      if (timer) clearTimeout(timer);
      if (token === generation) hooks.onAbort();
      throw err;
    } finally {
      if (timer) clearTimeout(timer);
    }

    if (token !== generation) return;

    const remaining = computeRemainingHoldMs(Date.now() - startedAt, minVisibleMs);
    if (remaining > 0) await wait(remaining);
    if (token !== generation) return;

    hooks.onExit();
  };

  return { run, abort };
}
