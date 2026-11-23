import { Camera, ClipboardPlus, type LucideIcon } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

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
      // FooterBar's own size: flex, 52 high, 14 round.
      style={({ pressed }) => ({
        flex: 1,
        height: Math.max(52, u(52)),
        borderRadius: u(14),
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'center',
        gap: u(8),
        backgroundColor: primary ? '#0d5c3f' : colors.fill,
        opacity: pressed ? 0.85 : 1,
      })}
    >
      <Icon size={u(19)} strokeWidth={2} color={primary ? '#fff' : colors.ink} />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[iosText(u, 'headline'), { color: primary ? '#fff' : colors.ink }]}
      >
        {label}
      </Text>
    </Pressable>
  );
}

export const OtherButton = ({ onPress }: { onPress: () => void }) => (
  <WorkButton label="Việc khác" icon={Camera} onPress={onPress} />
);

export function WorkPair({ onOther, onReadings }: { onOther: () => void; onReadings: () => void }) {
  const { u } = useDesign();
  return (
    <View style={{ flexDirection: 'row', gap: u(10) }}>
      <OtherButton onPress={onOther} />
      <WorkButton label="Thông số" icon={ClipboardPlus} primary onPress={onReadings} />
    </View>
  );
}
