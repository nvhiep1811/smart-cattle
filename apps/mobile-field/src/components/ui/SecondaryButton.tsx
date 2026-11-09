import { ActivityIndicator, Pressable, Text } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, type, useDesign } from '@/theme/responsive';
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
        minHeight: Math.max(44, u(46)),
        paddingHorizontal: u(16),
        borderRadius: u(12),
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor:
          variant === 'ghost' ? 'transparent' : primary ? colors.brandDeep : colors.fill,
        opacity: off ? 0.5 : pressed ? 0.85 : 1,
      })}
    >
      {loading ? (
        <ActivityIndicator color={primary ? '#fff' : colors.ink} />
      ) : (
        <Text
          numberOfLines={1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(u, 15, 20),
            {
              fontWeight: '700',
              color: primary ? '#fff' : variant === 'ghost' ? colors.inkMuted : colors.ink,
            },
          ]}
        >
          {label}
        </Text>
      )}
    </Pressable>
  );
}
