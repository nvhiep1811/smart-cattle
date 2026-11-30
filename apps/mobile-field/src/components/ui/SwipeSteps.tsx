import { useCallback, useEffect, useMemo, type ReactNode } from 'react';
import { useWindowDimensions, type LayoutChangeEvent } from 'react-native';
import { Gesture, GestureDetector, GestureHandlerRootView } from 'react-native-gesture-handler';
import Animated, {
  Easing,
  useAnimatedStyle,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { scheduleOnRN } from 'react-native-worklets';
import { pressSpring, selectionFeedback } from '@/utils/motion';
import { swipeDecision } from '@/utils/swipeStep';

const TURN_OUT = { duration: 150, easing: Easing.out(Easing.cubic) } as const;
const TURN_IN = { duration: 190, easing: Easing.out(Easing.cubic) } as const;

/**
 * Horizontal step pager for step-by-step run screens (`FeedRunScreen`, `StepRunScreen`).
 * Past threshold in an allowed direction, the current step slides completely off-screen, the step switches,
 * and the new step slides in from the opposite edge. Under threshold or disallowed directions spring back with `pressSpring`.
 */
export function SwipeSteps({
  stepKey,
  canPrev,
  canNext,
  onPrev,
  onNext,
  children,
}: {
  /** Active step identifier so the incoming page slides in right after React commits the new step. */
  stepKey?: number | string;
  canPrev: boolean;
  canNext: boolean;
  onPrev: () => void;
  onNext: () => void;
  children: ReactNode;
}) {
  const { width: windowWidth } = useWindowDimensions();
  const translateX = useSharedValue(0);
  const widthSV = useSharedValue(windowWidth);
  const canPrevSV = useSharedValue(canPrev);
  const canNextSV = useSharedValue(canNext);
  const leavingSV = useSharedValue(false);
  const enterDirSV = useSharedValue(0);

  useEffect(() => {
    canPrevSV.set(canPrev);
    canNextSV.set(canNext);
  }, [canPrev, canNext, canPrevSV, canNextSV]);

  useEffect(() => {
    widthSV.set(windowWidth);
  }, [windowWidth, widthSV]);

  useEffect(() => {
    const dir = enterDirSV.get();
    if (dir === 0) return;
    enterDirSV.set(0);
    leavingSV.set(false);
    const w = Math.max(1, widthSV.get());
    translateX.set(dir * w);
    translateX.set(withTiming(0, TURN_IN));
  }, [stepKey, enterDirSV, leavingSV, translateX, widthSV]);

  const completeTurn = useCallback(
    (dir: -1 | 1) => {
      selectionFeedback();
      if (dir === -1) onPrev();
      else onNext();
      // Fallback when caller does not pass `stepKey`: slide in on the next animation frame.
      if (stepKey === undefined) {
        requestAnimationFrame(() => {
          const d = enterDirSV.get();
          if (d === 0) return;
          enterDirSV.set(0);
          leavingSV.set(false);
          const w = Math.max(1, widthSV.get());
          translateX.set(d * w);
          translateX.set(withTiming(0, TURN_IN));
        });
      }
    },
    [enterDirSV, leavingSV, onNext, onPrev, stepKey, translateX, widthSV],
  );

  const onLayout = useCallback(
    (e: LayoutChangeEvent) => {
      const w = e.nativeEvent.layout.width;
      if (w > 0) widthSV.set(w);
    },
    [widthSV],
  );

  const pan = useMemo(
    () =>
      Gesture.Pan()
        .activeOffsetX([-20, 20])
        .failOffsetY([-15, 15])
        .onUpdate((e) => {
          'worklet';
          if (leavingSV.get()) return;
          const allowed = (e.translationX > 0 && canPrevSV.get()) || (e.translationX < 0 && canNextSV.get());
          translateX.set(allowed ? e.translationX : e.translationX * 0.22);
        })
        .onEnd((e) => {
          'worklet';
          if (leavingSV.get()) return;
          const w = Math.max(1, widthSV.get());
          const dir = swipeDecision(
            e.translationX,
            e.velocityX,
            w,
            canPrevSV.get(),
            canNextSV.get(),
          );
          if (dir === 0) {
            translateX.set(withSpring(0, pressSpring));
            return;
          }
          leavingSV.set(true);
          enterDirSV.set(dir);
          translateX.set(
            withTiming(-dir * w, TURN_OUT, (finished) => {
              if (finished) scheduleOnRN(completeTurn, dir);
              else {
                leavingSV.set(false);
                enterDirSV.set(0);
              }
            }),
          );
        })
        .onFinalize(() => {
          'worklet';
          if (!leavingSV.get() && translateX.get() !== 0) {
            translateX.set(withSpring(0, pressSpring));
          }
        }),
    [canNextSV, canPrevSV, completeTurn, enterDirSV, leavingSV, translateX, widthSV],
  );

  const animatedStyle = useAnimatedStyle(() => ({
    transform: [{ translateX: translateX.get() }],
  }));

  return (
    <GestureHandlerRootView style={{ flex: 1, minHeight: 0, overflow: 'hidden' }}>
      <GestureDetector gesture={pan}>
        <Animated.View onLayout={onLayout} style={[{ flex: 1, minHeight: 0 }, animatedStyle]}>
          {children}
        </Animated.View>
      </GestureDetector>
    </GestureHandlerRootView>
  );
}
