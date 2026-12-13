import type { LucideIcon } from 'lucide-react-native';
import { Text } from 'react-native';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

/** Give text the whole row. Measuring an icon and a tight text box separately
 * can wrap the last word on Android even when the button has room. */
export function ActionLabel({
  icon: Icon,
  label,
  color,
}: {
  icon?: LucideIcon;
  label: string;
  color: string;
}) {
  const { u } = useDesign();
  return (
    <Text
      maxFontSizeMultiplier={MAX_SCALE}
      textBreakStrategy="simple"
      style={[iosText(u, 'headline'), { color, flex: 1, textAlign: 'center' }]}
    >
      {Icon && (
        <Icon
          size={u(18)}
          strokeWidth={2}
          color={color}
          style={{ transform: [{ translateY: u(3) }] }}
        />
      )}
      {Icon ? '\u00a0\u00a0' : ''}
      {label}
    </Text>
  );
}
