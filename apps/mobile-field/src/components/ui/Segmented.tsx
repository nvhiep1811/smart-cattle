import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, type, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

export type SegmentOption<K extends string> = { key: K; label: string; count?: number };

type Props<K extends string> = {
  options: SegmentOption<K>[];
  value: K;
  onChange: (key: K) => void;
  label: string;
};

/** Grey track with a white raised thumb, each option optionally carrying a count. */
export function Segmented<K extends string>({ options, value, onChange, label }: Props<K>) {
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
            accessibilityState={{ selected: on }}
            onPress={() => {
              if (on) return;
              selectionFeedback();
              onChange(o.key);
            }}
            style={{
              flex: 1,
              minHeight: Math.max(40, u(40)),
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
              numberOfLines={1}
              maxFontSizeMultiplier={MAX_SCALE}
              style={[
                type(u, 14, 18),
                { fontWeight: on ? '700' : '500', color: on ? colors.ink : colors.inkMuted },
              ]}
            >
              {o.label}
            </Text>
            {o.count != null ? (
              <View
                style={{
                  minWidth: u(20),
                  height: u(20),
                  paddingHorizontal: u(5),
                  borderRadius: 999,
                  alignItems: 'center',
                  justifyContent: 'center',
                  backgroundColor: on ? colors.brandDeep : colors.lineStrong,
                }}
              >
                <Text
                  style={{ fontSize: u(11), fontWeight: '700', color: on ? '#fff' : colors.ink }}
                >
                  {o.count}
                </Text>
              </View>
            ) : null}
          </Pressable>
        );
      })}
    </View>
  );
}
