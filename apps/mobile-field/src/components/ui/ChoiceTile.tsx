import type { LucideIcon } from 'lucide-react-native';
import { Pressable, Text } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

type Props = {
  icon: LucideIcon;
  label: string;
  selected: boolean;
  onPress: () => void;
  /** Two columns for long labels in a wrapping row of four. */
  paired?: boolean;
};

/** One of a row of big pick-one tiles (icon over label); the picked one is deep green. */
export function ChoiceTile({ icon: Icon, label, selected, onPress, paired }: Props) {
  const { u } = useDesign();
  return (
    <Pressable
      accessibilityRole="radio"
      accessibilityState={{ selected }}
      accessibilityLabel={label}
      onPress={() => {
        if (!selected) selectionFeedback();
        onPress();
      }}
      style={{
        flexGrow: 1,
        flexBasis: paired ? '45%' : 0,
        paddingVertical: u(6),
        paddingHorizontal: u(4),
        minHeight: u(84),
        borderRadius: u(16),
        alignItems: 'center',
        justifyContent: 'center',
        gap: u(8),
        backgroundColor: selected ? colors.brandDeep : colors.surface,
        borderWidth: 1,
        borderColor: selected ? colors.brandDeep : colors.line,
      }}
    >
      <Icon size={u(22)} strokeWidth={1.9} color={selected ? '#fff' : colors.ink} />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          iosText(u, 'subheadline', '600'),
          { color: selected ? '#fff' : colors.ink, textAlign: 'center', alignSelf: 'stretch' },
        ]}
      >
        {label}
      </Text>
    </Pressable>
  );
}
