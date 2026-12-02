import { useLingui } from '@lingui/react/macro';
import { ChevronLeft } from 'lucide-react-native';
import { Pressable } from 'react-native';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';

/** Canvas: 48 × 48 touch target cleared cleanly below the device status bar / notch. */
export function BackButton({ onPress, light = false }: { onPress: () => void; light?: boolean }) {
  const { t } = useLingui();
  const { u, safeTop } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Quay lại`}
      onPress={onPress}
      hitSlop={8}
      style={{
        position: 'absolute',
        left: u(12),
        top: safeTop + u(8),
        width: 48,
        height: 48,
        borderRadius: 24,
        alignItems: 'center',
        justifyContent: 'center',
        zIndex: 20,
      }}
    >
      <ChevronLeft size={u(24)} strokeWidth={1.8} color={light ? '#fff' : colors.ink} />
    </Pressable>
  );
}
