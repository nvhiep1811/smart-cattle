import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef } from 'react';
import {
  Pressable,
  RefreshControl,
  ScrollView,
  type ScrollViewInstance,
  Text,
  View,
} from 'react-native';
import { LogOut } from 'lucide-react-native';
import { colors, useDesign } from '@/constants';
import { useSafeRefresh } from '@/hooks';
import { subscribeTabScrollToTop } from '@/utils/tabScrollToTop';
import { useProfileActions } from '../hooks/useProfileActions';
import { ProfileHeaderCard } from '../components/ProfileHeaderCard';
import { ProfileShiftSummary } from '../components/ProfileShiftSummary';
import { ProfileSettingsMenu } from '../components/ProfileSettingsMenu';
import { ProfilePoints } from '../components/ProfilePoints';

export function ProfileScreen() {
  const { u, contentMaxWidth } = useDesign();
  const { profile, initials, locale, toggleLocale, handleSignOut } = useProfileActions();
  const queryClient = useQueryClient();
  const scrollRef = useRef<ScrollViewInstance>(null);

  const farmId = profile?.farmId;
  const refreshProfile = useCallback(async () => {
    if (!farmId) return;
    await queryClient.refetchQueries({
      queryKey: ['worker-points', farmId],
      type: 'active',
    });
  }, [farmId, queryClient]);
  const { refreshing, refresh } = useSafeRefresh(refreshProfile, {
    label: 'Profile points refresh',
  });

  useEffect(
    () =>
      subscribeTabScrollToTop('me', () => {
        scrollRef.current?.scrollTo({ y: 0, animated: true });
      }),
    [],
  );

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <ScrollView
        ref={scrollRef}
        directionalLockEnabled
        contentContainerStyle={{
          padding: u(16),
          paddingTop: u(14),
          paddingBottom: u(24),
          gap: u(16),
          maxWidth: contentMaxWidth,
          width: '100%',
          alignSelf: 'center',
        }}
        showsVerticalScrollIndicator={false}
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} />}
      >
        {/* 1. Worker Identity Card */}
        <ProfileHeaderCard profile={profile} initials={initials} />

        {/* My points this month, from the owner's decisions on my work. */}
        <ProfilePoints />

        {/* 2. Shift & Attendance Summary */}
        <ProfileShiftSummary />

        {/* 3. Settings Menu */}
        <ProfileSettingsMenu locale={locale} onToggleLocale={toggleLocale} />

        {/* 4. Sign Out Button */}
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="Đăng xuất khỏi ứng dụng"
          onPress={handleSignOut}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: '#fee2e2',
            borderRadius: u(16),
            paddingVertical: u(14),
            gap: u(8),
            marginTop: u(8),
          }}
        >
          <LogOut size={u(18)} color="#dc2626" />
          <Text style={{ fontSize: u(15), fontWeight: '600', color: '#dc2626' }}>Đăng xuất</Text>
        </Pressable>
      </ScrollView>
    </View>
  );
}
