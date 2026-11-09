import { Bell, Globe, Moon, Sun } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';

interface TaskHeaderProps {
  displayName: string;
  initials?: string;
  avatarTone?: string;
  isOnline?: boolean;
  isDark?: boolean;
  languageCode?: string;
  onPressProfile?: () => void;
  onToggleTheme?: () => void;
  onSwitchLanguage?: () => void;
  /** The bell: unread notices on its badge; hidden without a handler. */
  unread?: number;
  onBell?: () => void;
}

export function TaskHeader({
  displayName,
  initials = 'LM',
  avatarTone = '#0f766e',
  isOnline = true,
  isDark = false,
  languageCode = 'VI',
  onPressProfile,
  onToggleTheme,
  onSwitchLanguage,
  unread = 0,
  onBell,
}: TaskHeaderProps) {
  const { u } = useDesign();
  const avatarSize = u(40);

  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        paddingVertical: u(4),
        paddingHorizontal: u(2),
      }}
    >
      {/* Left: User Avatar + Online Dot + Full Name */}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={`Hồ sơ của ${displayName}`}
        disabled={!onPressProfile}
        onPress={onPressProfile}
        style={{ flexDirection: 'row', alignItems: 'center', gap: u(12) }}
      >
        <View style={{ position: 'relative' }}>
          <View
            style={{
              width: avatarSize,
              height: avatarSize,
              borderRadius: avatarSize / 2,
              backgroundColor: '#e6ece9',
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(15),
                fontWeight: '700',
                color: colors.ink,
              }}
            >
              {initials}
            </Text>
          </View>

          {isOnline && (
            <View
              style={{
                position: 'absolute',
                bottom: 0,
                right: 0,
                width: u(10),
                height: u(10),
                borderRadius: u(5),
                backgroundColor: colors.brand,
                borderWidth: 1.5,
                borderColor: '#ffffff',
              }}
            />
          )}
        </View>

        <Text
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          numberOfLines={1}
          style={[
            type(u, 17, 22),
            {
              fontWeight: '700',
              color: colors.ink,
            },
          ]}
        >
          {displayName}
        </Text>
      </Pressable>

      <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
      {onBell && (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={unread > 0 ? `Thông báo, ${unread} chưa đọc` : 'Thông báo'}
          hitSlop={4}
          onPress={onBell}
          style={{
            width: u(36),
            height: u(36),
            borderRadius: u(18),
            backgroundColor: '#f1f3f2',
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <Bell size={u(18)} strokeWidth={1.8} color={colors.ink} />
          {unread > 0 && (
            <View
              style={{
                position: 'absolute',
                top: -u(3),
                right: -u(3),
                minWidth: u(18),
                height: u(18),
                paddingHorizontal: u(4),
                borderRadius: 999,
                borderWidth: 2,
                borderColor: '#ffffff',
                backgroundColor: colors.danger,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Text maxFontSizeMultiplier={MAX_SCALE} style={{ color: '#fff', fontSize: u(10), fontWeight: '700' }}>
                {unread > 99 ? '99+' : unread}
              </Text>
            </View>
          )}
        </Pressable>
      )}

      {/* Right: Dark/Light Mode + Divider + Language (VI) */}
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          backgroundColor: '#f1f3f2',
          borderRadius: 999,
          paddingHorizontal: u(12),
          paddingVertical: u(6),
          gap: u(10),
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="Chuyển chế độ giao diện"
          hitSlop={8}
          onPress={onToggleTheme}
          style={{ alignItems: 'center', justifyContent: 'center' }}
        >
          {isDark ? (
            <Sun size={u(18)} strokeWidth={1.8} color="#eab308" />
          ) : (
            <Moon size={u(18)} strokeWidth={1.8} color={colors.ink} />
          )}
        </Pressable>

        <View
          style={{
            width: 1,
            height: u(14),
            backgroundColor: colors.lineStrong,
          }}
        />

        <Pressable
          accessibilityRole="button"
          accessibilityLabel="Chọn ngôn ngữ"
          hitSlop={8}
          onPress={onSwitchLanguage}
          style={{ flexDirection: 'row', alignItems: 'center', gap: u(4) }}
        >
          <Globe size={u(17)} strokeWidth={1.8} color={colors.ink} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(13),
              fontWeight: '700',
              color: colors.ink,
            }}
          >
            {languageCode.toUpperCase()}
          </Text>
        </Pressable>
      </View>
      </View>
    </View>
  );
}
