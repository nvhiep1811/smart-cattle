import type { ReactNode } from 'react';
import { View } from 'react-native';
import Svg, { Circle } from 'react-native-svg';

/** Android can lose rounded corners when a recycled transparent day gains a background. */
export function CalendarDayNumber({
  size,
  selected,
  children,
}: {
  size: number;
  selected: boolean;
  children: ReactNode;
}) {
  return (
    <View style={{ width: size, height: size, alignItems: 'center', justifyContent: 'center' }}>
      {selected && (
        <Svg width={size} height={size} style={{ position: 'absolute' }} pointerEvents="none">
          <Circle cx={size / 2} cy={size / 2} r={size / 2} fill="#111412" />
        </Svg>
      )}
      {children}
    </View>
  );
}
