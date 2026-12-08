import { useCallback, useMemo } from 'react';
import { useLingui } from '@lingui/react/macro';
import { Alert, Platform } from 'react-native';
import { useAccountDisplayName } from '@/features/auth';
import { useProfile, useSession } from '@/hooks/useAuth';
import { useI18n } from '@/i18n';
import { useLaunchTransition } from '@/providers';
import { outbox } from '@/sync';
import { calculateInitials } from '../utils/profileHelpers';

export function useProfileActions() {
  const { t } = useLingui();
  const { signOut } = useSession();
  const profile = useProfile();
  const displayName = useAccountDisplayName(profile) ?? profile.username;
  const { locale, toggleLocale: rawToggleLocale } = useI18n();
  const { runTransition } = useLaunchTransition();

  const toggleLocale = useCallback(() => {
    void runTransition(
      async () => {
        rawToggleLocale();
      },
      { minVisibleMs: 320, maxHoldMs: 500 },
    );
  }, [rawToggleLocale, runTransition]);

  const handleSignOut = useCallback(() => {
    const pendingCount = outbox.items(profile.farmId).length;
    const message =
      pendingCount > 0
        ? t`Hiện còn ${pendingCount} mục chưa gửi lên hệ thống. Nếu đăng xuất ngay, dữ liệu vẫn được giữ trên máy và sẽ tự gửi khi bạn đăng nhập lại.`
        : t`Bạn có chắc chắn muốn đăng xuất khỏi ứng dụng?`;

    // react-native-web's Alert.alert shows nothing and never calls back, so on the web build the browser asks.
    if (Platform.OS === 'web') {
      if (window.confirm(message)) void signOut();
      return;
    }
    Alert.alert(t`Đăng xuất`, message, [
      { text: t`Hủy`, style: 'cancel' },
      {
        text: t`Đăng xuất`,
        style: 'destructive',
        onPress: async () => {
          await signOut();
        },
      },
    ]);
  }, [profile.farmId, signOut, t]);

  const initials = useMemo(
    () => calculateInitials(displayName),
    [displayName],
  );

  return {
    profile: { ...profile, displayName },
    initials,
    locale,
    toggleLocale,
    handleSignOut,
  };
}
