import { Check } from 'lucide-react-native';
import { ScrollView } from 'react-native';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';
import { Group, GroupRow } from './Grouped';
import { Sheet } from './Sheet';

export type PickerOption = { key: string; title: string; sub?: string; disabled?: boolean };

type Props = {
  open: boolean;
  title: string;
  options: PickerOption[];
  selected: string | null;
  onPick: (key: string) => void;
  onClose: () => void;
};

/** A bottom sheet listing one choice per row (barn, shed…), the chosen one ticked; picking closes it. */
export function PickerSheet({ open, title, options, selected, onPick, onClose }: Props) {
  const { u, height } = useDesign();
  return (
    <Sheet open={open} onClose={onClose} title={title}>
      <ScrollView
        style={{ maxHeight: Math.min(u(460), Math.round(height * 0.58)) }}
        nestedScrollEnabled
        keyboardShouldPersistTaps="handled"
      >
        <Group>
          {options.map((o) => (
            <GroupRow
              key={o.key}
              title={o.title}
              sub={o.sub}
              chevron={false}
              onPress={
                o.disabled
                  ? undefined
                  : () => {
                      onPick(o.key);
                      onClose();
                    }
              }
              right={
                o.key === selected ? (
                  <Check size={u(20)} strokeWidth={2.6} color={colors.brand} />
                ) : undefined
              }
            />
          ))}
        </Group>
      </ScrollView>
    </Sheet>
  );
}
