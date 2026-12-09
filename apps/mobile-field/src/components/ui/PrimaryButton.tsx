import { useRef } from 'react';
import {
  ActivityIndicator,
  Pressable,
  Text,
  type PressableProps,
  type StyleProp,
  type TextStyle,
  type ViewStyle,
} from 'react-native';
import Animated, { useAnimatedStyle, useSharedValue, withSpring } from 'react-native-reanimated';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { pressSpring, tapFeedback } from '@/utils/motion';

const AnimatedPressable = Animated.createAnimatedComponent(Pressable);

type Props = Omit<PressableProps, 'children' | 'style'> & {
  label: string;
  loading?: boolean;
  labelStyle?: StyleProp<TextStyle>;
  style?: StyleProp<ViewStyle>;
};

/**
 * The canvas's main action: full width, 56 tall, deep green, radius 16 — scaled to the phone.
 * Pressing sinks it to 97% on a spring with a light haptic tap. Styles are plain objects:
 * NativeWind's JSX transform drops a Pressable `style` callback on device.
 */
export function PrimaryButton({
  label,
  loading,
  disabled,
  labelStyle,
  style,
  onPressIn,
  onPressOut,
  onPress,
  ...rest
}: Props) {
  const { u } = useDesign();
  const scale = useSharedValue(1);
  const lastTapRef = useRef(0);
  const off = disabled || loading;
  const animated = useAnimatedStyle(() => ({ transform: [{ scale: scale.value }] }));

  return (
    <AnimatedPressable
      accessibilityRole="button"
      accessibilityState={{ disabled: !!off, busy: !!loading }}
      disabled={off}
      onPressIn={(e) => {
        scale.set(withSpring(0.97, pressSpring));
        onPressIn?.(e);
      }}
      onPressOut={(e) => {
        scale.set(withSpring(1, pressSpring));
        onPressOut?.(e);
      }}
      onPress={(e) => {
        const now = Date.now();
        if (now - lastTapRef.current < 350) return;
        lastTapRef.current = now;
        tapFeedback();
        onPress?.(e);
      }}
      style={[
        {
          minHeight: Math.max(48, u(56)),
          borderRadius: u(16),
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: colors.brandDeep,
          opacity: off ? 0.45 : 1,
        },
        style,
        animated,
      ]}
      {...rest}
    >
      {loading ? (
        <ActivityIndicator color="#fff" />
      ) : (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            {
              color: '#fff',
              ...iosText(u, 'headline'),
              letterSpacing: -u(17) * 0.02,
            },
            labelStyle,
          ]}
        >
          {label}
        </Text>
      )}
    </AnimatedPressable>
  );
}
