import { useLingui } from '@lingui/react/macro';
import { CheckCircle2, Clock3, MessageCircle, ScanLine } from 'lucide-react-native';
import { Text, View } from 'react-native';
import { useAiQuota } from '@/hooks/useAiQuota';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import type { AiMeter } from '@/utils/aiQuota';
import { PrimaryButton } from './ui/PrimaryButton';

type Props = {
  meter: AiMeter;
  onDismiss: () => void;
  onRetry?: () => void;
};

export function AiQuotaNotice({ meter, onDismiss, onRetry }: Props) {
  const { t, i18n } = useLingui();
  const { u } = useDesign();
  const { ready, used, reserved, limit, hours, minutes, isFetching, refresh } = useAiQuota(meter);
  const scan = meter === 'VISION';
  const Icon = scan ? ScanLine : MessageCircle;
  const h = Math.floor((minutes ?? 0) / 60);
  const m = (minutes ?? 0) % 60;
  const time = h && m ? t`${h} giờ ${m} phút` : h ? t`${h} giờ` : t`${m} phút`;
  const title = ready
    ? scan
      ? t`Đã có lượt quét da AI`
      : t`Trợ lý AI đã sẵn sàng`
    : scan
      ? t`Đã hết lượt quét da AI`
      : t`Đã hết lượt Trợ lý AI`;
  const hasCount = used != null && limit != null && limit > 0;
  const count = hasCount ? `${i18n.number(used)}/${i18n.number(limit)}` : '';
  const retry = ready && onRetry;
  const StatusIcon = ready ? CheckCircle2 : Clock3;

  return (
    <View
      style={{
        borderRadius: u(22),
        padding: u(16),
        gap: u(14),
        backgroundColor: colors.surface,
        borderWidth: 1,
        borderColor: colors.line,
      }}
    >
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(10) }}>
        <View
          style={{
            backgroundColor: colors.brandSoft,
            borderRadius: u(14),
            padding: u(10),
          }}
        >
          <Icon size={u(22)} color={colors.brandInk} />
        </View>
        <View style={{ flex: 1, gap: u(2) }}>
          <Text
            accessibilityRole="header"
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 18, 23, -0.02), { fontWeight: '700', color: colors.ink }]}
          >
            {title}
          </Text>
          {!!hours && (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 13, 18), { color: colors.inkMuted }]}
            >
              {t`Hạn mức chung · ${hours} giờ`}
            </Text>
          )}
        </View>
      </View>
      {hasCount && !ready && (
        <View style={{ gap: u(7) }}>
          <View
            style={{
              flexDirection: 'row',
              flexWrap: 'wrap',
              justifyContent: 'space-between',
              gap: u(4),
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 14, 19), { color: colors.inkMuted }]}
            >
              {t`Đã sử dụng`}
            </Text>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 14, 19), { color: colors.forest, fontWeight: '600' }]}
            >
              {scan ? t`${count} ảnh` : t`${count} lượt`}
            </Text>
          </View>
          {reserved > 0 && (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 14, 19), { color: colors.inkMuted }]}
            >
              {t`Số lượt đang tạm giữ: ${reserved}`}
            </Text>
          )}
          <View style={{ height: u(6), borderRadius: u(4), backgroundColor: colors.line }}>
            <View
              style={{
                height: '100%',
                borderRadius: u(4),
                backgroundColor: colors.brand,
                width: `${Math.min(100, Math.max(0, (used / limit) * 100))}%`,
              }}
            />
          </View>
        </View>
      )}
      <View
        style={{
          flexDirection: 'row',
          gap: u(8),
          alignItems: 'center',
          padding: u(12),
          backgroundColor: colors.brandSoft,
          borderRadius: u(14),
        }}
      >
        <StatusIcon size={u(18)} color={colors.brandInk} />
        <Text
          accessibilityLiveRegion="polite"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(u, 15, 21),
            { flex: 1, color: colors.forest, fontWeight: '600', fontVariant: ['tabular-nums'] },
          ]}
        >
          {ready
            ? scan
              ? t`Bạn có thể quét lại ảnh.`
              : t`Bạn có thể gửi lại câu hỏi.`
            : minutes
              ? t`Có lượt mới sau ${time}`
              : isFetching
                ? t`Đang kiểm tra hạn mức…`
                : t`Chưa có giờ hồi lượt. Vui lòng thử lại sau.`}
        </Text>
      </View>
      {!ready && !minutes && !isFetching && (
        <Text
          accessibilityRole="button"
          onPress={refresh}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            type(u, 15, 20),
            { minHeight: 48, paddingVertical: 14, textAlign: 'center', color: colors.brandInk },
          ]}
        >
          {t`Kiểm tra lại`}
        </Text>
      )}
      <PrimaryButton
        label={retry ? t`Quét lại ảnh` : !scan ? t`Đưa về ô soạn` : t`Đã hiểu`}
        onPress={retry || onDismiss}
        style={{
          minHeight: Math.max(48, u(48)),
          backgroundColor: colors.forest,
          borderRadius: u(14),
        }}
      />
    </View>
  );
}
