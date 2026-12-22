import { useLingui } from '@lingui/react/macro';
import { ScrollView, Text, View } from 'react-native';
import { ScreenHeader } from '@/components/ui';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';

export function LateReportReceipt({
  id,
  code,
  photos,
}: {
  id: string;
  code: string;
  photos: number;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <ScreenHeader title={t`Chờ đối chiếu`} subtitle={code} back />
      <ScrollView contentContainerStyle={{ padding: u(20), gap: u(16) }}>
        <Text
          accessibilityRole="header"
          accessibilityLiveRegion="polite"
          style={{ fontSize: u(19), color: colors.ink, fontWeight: '700' }}
        >
          {t`Bò đã bán. Báo cáo đã được lưu riêng để chủ trại đối chiếu.`}
        </Text>
        <Text style={{ color: colors.ink, fontSize: u(16) }}>
          {t`Không cập nhật sổ bệnh, cân nặng, công việc hay giao dịch bán.`}
        </Text>
        {photos > 0 && (
          <Text style={{ color: colors.ink, fontSize: u(16) }}>{t`Đã gửi kèm ${photos} ảnh.`}</Text>
        )}
        <Text
          selectable
          style={{ color: colors.inkMuted, fontSize: u(15) }}
        >{t`Mã phiếu: ${id}`}</Text>
      </ScrollView>
    </View>
  );
}
