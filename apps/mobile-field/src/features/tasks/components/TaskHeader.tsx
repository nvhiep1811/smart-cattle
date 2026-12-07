import { Bell, CloudUpload, Globe, Moon, Sun } from 'lucide-react-native';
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
  /** Work kept with no signal, waiting to be sent; red when the server refused some. Hidden at 0. */
  pending?: number;
  pendingFailed?: boolean;
  onPending?: () => void;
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
  pending = 0,
  pendingFailed = false,
  onPending,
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
        style={{
          flex: 1,
          minWidth: 0,
          marginRight: u(8),
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(12),
        }}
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
                fontWeight: '600',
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
              flexShrink: 1,
              fontWeight: '500',
              color: colors.ink,
            },
          ]}
        >
          {displayName}
        </Text>
      </Pressable>

      <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8), flexShrink: 0 }}>
        {pending > 0 && onPending && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={`Chờ gửi, ${pending} việc`}
            hitSlop={6}
            onPress={onPending}
            style={{
              width: Math.max(40, u(38)),
              height: Math.max(40, u(38)),
              borderRadius: Math.max(20, u(19)),
              backgroundColor: pendingFailed ? '#fdecec' : '#fff6e5',
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <CloudUpload
              size={u(18)}
              strokeWidth={1.8}
              color={pendingFailed ? colors.danger : colors.warning}
            />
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
                backgroundColor: pendingFailed ? colors.danger : colors.warning,
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ color: '#fff', fontSize: u(10), fontWeight: '600' }}
              >
                {pending > 99 ? '99+' : pending}
              </Text>
            </View>
          </Pressable>
        )}
        {onBell && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={unread > 0 ? `Thông báo, ${unread} chưa đọc` : 'Thông báo'}
            hitSlop={6}
            onPress={onBell}
            style={{
              width: Math.max(40, u(38)),
              height: Math.max(40, u(38)),
              borderRadius: Math.max(20, u(19)),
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
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ color: '#fff', fontSize: u(10), fontWeight: '600' }}
                >
                  {unread > 99 ? '99+' : unread}
                </Text>
              </View>
            )}
          </Pressable>
        )}

        {/* Right: optional theme toggle (only when wired to real theme) + Language switcher */}
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            backgroundColor: '#f1f3f2',
            borderRadius: 999,
            minHeight: 40,
            paddingHorizontal: u(12),
            paddingVertical: u(6),
            gap: u(10),
          }}
        >
          {onToggleTheme ? (
            <>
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
            </>
          ) : null}

          <Pressable
            accessibilityRole="button"
            accessibilityLabel="Chọn ngôn ngữ"
            hitSlop={8}
            onPress={onSwitchLanguage}
            style={{ flexDirection: 'row', alignItems: 'center', gap: u(4) }}
          >
            <Globe size={u(17)} strokeWidth={1.8} color={colors.ink} />
            {/* Two letters in a fixed width, so switching language never moves the bar. */}
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={1}
              style={{
                width: u(20),
                textAlign: 'center',
                fontSize: u(13),
                fontWeight: '600',
                color: colors.ink,
              }}
            >
              {languageCode.slice(0, 2).toUpperCase()}
            </Text>
          </Pressable>
        </View>
      </View>
    </View>
  );
}
