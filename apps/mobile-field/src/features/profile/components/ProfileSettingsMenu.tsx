import { memo } from 'react';
import { Pressable, Text, View } from 'react-native';
import { router } from 'expo-router';
import { ChevronRight, Globe, KeyRound, Smartphone } from 'lucide-react-native';
import { colors, useDesign } from '@/constants';

interface ProfileSettingsMenuProps {
  locale: string;
  onToggleLocale: () => void;
}

export const ProfileSettingsMenu = memo(function ProfileSettingsMenu({
  locale,
  onToggleLocale,
}: ProfileSettingsMenuProps) {
  const { u } = useDesign();

  return (
    <View
      style={{
        backgroundColor: '#ffffff',
        borderRadius: u(20),
        borderWidth: 1,
        borderColor: '#eef0ee',
        overflow: 'hidden',
      }}
    >
      {/* Switch language */}
      <Pressable
        accessibilityRole="button"
        onPress={onToggleLocale}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          paddingVertical: u(14),
          paddingHorizontal: u(16),
          borderBottomWidth: 1,
          borderBottomColor: '#f1f3f1',
          gap: u(12),
        }}
      >
        <Globe size={u(20)} color={colors.brand} />
        <Text style={{ flex: 1, fontSize: u(15), fontWeight: '600', color: '#111412' }}>
          Ngôn ngữ hiển thị
        </Text>
        <Text style={{ fontSize: u(13), color: '#6b716d', fontWeight: '600' }}>
          {locale === 'vi' ? 'Tiếng Việt' : 'English'}
        </Text>
        <ChevronRight size={u(18)} color="#9ca3af" />
      </Pressable>

      {/* Change password */}
      <Pressable
        accessibilityRole="button"
        onPress={() => router.push('/set-password')}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          paddingVertical: u(14),
          paddingHorizontal: u(16),
          borderBottomWidth: 1,
          borderBottomColor: '#f1f3f1',
          gap: u(12),
        }}
      >
        <KeyRound size={u(20)} color={colors.brand} />
        <Text style={{ flex: 1, fontSize: u(15), fontWeight: '600', color: '#111412' }}>
          Đổi mật khẩu
        </Text>
        <ChevronRight size={u(18)} color="#9ca3af" />
      </Pressable>

      {/* Device console / Dev */}
      <Pressable
        accessibilityRole="button"
        onPress={() => router.push('/dev')}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          paddingVertical: u(14),
          paddingHorizontal: u(16),
          gap: u(12),
        }}
      >
        <Smartphone size={u(20)} color={colors.brand} />
        <Text style={{ flex: 1, fontSize: u(15), fontWeight: '600', color: '#111412' }}>
          Thông tin thiết bị & Logs
        </Text>
        <ChevronRight size={u(18)} color="#9ca3af" />
      </Pressable>
    </View>
  );
});

