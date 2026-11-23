import { useEffect, type ReactNode } from 'react';
import { View, type StyleProp, type ViewStyle } from 'react-native';
import Animated, {
  cancelAnimation,
  Easing,
  interpolateColor,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withRepeat,
  withTiming,
} from 'react-native-reanimated';

const RED = '#e11d48';

/**
 * A number or dot that waits for the owner (readings saying the cow is not well, design: khẩn cấp và điểm nhân viên,
 * mục 2): it breathes down to a third and back every 1.4 s, and a dot (halo: its size) sends a red ripple out around
 * itself. Never a hard flash. Off, or with the phone's reduced motion on, it stands still.
 */
export function Pulse({
  on,
  children,
  style,
  halo,
}: {
  on: boolean;
  children: ReactNode;
  style?: StyleProp<ViewStyle>;
  /** The dot's size: a ripple of it spreads out while on. */
  halo?: number;
}) {
  const still = useReducedMotion();
  const fade = useSharedValue(1);
  const ring = useSharedValue(0);
  useEffect(() => {
    if (on && !still) {
      fade.value = withRepeat(
        withTiming(0.3, { duration: 700, easing: Easing.inOut(Easing.quad) }),
        -1,
        true,
      );
      ring.value = withRepeat(
        withTiming(1, { duration: 1400, easing: Easing.out(Easing.quad) }),
        -1,
        false,
      );
    } else {
      cancelAnimation(fade);
      cancelAnimation(ring);
      fade.value = 1;
      ring.value = 0;
    }
  }, [on, still, fade, ring]);
  const look = useAnimatedStyle(() => ({ opacity: fade.value }));
  const wave = useAnimatedStyle(() => ({
    opacity: 0.65 * (1 - ring.value),
    transform: [{ scale: 1 + 2.4 * ring.value }],
  }));
  if (halo == null) return <Animated.View style={[style, look]}>{children}</Animated.View>;
  return (
    <View style={[style, { alignItems: 'center', justifyContent: 'center' }]}>
      {on && !still && (
        <Animated.View
          pointerEvents="none"
          style={[
            {
              position: 'absolute',
              width: halo,
              height: halo,
              borderRadius: halo / 2,
              backgroundColor: RED,
            },
            wave,
          ]}
        />
      )}
      {children}
    </View>
  );
}

/**
 * A surface waiting for the owner: its ground washes from `from` to a soft red and back every 1.4 s, so the whole tile
 * lights up, not only its number. Still with reduced motion (a steady soft red).
 */
export function useWash(on: boolean, from: string) {
  const still = useReducedMotion();
  const wash = useSharedValue(0);
  useEffect(() => {
    if (on && !still)
      wash.value = withRepeat(
        withTiming(1, { duration: 700, easing: Easing.inOut(Easing.quad) }),
        -1,
        true,
      );
    else {
      cancelAnimation(wash);
      wash.value = on ? 1 : 0;
    }
  }, [on, still, wash]);
  return useAnimatedStyle(() => ({
    backgroundColor: interpolateColor(wash.value, [0, 1], [from, '#fde1e7']),
  }));
}
