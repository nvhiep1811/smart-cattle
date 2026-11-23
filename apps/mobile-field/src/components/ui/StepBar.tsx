import { useLingui } from '@lingui/react/macro';
import { Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

type Props = {
  steps: readonly string[];
  /** Index of the current step; earlier steps are done. */
  current: number;
};

/** Progress bar split into labelled steps: done = deep green, current = brand, later = grey. */
export function StepBar({ steps, current }: Props) {
  const { t } = useLingui();
  const stepNumber = current + 1;
  const stepCount = steps.length;
  const stepName = steps[current];
  const { u } = useDesign();
  return (
    <View
      accessibilityRole="progressbar"
      accessibilityLabel={t`Bước ${stepNumber}/${stepCount}: ${stepName}`}
      style={{ flexDirection: 'row', gap: u(4) }}
    >
      {steps.map((s, i) => (
        <View key={s} style={{ flex: 1, gap: u(6) }}>
          <View
            style={{
              height: u(6),
              borderRadius: 3,
              backgroundColor:
                i < current ? colors.brandDeep : i === current ? colors.brand : colors.line,
            }}
          />
          <Text
            numberOfLines={1}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              iosText(u, 'caption2', i === current ? '600' : '400'),
              {
                textAlign: 'center',
                color: i === current ? colors.brandInk : i < current ? colors.ink : colors.faint,
              },
            ]}
          >
            {s}
          </Text>
        </View>
      ))}
    </View>
  );
}
