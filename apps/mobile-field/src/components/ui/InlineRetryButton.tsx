import { useLingui } from '@lingui/react/macro';
import { RefreshCw } from 'lucide-react-native';
import { ActivityIndicator, Pressable, Text } from 'react-native';
import { colors, iosText, MAX_SCALE, useDesign } from '@/theme';

/** Retry a local load without competing with the screen's main action. */
export function InlineRetryButton({
  onPress,
  loading = false,
  align = 'center',
}: {
  onPress: () => void;
  loading?: boolean;
  align?: 'start' | 'center';
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const label = loading ? t`Đang tải…` : t`Thử lại`;

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ busy: loading, disabled: loading }}
      disabled={loading}
      cssInterop={false}
      onPress={onPress}
      style={({ pressed }) => ({
        alignSelf: align === 'start' ? 'flex-start' : 'center',
        minWidth: 48,
        minHeight: 48,
        maxWidth: '100%',
        alignItems: 'center',
        justifyContent: 'center',
        flexDirection: 'row',
        gap: u(6),
        paddingStart: align === 'start' ? 0 : u(12),
        paddingEnd: u(12),
        paddingVertical: u(6),
        borderRadius: u(12),
        backgroundColor: pressed ? colors.brandSoft : 'transparent',
      })}
    >
      {loading ? (
        <ActivityIndicator accessible={false} size="small" color={colors.brandInk} />
      ) : (
        <RefreshCw accessible={false} size={u(16)} color={colors.brandInk} />
      )}
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[iosText(u, 'subheadline', '600'), { flexShrink: 1, color: colors.brandInk }]}
      >
        {label}
      </Text>
    </Pressable>
  );
}
