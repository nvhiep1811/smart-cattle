import { useCallback, useMemo } from 'react';
import { Alert, Platform } from 'react-native';
import { useProfile, useSession } from '@/hooks/useAuth';
import { useI18n } from '@/i18n';
import { useLaunchTransition } from '@/providers';
import { outbox } from '@/sync';
import { calculateInitials } from '../utils/profileHelpers';

export function useProfileActions() {
  const { signOut } = useSession();
  const profile = useProfile();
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
        ? `Hiện còn ${pendingCount} mục chưa gửi lên hệ thống. Nếu đăng xuất ngay, dữ liệu vẫn được giữ trên máy và sẽ tự gửi khi bạn đăng nhập lại.`
        : 'Bạn có chắc chắn muốn đăng xuất khỏi ứng dụng?';

    // react-native-web's Alert.alert shows nothing and never calls back, so on the web build the browser asks.
    if (Platform.OS === 'web') {
      if (window.confirm(message)) void signOut();
      return;
    }
    Alert.alert('Đăng xuất', message, [
      { text: 'Hủy', style: 'cancel' },
      {
        text: 'Đăng xuất',
        style: 'destructive',
        onPress: async () => {
          await signOut();
        },
      },
    ]);
  }, [profile.farmId, signOut]);

  const initials = useMemo(
    () => calculateInitials(profile.displayName || profile.username),
    [profile.displayName, profile.username],
  );

  return {
    profile,
    initials,
    locale,
    toggleLocale,
    handleSignOut,
  };
}
