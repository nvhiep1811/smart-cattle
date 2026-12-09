import { useLingui } from '@lingui/react/macro';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useRef, useState } from 'react';
import {
  ActivityIndicator,
  Linking,
  Pressable,
  ScrollView,
  Switch,
  Text,
  View,
} from 'react-native';
import { getNoticePreferences, saveNoticePreferences } from '@/api/notifications.api';
import { ScreenHeader } from '@/components/ui';
import { InlineRetryButton } from '@/components/ui/InlineRetryButton';
import { useDevicePushPermission } from '@/features/notifications';
import { useProfile } from '@/hooks/useAuth';
import { colors, MAX_SCALE, useDesign } from '@/theme';
import { withPushChoice } from '../utils/notificationPreferences';

export function NotificationPreferencesScreen() {
  const { t } = useLingui();
  const { u, contentMaxWidth } = useDesign();
  const { farmId, userId } = useProfile();
  const client = useQueryClient();
  const key = ['notice-preferences', farmId, userId] as const;
  const reading = useQuery({ queryKey: key, queryFn: () => getNoticePreferences(farmId) });
  const savingRef = useRef(false);
  const devicePush = useDevicePushPermission();
  const [checkingPermission, setCheckingPermission] = useState(false);
  const [permissionError, setPermissionError] = useState(false);
  const saving = useMutation({
    retry: false,
    networkMode: 'always',
    mutationFn: async (enabled: boolean) => {
      // The existing PUT replaces the whole resource. Read the latest server choices before changing one channel.
      const current = await getNoticePreferences(farmId);
      const next = withPushChoice(current, enabled);
      return next === current ? current : saveNoticePreferences(farmId, next);
    },
    onSuccess: (value) => client.setQueryData(key, value),
  });

  const requestDevicePermission = async () => {
    setCheckingPermission(true);
    setPermissionError(false);
    try {
      if (devicePush.permission?.canAskAgain === false) await Linking.openSettings();
      else await devicePush.request();
    } catch {
      setPermissionError(true);
    } finally {
      setCheckingPermission(false);
    }
  };

  const toggle = async (enabled: boolean) => {
    if (savingRef.current || !reading.isSuccess || reading.fetchStatus !== 'idle') return;
    savingRef.current = true;
    try {
      await saving.mutateAsync(enabled);
      if (
        enabled &&
        devicePush.supported &&
        !devicePush.permission?.granted &&
        devicePush.permission?.canAskAgain !== false
      ) {
        await requestDevicePermission();
      }
    } catch {
      // Re-read in case the server committed the change but its response did not reach the app.
      void reading.refetch();
    } finally {
      savingRef.current = false;
    }
  };

  const ready = reading.isSuccess && reading.fetchStatus === 'idle';
  const readUnavailable = reading.isError || reading.fetchStatus === 'paused';
  const label = t`Thông báo đẩy`;
  const pushEnabled = reading.data?.channels.includes('PUSH') === true;

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <ScreenHeader
        compact
        title={t`Tùy chọn thông báo`}
        back={() => (router.canGoBack() ? router.back() : router.replace('/me'))}
      />
      <ScrollView
        contentContainerStyle={{
          width: '100%',
          maxWidth: contentMaxWidth,
          alignSelf: 'center',
          padding: u(16),
          gap: u(12),
        }}
      >
        <View style={{ backgroundColor: colors.field, padding: u(16), borderRadius: u(16) }}>
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(12), minHeight: 24 }}>
            <View style={{ flex: 1, gap: u(4) }}>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(16), fontWeight: '600', color: colors.ink }}
              >
                {label}
              </Text>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(14), color: colors.inkMuted }}
              >
                {t`Áp dụng cho tài khoản của bạn tại trại này. Điện thoại vẫn cần cấp quyền thông báo.`}
              </Text>
            </View>
            {reading.data && (!reading.isError || saving.isPending) ? (
              <Switch
                accessibilityLabel={label}
                accessibilityRole="switch"
                disabled={!ready || saving.isPending || checkingPermission}
                trackColor={{ true: colors.brand, false: colors.lineStrong }}
                value={pushEnabled}
                onValueChange={(enabled) => void toggle(enabled)}
              />
            ) : reading.fetchStatus === 'fetching' ? (
              <ActivityIndicator color={colors.brand} />
            ) : null}
          </View>
          {readUnavailable ? (
            <View style={{ marginTop: u(12) }}>
              <Text
                accessibilityLiveRegion="polite"
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(14), color: colors.ink }}
              >
                {t`Chưa tải được tùy chọn. Hãy kiểm tra kết nối mạng.`}
              </Text>
              <InlineRetryButton
                align="start"
                loading={reading.fetchStatus === 'fetching'}
                onPress={() => void reading.refetch()}
              />
            </View>
          ) : null}
        </View>
        {pushEnabled &&
        devicePush.supported &&
        devicePush.permission &&
        !devicePush.permission.granted ? (
          <View style={{ gap: u(4) }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ color: colors.inkMuted, fontSize: u(14) }}
            >
              {t`Đã bật tại trại này, nhưng điện thoại này chưa cấp quyền thông báo.`}
            </Text>
            <Pressable
              accessibilityRole="button"
              disabled={checkingPermission}
              onPress={() => void requestDevicePermission()}
              style={{ alignSelf: 'flex-start', minHeight: 48, justifyContent: 'center' }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ color: colors.brandInk, fontWeight: '600' }}
              >
                {devicePush.permission.canAskAgain
                  ? t`Cấp quyền trên điện thoại này`
                  : t`Mở cài đặt điện thoại`}
              </Text>
            </Pressable>
          </View>
        ) : null}
        {permissionError ? (
          <Text accessibilityLiveRegion="polite" style={{ color: colors.danger }}>
            {t`Chưa kiểm tra được quyền thông báo của điện thoại. Vui lòng thử lại.`}
          </Text>
        ) : null}
        <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(14), color: colors.inkMuted }}>
          {t`Tắt thông báo đẩy không làm thay đổi thông báo trong ứng dụng, như thông báo giao việc.`}
        </Text>
        {saving.isPending ? (
          <Text accessibilityLiveRegion="polite" style={{ color: colors.inkMuted }}>
            {t`Đang lưu tùy chọn…`}
          </Text>
        ) : null}
        {saving.isError ? (
          <Text accessibilityLiveRegion="polite" style={{ color: colors.danger }}>
            {t`Chưa xác nhận được thay đổi. Hãy kiểm tra lựa chọn và thử lại.`}
          </Text>
        ) : null}
      </ScrollView>
    </View>
  );
}
