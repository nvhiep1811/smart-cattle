import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Platform, Pressable, View } from 'react-native';
import Animated, {
  Easing,
  interpolate,
  useAnimatedStyle,
  useSharedValue,
  withSequence,
  withTiming,
} from 'react-native-reanimated';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

type Props<T> = {
  items: T[];
  keyOf: (item: T) => string;
  /** One card's face; `front` is the card on top. */
  renderCard: (item: T, front: boolean) => ReactNode;
  /** The top card's height; the cards behind peek out above it. */
  height: number;
  width?: number;
  radius: number;
  /** How far each card behind shows above the one in front. */
  peek: number;
  /** In place of turning to the next photo (a small stack that opens elsewhere). */
  onPress?: () => void;
  /** Page dots under a stack of more than one. */
  dots?: boolean;
  accessibilityLabel?: string;
};

/**
 * A pile of photos: the top one flat, up to two behind it peeking out above, each tilted a little the other way and
 * dimmed with depth. A tap throws the top photo aside and tucks it under the pile, so the next one comes up.
 */
export function PhotoStack<T>({
  items,
  keyOf,
  renderCard,
  height,
  width,
  radius,
  peek,
  onPress,
  dots,
  accessibilityLabel,
}: Props<T>) {
  const { u } = useDesign();
  const [front, setFront] = useState(0);
  const [measured, setMeasured] = useState(width ?? 0);
  const n = items.length;
  const top = n > 0 ? front % n : 0;
  const many = n > 1;

  return (
    <View>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={accessibilityLabel}
        disabled={!onPress && !many}
        onPress={() => {
          selectionFeedback();
          if (onPress) onPress();
          else setFront((f) => (f + 1) % n);
        }}
        onLayout={(e) => !width && setMeasured(e.nativeEvent.layout.width)}
        style={{ width, height: height + (many ? peek * Math.min(n - 1, 2) : 0) }}
      >
        <View style={{ position: 'absolute', left: 0, right: 0, bottom: 0, height }}>
          {items.map((item, i) => (
            <Card
              key={keyOf(item)}
              slot={(i - top + n) % n}
              count={n}
              peek={peek}
              radius={radius}
              throwBy={measured * 0.5}
            >
              {renderCard(item, i === top)}
            </Card>
          ))}
        </View>
      </Pressable>
      {dots && many && (
        <View
          style={{ flexDirection: 'row', justifyContent: 'center', gap: u(6), marginTop: u(10) }}
        >
          {items.map((item, i) => (
            <View
              key={keyOf(item)}
              style={{
                width: i === top ? u(16) : u(6),
                height: u(6),
                borderRadius: u(3),
                backgroundColor: i === top ? colors.ink : colors.lineStrong,
              }}
            />
          ))}
        </View>
      )}
    </View>
  );
}

const EASE = Easing.bezier(0.22, 1, 0.36, 1);

function Card({
  slot,
  count,
  peek,
  radius,
  throwBy,
  children,
}: {
  slot: number;
  count: number;
  peek: number;
  radius: number;
  throwBy: number;
  children: ReactNode;
}) {
  const pos = useSharedValue(slot);
  const swing = useSharedValue(0);
  const was = useRef(slot);

  useEffect(() => {
    // The top card going to the bottom swings out to the side first, so it is seen passing behind the pile.
    if (was.current === 0 && slot === count - 1 && count > 1) {
      swing.value = withSequence(
        withTiming(1, { duration: 190, easing: Easing.out(Easing.cubic) }),
        withTiming(0, { duration: 300, easing: EASE }),
      );
      pos.value = withTiming(slot, { duration: 470, easing: Easing.inOut(Easing.cubic) });
    } else pos.value = withTiming(slot, { duration: 380, easing: EASE });
    was.current = slot;
  }, [slot, count, pos, swing]);

  const style = useAnimatedStyle(() => {
    const p = Math.min(pos.value, 2);
    return {
      zIndex: Math.round(100 - pos.value * 10),
      opacity: interpolate(pos.value, [2, 2.8], [1, 0], 'clamp'),
      transform: [
        { translateX: swing.value * throwBy },
        { translateY: -p * peek },
        { scale: 1 - p * 0.05 },
        { rotate: `${interpolate(p, [0, 1, 2], [0, -3.2, 2.6]) + swing.value * 10}deg` },
      ],
    };
  });
  const shade = useAnimatedStyle(() => ({
    opacity: interpolate(pos.value, [0, 1, 2], [0, 0.14, 0.26], 'clamp'),
  }));

  return (
    <Animated.View
      style={[
        {
          position: 'absolute',
          left: 0,
          right: 0,
          top: 0,
          bottom: 0,
          borderRadius: radius,
          backgroundColor: colors.fill,
          ...Platform.select({
            web: { boxShadow: '0 6px 18px rgba(17,20,18,0.16)' },
            default: {
              shadowColor: '#111412',
              shadowOpacity: 0.16,
              shadowRadius: 12,
              shadowOffset: { width: 0, height: 6 },
              elevation: 4,
            },
          }),
        },
        style,
      ]}
    >
      <View style={{ flex: 1, borderRadius: radius, overflow: 'hidden' }}>
        {children}
        <Animated.View
          pointerEvents="none"
          style={[
            { position: 'absolute', left: 0, right: 0, top: 0, bottom: 0, backgroundColor: '#000' },
            shade,
          ]}
        />
      </View>
    </Animated.View>
  );
}
