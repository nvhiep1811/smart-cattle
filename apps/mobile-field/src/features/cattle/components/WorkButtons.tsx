import { useLingui } from '@lingui/react/macro';
import { Camera, ClipboardPlus, type LucideIcon } from 'lucide-react-native';
import { Pressable, View } from 'react-native';
import { ActionLabel } from '@/components/ui/ActionLabel';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';

/**
 * The two things a worker does on their own, the same wherever they start (a cow's sheet, the barn's +): anything shown
 * by a photo (Việc khác, grey) and the readings of a cow (Thông số, green), as two equal buttons.
 */
function WorkButton({
  label,
  icon: Icon,
  primary,
  onPress,
}: {
  label: string;
  icon: LucideIcon;
  primary?: boolean;
  onPress: () => void;
}) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      cssInterop={false}
      style={({ pressed }) => ({
        flex: 1,
        minHeight: Math.max(52, u(52)),
        paddingHorizontal: u(8),
        paddingVertical: u(8),
        borderRadius: u(14),
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: primary ? '#0d5c3f' : colors.fill,
        opacity: pressed ? 0.85 : 1,
      })}
    >
      <ActionLabel label={label} icon={Icon} color={primary ? '#fff' : colors.ink} />
    </Pressable>
  );
}

export const OtherButton = ({ onPress }: { onPress: () => void }) => {
  const { t } = useLingui();
  return <WorkButton label={t`Việc khác`} icon={Camera} onPress={onPress} />;
};

export function WorkPair({ onOther, onReadings }: { onOther: () => void; onReadings: () => void }) {
  const { t } = useLingui();
  const { u } = useDesign();
  return (
    <View style={{ flexDirection: 'row', gap: u(10) }}>
      <OtherButton onPress={onOther} />
      <WorkButton label={t`Thông số`} icon={ClipboardPlus} primary onPress={onReadings} />
    </View>
  );
}
