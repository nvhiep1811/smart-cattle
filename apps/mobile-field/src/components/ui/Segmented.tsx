import { Pressable, Text, View } from 'react-native';
import { CountBadge } from '@/components/ui/CountBadge';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

export type SegmentOption<K extends string> = { key: K; label: string; count?: number };

type Props<K extends string> = {
  options: SegmentOption<K>[];
  value: K;
  onChange: (key: K) => void;
  label: string;
  countLabel?: (count: number) => string;
};

/** Grey track with a white raised thumb, each option optionally carrying a count. */
export function Segmented<K extends string>({
  options,
  value,
  onChange,
  label,
  countLabel,
}: Props<K>) {
  const { u } = useDesign();
  return (
    <View
      accessibilityRole="tablist"
      accessibilityLabel={label}
      style={{
        flexDirection: 'row',
        padding: u(3),
        borderRadius: u(12),
        backgroundColor: colors.fill,
      }}
    >
      {options.map((o) => {
        const on = o.key === value;
        return (
          <Pressable
            key={o.key}
            accessibilityRole="tab"
            accessibilityLabel={
              o.count == null ? o.label : `${o.label}, ${countLabel?.(o.count) ?? o.count}`
            }
            accessibilityState={{ selected: on }}
            onPress={() => {
              if (on) return;
              selectionFeedback();
              onChange(o.key);
            }}
            style={{
              flex: 1,
              minHeight: Math.max(48, u(40)),
              paddingVertical: u(5),
              paddingHorizontal: u(3),
              flexDirection: 'row',
              alignItems: 'center',
              justifyContent: 'center',
              gap: u(6),
              borderRadius: u(10),
              backgroundColor: on ? colors.surface : 'transparent',
              shadowColor: colors.ink,
              shadowOpacity: on ? 0.1 : 0,
              shadowRadius: 2,
              shadowOffset: { width: 0, height: 1 },
              elevation: on ? 1 : 0,
            }}
          >
            <Text
              textBreakStrategy="simple"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                iosText(u, 'footnote', on ? '600' : '500'),
                { color: on ? colors.ink : colors.inkMuted, flexShrink: 1, textAlign: 'center' },
              ]}
            >
              {o.label}
            </Text>
            <CountBadge count={o.count ?? 0} tone={on ? 'brand' : 'muted'} />
          </Pressable>
        );
      })}
    </View>
  );
}
