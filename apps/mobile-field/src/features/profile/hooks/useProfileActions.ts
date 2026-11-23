import { useCallback, useMemo } from 'react';
import { Alert, Platform } from 'react-native';
import { useProfile, useSession } from '@/hooks/useAuth';
import { useI18n } from '@/i18n';
import { calculateInitials } from '../utils/profileHelpers';

export function useProfileActions() {
  const { signOut } = useSession();
  const profile = useProfile();
  const { locale, toggleLocale } = useI18n();

  const handleSignOut = useCallback(() => {
    // react-native-web's Alert.alert shows nothing and never calls back, so on the web build the browser asks.
    if (Platform.OS === 'web') {
      if (window.confirm('Bạn có chắc chắn muốn đăng xuất khỏi ứng dụng?')) void signOut();
      return;
    }
    Alert.alert('Đăng xuất', 'Bạn có chắc chắn muốn đăng xuất khỏi ứng dụng?', [
      { text: 'Hủy', style: 'cancel' },
      {
        text: 'Đăng xuất',
        style: 'destructive',
        onPress: async () => {
          await signOut();
        },
      },
    ]);
  }, [signOut]);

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
