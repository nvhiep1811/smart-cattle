import { Text, View } from 'react-native';
import type { ComponentProps } from 'react';
import Animated from 'react-native-reanimated';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

/** "SmartCattle" over a short amber rule; canvas position (28, 62) on every splash. */
export function BrandMark({
  light = false,
  entering,
}: {
  light?: boolean;
  entering?: ComponentProps<typeof Animated.View>['entering'];
}) {
  const { u, safeTop } = useDesign();
  return (
    <Animated.View
      entering={entering}
      style={{ position: 'absolute', left: u(28), top: safeTop + u(14), gap: u(10) }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          fontSize: u(15),
          lineHeight: u(18),
          fontWeight: '700',
          color: light ? '#fff' : colors.brandInk,
        }}
      >
        SmartCattle
      </Text>
      <View style={{ width: u(28), height: 2, backgroundColor: colors.amber }} />
    </Animated.View>
  );
}
