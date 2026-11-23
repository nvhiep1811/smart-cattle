import { useLingui } from '@lingui/react/macro';
import { ChevronLeft } from 'lucide-react-native';
import { Pressable } from 'react-native';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';

/** Canvas: 44 × 44 at (12, 52). The touch area never drops below 44. */
export function BackButton({ onPress, light = false }: { onPress: () => void; light?: boolean }) {
  const { t } = useLingui();
  const { u, top } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Quay lại`}
      onPress={onPress}
      hitSlop={8}
      style={{
        position: 'absolute',
        left: u(12),
        top: top(52),
        width: 44,
        height: 44,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      <ChevronLeft size={u(24)} strokeWidth={1.8} color={light ? '#fff' : colors.ink} />
    </Pressable>
  );
}
