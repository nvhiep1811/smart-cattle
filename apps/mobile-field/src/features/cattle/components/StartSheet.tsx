import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { PackagePlus, Wrench } from 'lucide-react-native';
import { View } from 'react-native';
import { Group, GroupRow, Sheet } from '@/components/ui';
import { useDesign } from '@/theme/responsive';
import { WorkPair } from './WorkButtons';

/**
 * The barn's +: the same two things as on a cow's sheet, Việc khác and Thông số; here Thông số asks which cow of the
 * barn first. Below, the barn's two asks to the owner: something broken, and supplies.
 */
export function StartSheet({
  open,
  barnId,
  barnName,
  onClose,
}: {
  open: boolean;
  barnId: string;
  barnName: string;
  onClose: () => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const go = (to: () => void) => {
    onClose();
    to();
  };
  return (
    <Sheet open={open} onClose={onClose} title={barnName}>
      <View style={{ gap: u(16) }}>
        <WorkPair
          onOther={() =>
            go(() =>
              router.push({
                pathname: '/self',
                params: { taskType: 'other', title: tr`Việc khác`, barnName },
              }),
            )
          }
          onReadings={() =>
            go(() => router.push({ pathname: '/readings', params: { barnId, barn: barnName } }))
          }
        />
        <Group>
          <GroupRow
            icon={Wrench}
            title={tr`Báo hỏng chuồng`}
            onPress={() => go(() => router.push('/support/new'))}
          />
          <GroupRow
            icon={PackagePlus}
            title={tr`Xin vật tư`}
            onPress={() =>
              go(() =>
                router.push({
                  pathname: '/ask',
                  params: { type: 'SUPPLY', fromBarnName: barnName },
                }),
              )
            }
          />
        </Group>
      </View>
    </Sheet>
  );
}
