import { Image } from 'expo-image';
import { Pressable, Text } from 'react-native';
import { colors, MAX_SCALE, useDesign } from '@/theme';

/** A visible label makes the mascot recognizable as an action, not decoration. */
export function AssistantEntryButton({ label, onPress }: { label: string; onPress: () => void }) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      cssInterop={false}
      style={({ pressed }) => ({
        minHeight: 48,
        paddingHorizontal: u(10),
        paddingVertical: u(6),
        borderRadius: 24,
        backgroundColor: colors.fill,
        flexDirection: 'row',
        gap: u(4),
        alignItems: 'center',
        justifyContent: 'center',
        opacity: pressed ? 0.75 : 1,
      })}
    >
      <Image
        source={require('@/assets/images/onboarding/cow-head.png')}
        style={{ width: u(24), height: u(24) }}
        contentFit="contain"
      />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(13), fontWeight: '600', color: colors.ink }}
      >
        {label}
      </Text>
    </Pressable>
  );
}
