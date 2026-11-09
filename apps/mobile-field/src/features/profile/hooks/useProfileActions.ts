import { useCallback, useMemo } from 'react';
import { Alert } from 'react-native';
import { useProfile, useSession } from '@/hooks/useAuth';
import { useI18n } from '@/i18n';
import { calculateInitials } from '../utils/profileHelpers';

export function useProfileActions() {
  const { signOut } = useSession();
  const profile = useProfile();
  const { locale, toggleLocale } = useI18n();

  const handleSignOut = useCallback(() => {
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

