import { useEffect } from 'react';
import { View, type DimensionValue } from 'react-native';
import Animated, {
  Easing,
  useAnimatedStyle,
  useReducedMotion,
  useSharedValue,
  withRepeat,
  withTiming,
} from 'react-native-reanimated';
import { useDesign } from '@/theme/responsive';

/** Single restrained SmartCattle skeleton bar (soft neutral pulse, respects Reduce Motion). */
export function SkeletonBlock({
  width,
  height,
  radius = 8,
}: {
  width: DimensionValue;
  height: number;
  radius?: number;
}) {
  const reduced = useReducedMotion();
  const opacity = useSharedValue(0.65);

  useEffect(() => {
    if (reduced) {
      opacity.value = 0.65;
      return;
    }
    opacity.value = withRepeat(
      withTiming(0.35, { duration: 750, easing: Easing.inOut(Easing.sin) }),
      -1,
      true,
    );
  }, [opacity, reduced]);

  const anim = useAnimatedStyle(() => ({ opacity: opacity.value }));

  return (
    <Animated.View
      style={[
        {
          width,
          height,
          borderRadius: radius,
          backgroundColor: '#e6ebe8',
        },
        anim,
      ]}
    />
  );
}

/** Clean white grouped skeleton panel matching SmartCattle list rows (no spinners). */
export function SkeletonListCard({ rows = 4 }: { rows?: number }) {
  const { u } = useDesign();
  return (
    <View
      style={{
        backgroundColor: '#ffffff',
        borderRadius: u(16),
        borderWidth: 1,
        borderColor: '#eef0ee',
        overflow: 'hidden',
      }}
    >
      {Array.from({ length: rows }).map((_, i) => (
        <View
          key={i}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(12),
            paddingHorizontal: u(16),
            paddingVertical: u(15),
            borderTopWidth: i > 0 ? 1 : 0,
            borderTopColor: '#f1f3f1',
          }}
        >
          <View style={{ flex: 1, gap: u(7) }}>
            <SkeletonBlock width={i % 2 === 0 ? '58%' : '46%'} height={u(14)} radius={u(6)} />
            <SkeletonBlock width={i % 2 === 0 ? '82%' : '70%'} height={u(11)} radius={u(5)} />
          </View>
          <SkeletonBlock width={u(32)} height={u(16)} radius={u(6)} />
        </View>
      ))}
    </View>
  );
}
