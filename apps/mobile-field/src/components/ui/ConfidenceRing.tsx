import { useLingui } from '@lingui/react/macro';
import { Text, View } from 'react-native';
import Svg, { Circle } from 'react-native-svg';

/** Confidence 0–100 as a ring with the number in its middle. */
export function ConfidenceRing({
  value,
  color,
  size,
}: {
  value: number;
  color: string;
  size: number;
}) {
  const stroke = Math.max(4, size * 0.08);
  const r = (size - stroke) / 2;
  const length = 2 * Math.PI * r;
  const pct = Math.max(0, Math.min(100, value));
  const { t } = useLingui();
  const shown = pct.toFixed(0);
  return (
    <View
      accessibilityLabel={t`Độ tin cậy ${shown} phần trăm`}
      style={{ width: size, height: size, alignItems: 'center', justifyContent: 'center' }}
    >
      <Svg width={size} height={size} style={{ position: 'absolute' }}>
        <Circle
          cx={size / 2}
          cy={size / 2}
          r={r}
          stroke="rgba(255,255,255,0.16)"
          strokeWidth={stroke}
          fill="none"
        />
        <Circle
          cx={size / 2}
          cy={size / 2}
          r={r}
          stroke={color}
          strokeWidth={stroke}
          strokeLinecap="round"
          fill="none"
          strokeDasharray={`${length} ${length}`}
          strokeDashoffset={length * (1 - pct / 100)}
          transform={`rotate(-90 ${size / 2} ${size / 2})`}
        />
      </Svg>
      <Text
        maxFontSizeMultiplier={1}
        style={{ color: '#fff', fontSize: size * 0.26, fontWeight: '700' }}
      >
        {pct.toFixed(0)}%
      </Text>
    </View>
  );
}
