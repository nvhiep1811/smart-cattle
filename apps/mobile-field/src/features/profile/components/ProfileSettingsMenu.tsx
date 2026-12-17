import { memo } from 'react';
import { LOCALE_NAMES, type SupportedLocale } from '@smartcattle/i18n';
import { useLingui } from '@lingui/react/macro';
import { Pressable, Text, View } from 'react-native';
import { router } from 'expo-router';
import { Bell, ChevronRight, Globe, KeyRound, UserPen } from 'lucide-react-native';
import { colors, MAX_SCALE, useDesign } from '@/theme';

interface ProfileSettingsMenuProps {
  locale: SupportedLocale;
  onToggleLocale: () => void;
  onEditDisplayName: () => void;
}

export const ProfileSettingsMenu = memo(function ProfileSettingsMenu({
  locale,
  onToggleLocale,
  onEditDisplayName,
}: ProfileSettingsMenuProps) {
  const { u } = useDesign();
  const { t } = useLingui();
  const languageLabel = LOCALE_NAMES[locale];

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
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Đổi tên hiển thị`}
        onPress={onEditDisplayName}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          minHeight: 48,
          paddingVertical: u(14),
          paddingHorizontal: u(16),
          borderBottomWidth: 1,
          borderBottomColor: colors.line,
          gap: u(12),
        }}
      >
        <UserPen size={u(20)} color={colors.brand} />
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ flex: 1, fontSize: u(15), color: colors.ink }}
        >
          {t`Đổi tên hiển thị`}
        </Text>
        <ChevronRight size={u(18)} color={colors.faint} />
      </Pressable>

      {/* Switch language */}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Ngôn ngữ hiển thị`}
        accessibilityValue={{ text: languageLabel }}
        onPress={onToggleLocale}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          minHeight: 48,
          paddingVertical: u(14),
          paddingHorizontal: u(16),
          borderBottomWidth: 1,
          borderBottomColor: '#f1f3f1',
          gap: u(12),
        }}
      >
        <Globe size={u(20)} color={colors.brand} />
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ flex: 1, fontSize: u(15), color: colors.ink }}
        >
          {t`Ngôn ngữ hiển thị`}
        </Text>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ flexShrink: 1, fontSize: u(13), color: colors.inkMuted }}
        >
          {languageLabel}
        </Text>
        <ChevronRight size={u(18)} color="#9ca3af" />
      </Pressable>

      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Tùy chọn thông báo`}
        onPress={() => router.push('/notification-preferences')}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          minHeight: 48,
          paddingVertical: u(14),
          paddingHorizontal: u(16),
          borderBottomWidth: 1,
          borderBottomColor: colors.line,
          gap: u(12),
        }}
      >
        <Bell size={u(20)} color={colors.brand} />
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ flex: 1, fontSize: u(15), color: colors.ink }}
        >
          {t`Tùy chọn thông báo`}
        </Text>
        <ChevronRight size={u(18)} color={colors.faint} />
      </Pressable>

      {/* Change password */}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Đổi mật khẩu`}
        onPress={() => router.push('/change-password')}
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          minHeight: 48,
          paddingVertical: u(14),
          paddingHorizontal: u(16),
          gap: u(12),
        }}
      >
        <KeyRound size={u(20)} color={colors.brand} />
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ flex: 1, fontSize: u(15), color: colors.ink }}
        >
          {t`Đổi mật khẩu`}
        </Text>
        <ChevronRight size={u(18)} color="#9ca3af" />
      </Pressable>
    </View>
  );
});
