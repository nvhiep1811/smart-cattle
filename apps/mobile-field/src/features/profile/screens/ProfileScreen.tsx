import { StatusBar } from 'expo-status-bar';
import { Pressable, ScrollView, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { LogOut } from 'lucide-react-native';
import { MAX_SCALE, colors, useDesign } from '@/constants';
import { useProfileActions } from '../hooks/useProfileActions';
import { ProfileHeaderCard } from '../components/ProfileHeaderCard';
import { ProfileShiftSummary } from '../components/ProfileShiftSummary';
import { ProfileSettingsMenu } from '../components/ProfileSettingsMenu';

export function ProfileScreen() {
  const insets = useSafeAreaInsets();
  const { u } = useDesign();
  const { profile, initials, locale, toggleLocale, handleSignOut } = useProfileActions();

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />

      {/* Top Header */}
      <View
        style={{
          paddingTop: insets.top + u(10),
          paddingBottom: u(14),
          paddingHorizontal: u(16),
          borderBottomWidth: 1,
          borderBottomColor: '#f1f3f1',
          backgroundColor: '#ffffff',
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(22),
            fontWeight: '800',
            color: '#111412',
            letterSpacing: -0.4,
          }}
        >
          Cá nhân
        </Text>
      </View>

      <ScrollView
        contentContainerStyle={{
          padding: u(16),
          paddingBottom: insets.bottom + u(80),
          gap: u(16),
        }}
        showsVerticalScrollIndicator={false}
      >
        {/* 1. Worker Identity Card */}
        <ProfileHeaderCard profile={profile} initials={initials} />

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
          <Text style={{ fontSize: u(15), fontWeight: '700', color: '#dc2626' }}>
            Đăng xuất
          </Text>
        </Pressable>
      </ScrollView>
    </View>
  );
}
