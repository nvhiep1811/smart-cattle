import { useLingui } from '@lingui/react/macro';
import { Pressable, Text, View } from 'react-native';
import { colors, MAX_SCALE, useDesign } from '@/theme';
import type { monthPointsView } from '../utils/pointsView';

export function PointsLoadNotice({
  status,
  retry,
}: {
  status: Exclude<ReturnType<typeof monthPointsView>['status'], 'ready'>;
  retry: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const message =
    status === 'loading'
      ? t`Đang tải điểm…`
      : status === 'offline'
        ? t`Kết nối mạng để xem điểm.`
        : status === 'cached'
          ? t`Đang hiển thị điểm đã tải trước đó.`
          : t`Chưa tải được điểm.`;

  return (
    <View>
      <Text
        accessibilityLiveRegion="polite"
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ color: colors.inkMuted, fontSize: u(14) }}
      >
        {message}
      </Text>
      {status === 'unavailable' || status === 'offline' ? (
        <Pressable
          accessibilityRole="button"
          onPress={retry}
          style={{ alignSelf: 'flex-start', justifyContent: 'center', minHeight: 48 }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(14), fontWeight: '600', color: colors.brandInk }}
          >
            {t`Tải lại điểm`}
          </Text>
        </Pressable>
      ) : null}
    </View>
  );
}
