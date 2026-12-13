import { Platform, Text, View, useWindowDimensions } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

type Props = {
  count: number;
  tone?: 'brand' | 'danger' | 'warning' | 'muted';
  /** Overlay on an icon. Without an anchor the badge sits inline beside a label. */
  anchor?: { top: number; right: number };
};

/** Parent controls announce the exact count, including when the visual count is capped. */
export function CountBadge({ count, tone = 'brand', anchor }: Props) {
  const { u } = useDesign();
  const { fontScale } = useWindowDimensions();
  if (count <= 0) return null;

  // Scale the circle and digits together, without Android scaling the line box twice.
  const fontSize = u(anchor ? 10 : 11) * Math.min(fontScale, MAX_SCALE);
  const borderWidth = anchor ? 2 : 0;
  const diameter = Math.max(u(anchor ? 18 : 20), fontSize * 1.4 + 2 * borderWidth);
  const single = count < 10;
  const label = count > 99 ? '99+' : String(count);
  // Android's narrow "1" leaves a wider right bearing when there are no other digits.
  const opticalInset = Platform.OS === 'android' && /^1+$/.test(label) ? fontSize * 0.05 : 0;
  return (
    <View
      pointerEvents="none"
      accessible={false}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      style={{
        ...(anchor && { position: 'absolute', ...anchor }),
        flexShrink: 0,
        width: single ? diameter : undefined,
        minWidth: diameter,
        height: diameter,
        paddingHorizontal: single ? 0 : u(anchor ? 4 : 5),
        borderRadius: diameter / 2,
        borderWidth,
        borderColor: colors.surface,
        backgroundColor: tone === 'muted' ? colors.lineStrong : colors[tone],
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      <Text
        allowFontScaling={false}
        style={{
          color: tone === 'muted' ? colors.ink : colors.surface,
          fontSize,
          fontWeight: '600',
          includeFontPadding: false,
          textAlign: 'center',
          transform: opticalInset ? [{ translateX: opticalInset }] : undefined,
        }}
      >
        {label}
      </Text>
    </View>
  );
}
