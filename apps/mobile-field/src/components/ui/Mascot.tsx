import { Image } from 'expo-image';
import { View } from 'react-native';
import { colors } from '@/theme/colors';

/** The cow mascot, as the assistant's round face. */
export function Mascot({ size }: { size: number }) {
  const insetSize = Math.round(size * 0.82);
  return (
    <View
      style={{
        width: size,
        height: size,
        borderRadius: size / 2,
        backgroundColor: colors.surface,
        borderWidth: 1.5,
        borderColor: colors.brand,
        alignItems: 'center',
        justifyContent: 'center',
        overflow: 'hidden',
      }}
    >
      <Image
        source={require('@/assets/images/onboarding/cow-head.png')}
        contentFit="contain"
        style={{ width: insetSize, height: insetSize }}
      />
    </View>
  );
}
