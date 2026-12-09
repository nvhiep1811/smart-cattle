import { useLingui } from '@lingui/react/macro';
import { RefreshCw } from 'lucide-react-native';
import { useRef } from 'react';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import { colors, iosText, MAX_SCALE, useDesign } from '@/theme';
import { tapFeedback } from '@/utils/motion';

export function WorkDataNotice({
  status,
  onRetry,
}: {
  status: 'loading' | 'offline' | 'error';
  onRetry: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const lastTapRef = useRef(0);
  const retryLabel = t`Thử lại`;
  const message =
    status === 'loading'
      ? t`Đang tải…`
      : status === 'offline'
        ? t`Chưa có dữ liệu trên máy. Kết nối mạng để tải công việc.`
        : t`Chưa tải được dữ liệu công việc.`;

  return (
    <View style={{ alignItems: 'center', gap: u(status === 'error' ? 4 : 12), padding: u(24) }}>
      {status === 'loading' ? <ActivityIndicator color={colors.brand} /> : null}
      <Text
        accessibilityLiveRegion="polite"
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ textAlign: 'center', fontSize: u(15), color: colors.inkMuted }}
      >
        {message}
      </Text>
      {status === 'error' ? (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={retryLabel}
          cssInterop={false}
          onPress={() => {
            const now = Date.now();
            if (now - lastTapRef.current < 350) return;
            lastTapRef.current = now;
            tapFeedback();
            onRetry();
          }}
          style={({ pressed }) => ({
            minWidth: 48,
            minHeight: 48,
            maxWidth: '100%',
            paddingHorizontal: u(12),
            paddingVertical: u(6),
            borderRadius: u(12),
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            gap: u(6),
            backgroundColor: pressed ? colors.brandSoft : 'transparent',
          })}
        >
          <RefreshCw accessible={false} size={u(16)} color={colors.brandInk} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'subheadline', '600'), { flexShrink: 1, color: colors.brandInk }]}
          >
            {retryLabel}
          </Text>
        </Pressable>
      ) : null}
    </View>
  );
}
