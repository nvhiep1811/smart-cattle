import type { ReactNode } from 'react';
import { Pressable, View, type StyleProp, type ViewStyle } from 'react-native';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';

type Props = {
  children: ReactNode;
  /** Makes the whole card a button (e.g. open the ticket). */
  onPress?: () => void;
  accessibilityLabel?: string;
  /** Inner padding in canvas px; 0 for edge-to-edge lists. */
  padding?: number;
  style?: StyleProp<ViewStyle>;
};

/** White surface with the canvas hairline and a faint drop, radius 16. */
export function Card({ children, onPress, accessibilityLabel, padding = 16, style }: Props) {
  const { u } = useDesign();
  const base: ViewStyle = {
    borderRadius: u(16),
    borderWidth: 1,
    borderColor: colors.line,
    backgroundColor: colors.surface,
    padding: u(padding),
    shadowColor: colors.ink,
    shadowOpacity: 0.04,
    shadowRadius: u(6),
    shadowOffset: { width: 0, height: u(2) },
    elevation: 1,
  };
  if (!onPress) return <View style={[base, style]}>{children}</View>;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      onPress={onPress}
      // NativeWind wraps every Pressable on native and drops a function style; opt out.
      cssInterop={false}
      style={({ pressed }) => [base, { opacity: pressed ? 0.85 : 1 }, style]}
    >
      {children}
    </Pressable>
  );
}
