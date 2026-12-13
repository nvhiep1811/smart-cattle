import { ActivityIndicator, Pressable, Text } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { tapFeedback } from '@/utils/motion';

type Props = {
  label: string;
  onPress: () => void;
  /** `primary` deep green, `plain` grey fill, `ghost` text only. */
  variant?: 'primary' | 'plain' | 'ghost';
  disabled?: boolean;
  loading?: boolean;
  /** Fill the row's free width (two side-by-side choices). */
  grow?: boolean;
};

/** Compact action used inside cards and sheets; PrimaryButton stays the screen's one big CTA. */
export function SecondaryButton({
  label,
  onPress,
  variant = 'plain',
  disabled,
  loading,
  grow,
}: Props) {
  const { u } = useDesign();
  const primary = variant === 'primary';
  const off = disabled || loading;
  const foreground = off
    ? colors.forest
    : primary
      ? '#fff'
      : variant === 'ghost'
        ? colors.inkMuted
        : colors.ink;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled: !!off, busy: !!loading }}
      disabled={off}
      onPress={() => {
        tapFeedback();
        onPress();
      }}
      // NativeWind wraps every Pressable on native and drops a function style; opt out.
      cssInterop={false}
      style={({ pressed }) => ({
        flex: grow ? 1 : undefined,
        minHeight: Math.max(48, u(46)),
        paddingVertical: u(8),
        paddingHorizontal: u(16),
        borderRadius: u(12),
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor:
          variant === 'ghost'
            ? 'transparent'
            : off
              ? colors.lineStrong
              : primary
                ? colors.brandDeep
                : colors.fill,
        opacity: pressed ? 0.85 : 1,
      })}
    >
      {loading ? (
        <ActivityIndicator color={foreground} />
      ) : (
        <Text
          textBreakStrategy="simple"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            iosText(u, 'subheadline', '600'),
            {
              color: foreground,
              alignSelf: 'stretch',
              textAlign: 'center',
            },
          ]}
        >
          {label}
        </Text>
      )}
    </Pressable>
  );
}
