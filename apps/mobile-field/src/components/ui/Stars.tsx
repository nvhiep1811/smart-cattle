import { useLingui } from '@lingui/react/macro';
import { Star } from 'lucide-react-native';
import { Pressable, View } from 'react-native';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

type Props = {
  value: number;
  /** Omit for a read-only row (history). */
  onChange?: (n: number) => void;
  size?: number;
  labels?: string[];
};

/** Five stars in ink (the field app has no gold): filled up to `value`. */
export function Stars({ value, onChange, size = 12, labels }: Props) {
  const { t } = useLingui();
  const { u } = useDesign();
  return (
    <View
      accessibilityRole={onChange ? 'radiogroup' : 'image'}
      accessibilityLabel={t`${value} trên 5 sao`}
      style={{ flexDirection: 'row', gap: onChange ? u(10) : 1 }}
    >
      {[1, 2, 3, 4, 5].map((n) => {
        const on = n <= value;
        const icon = (
          <Star
            size={u(size)}
            strokeWidth={1.8}
            color={on ? colors.ink : colors.lineStrong}
            fill={on ? colors.ink : 'transparent'}
          />
        );
        if (!onChange) return <View key={n}>{icon}</View>;
        return (
          <Pressable
            key={n}
            accessibilityRole="radio"
            accessibilityState={{ selected: n === value }}
            accessibilityLabel={[t`${n} trên 5 sao`, labels?.[n]].filter(Boolean).join(', ')}
            onPress={() => {
              selectionFeedback();
              onChange(n);
            }}
            hitSlop={6}
            style={{ minWidth: 44, minHeight: 44, alignItems: 'center', justifyContent: 'center' }}
          >
            {icon}
          </Pressable>
        );
      })}
    </View>
  );
}
