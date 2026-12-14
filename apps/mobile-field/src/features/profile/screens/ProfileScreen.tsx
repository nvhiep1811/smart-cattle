import { useQueryClient } from '@tanstack/react-query';
import { useLingui } from '@lingui/react/macro';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Pressable,
  RefreshControl,
  ScrollView,
  type ScrollViewInstance,
  Text,
  View,
} from 'react-native';
import { LogOut } from 'lucide-react-native';
import { GuideTarget } from '@/components';
import { colors, iosText, MAX_SCALE, useDesign } from '@/theme';
import { useSafeRefresh } from '@/hooks';
import { subscribeTabScrollToTop } from '@/utils/tabScrollToTop';
import { useProfileActions } from '../hooks/useProfileActions';
import { ProfileHeaderCard } from '../components/ProfileHeaderCard';
import { ProfileSettingsMenu } from '../components/ProfileSettingsMenu';
import { ProfilePoints } from '../components/ProfilePoints';
import { EditDisplayNameSheet } from '../components/EditDisplayNameSheet';

export function ProfileScreen() {
  const { u, contentMaxWidth } = useDesign();
  const { t } = useLingui();
  const { profile, initials, locale, toggleLocale, handleSignOut } = useProfileActions();
  const queryClient = useQueryClient();
  const [editingName, setEditingName] = useState(false);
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
        style={{ flex: 1 }}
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
        <GuideTarget name="me.points">
          <ProfilePoints />
        </GuideTarget>

        <GuideTarget name="me.settings">
          <ProfileSettingsMenu
            locale={locale}
            onToggleLocale={toggleLocale}
            onEditDisplayName={() => setEditingName(true)}
          />
        </GuideTarget>
      </ScrollView>

      <View
        style={{
          backgroundColor: colors.surface,
          borderTopWidth: 1,
          borderTopColor: colors.line,
          paddingHorizontal: u(16),
          paddingVertical: u(10),
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Đăng xuất`}
          onPress={handleSignOut}
          style={{
            alignSelf: 'center',
            width: '100%',
            maxWidth: contentMaxWidth,
            minHeight: 48,
            flexDirection: 'row',
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: colors.dangerSoft,
            borderRadius: u(16),
            padding: u(10),
            gap: u(8),
          }}
        >
          <LogOut size={u(18)} color={colors.danger} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ ...iosText(u, 'headline'), color: colors.danger, flexShrink: 1 }}
          >
            {t`Đăng xuất`}
          </Text>
        </Pressable>
      </View>
      {editingName ? (
        <EditDisplayNameSheet
          userId={profile.userId}
          displayName={profile.displayName}
          onClose={() => setEditingName(false)}
        />
      ) : null}
    </View>
  );
}
