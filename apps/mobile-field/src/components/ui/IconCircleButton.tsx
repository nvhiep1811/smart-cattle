import type { LucideIcon } from 'lucide-react-native';
import { Pressable } from 'react-native';
import { CountBadge } from '@/components/ui/CountBadge';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

type Props = {
  icon: LucideIcon;
  label: string;
  onPress: () => void;
  /** `primary` = deep green (the screen's one create action); `plain` = grey fill. */
  variant?: 'primary' | 'plain';
  /** Small count badge, e.g. unread replies. */
  badge?: number;
};

/** 44-tall round header action from the canvas (history, +, flash…). */
export function IconCircleButton({ icon: Icon, label, onPress, variant = 'plain', badge }: Props) {
  const { u } = useDesign();
  const primary = variant === 'primary';
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={badge ? `${label}, ${badge}` : label}
      onPress={() => {
        selectionFeedback();
        onPress();
      }}
      hitSlop={4}
      // NativeWind wraps every Pressable on native and drops a function style; opt out.
      cssInterop={false}
      style={({ pressed }) => ({
        width: Math.max(44, u(44)),
        height: Math.max(44, u(44)),
        borderRadius: 999,
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: primary ? colors.brandDeep : colors.fill,
        opacity: pressed ? 0.8 : 1,
      })}
    >
      <Icon size={u(20)} strokeWidth={2.2} color={primary ? '#fff' : colors.ink} />
      <CountBadge count={badge ?? 0} anchor={{ top: -2, right: -2 }} />
    </Pressable>
  );
}
