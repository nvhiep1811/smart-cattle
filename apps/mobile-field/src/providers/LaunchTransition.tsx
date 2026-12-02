import {
  createContext,
  useCallback,
  useContext,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { BrandLaunchOverlay, type LaunchOverlayPhase } from '@/components/ui';
import {
  createTransitionController,
  type TransitionRunOptions,
} from '@/lib/launchTransitionTiming';
import { successFeedback } from '@/utils/motion';

export interface LaunchTransitionRunOptions extends TransitionRunOptions {
  /** Play a light success haptic as the brand mark dissolves into the destination screen. */
  hapticOnRelease?: boolean;
}

interface LaunchTransitionContextValue {
  /** Covers the entire navigation stack with the white logo mark, executes `work`, then dissolves smoothly. */
  runTransition: (
    work: () => Promise<void>,
    options?: LaunchTransitionRunOptions,
  ) => Promise<void>;
  /** Immediately hides the overlay without exit animation (for error rollback). */
  abortTransition: () => void;
}

const LaunchTransitionContext = createContext<LaunchTransitionContextValue | null>(null);

const nextFrame = () =>
  new Promise<void>((resolve) => {
    if (typeof requestAnimationFrame === 'function') {
      requestAnimationFrame(() => resolve());
    } else {
      resolve();
    }
  });

/**
 * Root-level provider sitting above expo-router's Stack so route swaps (`(auth)` -> `(app)`)
 * happen completely behind the white SmartCattle logo overlay with zero flash or remount.
 */
export function LaunchTransitionProvider({ children }: { children: ReactNode }) {
  const [phase, setPhase] = useState<LaunchOverlayPhase>('hidden');
  const [immediate, setImmediate] = useState(false);
  const hapticOnReleaseRef = useRef(false);

  const controllerRef = useRef<ReturnType<typeof createTransitionController> | null>(null);
  controllerRef.current ??= createTransitionController({
    onShow: (opts) => {
      setImmediate(Boolean(opts?.immediate));
      setPhase('showing');
    },
    onExit: () => {
      if (hapticOnReleaseRef.current) {
        hapticOnReleaseRef.current = false;
        successFeedback();
      }
      setPhase('exiting');
    },
    onAbort: () => {
      hapticOnReleaseRef.current = false;
      setPhase('hidden');
    },
  });

  const handleExited = useCallback(() => {
    setPhase((current) => (current === 'exiting' ? 'hidden' : current));
  }, []);

  const runTransition = useCallback(
    (work: () => Promise<void>, options?: LaunchTransitionRunOptions) => {
      hapticOnReleaseRef.current = Boolean(options?.hapticOnRelease);
      return controllerRef.current!.run(async () => {
        await work();
        // Allow one animation frame so the destination screen commits Frame 0 behind the overlay.
        await nextFrame();
      }, options);
    },
    [],
  );

  const abortTransition = useCallback(() => {
    controllerRef.current?.abort();
  }, []);

  const value = useMemo<LaunchTransitionContextValue>(
    () => ({ runTransition, abortTransition }),
    [runTransition, abortTransition],
  );

  return (
    <LaunchTransitionContext.Provider value={value}>
      {children}
      <BrandLaunchOverlay phase={phase} immediate={immediate} onExited={handleExited} />
    </LaunchTransitionContext.Provider>
  );
}

export function useLaunchTransition(): LaunchTransitionContextValue {
  const ctx = useContext(LaunchTransitionContext);
  if (!ctx) {
    throw new Error('useLaunchTransition must be used within LaunchTransitionProvider');
  }
  return ctx;
}
