import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, type, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

export type SliderStop<K extends string> = { key: K; label: string; hint?: string };

type Props<K extends string> = {
  stops: SliderStop<K>[];
  value: K;
  onChange: (key: K) => void;
  label: string;
};

/**
 * A few-stop scale (e.g. "how badly is work affected"): a track with a knob on the chosen stop,
 * stop labels below, the chosen one bold with its hint. Each stop is a 44-wide tap target.
 */
export function StepSlider<K extends string>({ stops, value, onChange, label }: Props<K>) {
  const { u } = useDesign();
  const index = Math.max(
    0,
    stops.findIndex((s) => s.key === value),
  );
  const frac = stops.length > 1 ? index / (stops.length - 1) : 0;
  return (
    <View accessibilityRole="radiogroup" accessibilityLabel={label} style={{ gap: u(10) }}>
      <View style={{ height: u(28), justifyContent: 'center', marginHorizontal: u(14) }}>
        <View style={{ height: u(4), borderRadius: 99, backgroundColor: colors.fill }} />
        <View
          style={{
            position: 'absolute',
            left: 0,
            width: `${frac * 100}%`,
            height: u(4),
            borderRadius: 99,
            backgroundColor: colors.brandDeep,
          }}
        />
        {stops.map((s, i) => {
          const left = `${(stops.length > 1 ? i / (stops.length - 1) : 0) * 100}%` as const;
          const on = i === index;
          return (
            <View
              key={s.key}
              pointerEvents="none"
              style={{
                position: 'absolute',
                left,
                marginLeft: on ? -u(14) : -u(4),
                width: on ? u(28) : u(8),
                height: on ? u(28) : u(8),
                borderRadius: 99,
                backgroundColor: on
                  ? colors.surface
                  : i < index
                    ? colors.brandDeep
                    : colors.lineStrong,
                borderWidth: on ? 1 : 0,
                borderColor: colors.line,
                shadowColor: colors.ink,
                shadowOpacity: on ? 0.18 : 0,
                shadowRadius: 4,
                shadowOffset: { width: 0, height: 2 },
                elevation: on ? 2 : 0,
              }}
            />
          );
        })}
      </View>
      <View style={{ flexDirection: 'row' }}>
        {stops.map((s, i) => {
          const on = i === index;
          return (
            <Pressable
              key={s.key}
              accessibilityRole="radio"
              accessibilityState={{ selected: on }}
              accessibilityLabel={s.hint ? `${s.label}, ${s.hint}` : s.label}
              onPress={() => {
                if (on) return;
                selectionFeedback();
                onChange(s.key);
              }}
              style={{
                flex: 1,
                minHeight: 44,
                alignItems: i === 0 ? 'flex-start' : i === stops.length - 1 ? 'flex-end' : 'center',
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  type(u, 13, 18),
                  { fontWeight: on ? '700' : '400', color: on ? colors.ink : colors.inkMuted },
                ]}
              >
                {s.label}
              </Text>
              {on && s.hint ? (
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 12, 16), { color: colors.inkMuted }]}
                >
                  {s.hint}
                </Text>
              ) : null}
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}
