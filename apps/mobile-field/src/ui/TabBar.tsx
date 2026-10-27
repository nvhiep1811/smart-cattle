import { router } from 'expo-router';
import type { BottomTabBarProps } from 'expo-router/js-tabs';
import {
  ClipboardList,
  LifeBuoy,
  PawPrint,
  ScanLine,
  UserRound,
  type LucideIcon,
} from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { useAwaitingCount } from '@/features/support/hooks';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from './motion';

/** Canvas order. "Nhận diện AI" is not a tab: it opens the full-screen camera over everything. */
const ITEMS: { key: string; label: string; icon: LucideIcon; route?: string }[] = [
  { key: 'home', label: 'Việc', icon: ClipboardList, route: 'home' },
  { key: 'herd', label: 'Bò', icon: PawPrint, route: 'herd' },
  { key: 'scan', label: 'Nhận diện AI', icon: ScanLine },
  { key: 'support', label: 'Hỗ trợ', icon: LifeBuoy, route: 'support' },
  { key: 'me', label: 'Tôi', icon: UserRound, route: 'me' },
];

/**
 * The canvas's bottom nav: each item is a 52×30 pill icon (brand-soft when active) over an
 * 11px label, on a white bar with a hairline top border.
 */
export function TabBar({
  state,
  navigation,
  insets,
  emitter,
  navigateToTab,
}: BottomTabBarProps & { navigation?: any }) {
  const { u } = useDesign();
  const current = state.routes[state.index]?.name;
  // Tickets waiting for this member to confirm, as a badge on the Hỗ trợ tab.
  const awaiting = useAwaitingCount();

  return (
    <View
      style={{
        flexDirection: 'row',
        backgroundColor: '#fff',
        borderTopWidth: 1,
        borderTopColor: colors.line,
        paddingTop: u(8),
        paddingBottom: Math.max(insets.bottom, 10),
      }}
    >
      {ITEMS.map(({ key, label, icon: Icon, route }) => {
        const active = route === current;
        const tint = active ? colors.brandInk : colors.inkSoft;
        return (
          <Pressable
            key={key}
            accessibilityRole="tab"
            accessibilityState={{ selected: active }}
            accessibilityLabel={label}
            onPress={() => {
              selectionFeedback();
              if (!route) {
                router.push('/scan');
                return;
              }
              const target = state.routes.find((r) => r.name === route);
              if (!target) return;
              const event = (emitter ?? navigation)?.emit({
                type: 'tabPress',
                target: target.key,
                canPreventDefault: true,
              });
              if (!active && !event?.defaultPrevented) {
                if (navigateToTab) {
                  navigateToTab(target.key);
                } else if (navigation) {
                  navigation.navigate(route);
                }
              }
            }}
            style={{ flex: 1, alignItems: 'center', gap: u(4), minHeight: 48 }}
          >
            <View
              style={{
                width: u(52),
                height: u(30),
                borderRadius: u(15),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: active ? colors.brandSoft : 'transparent',
              }}
            >
              <Icon size={u(20)} strokeWidth={active ? 2.2 : 1.8} color={tint} />
              {key === 'support' && awaiting > 0 ? (
                <View
                  accessibilityLabel={`${awaiting} yêu cầu chờ bạn xác nhận`}
                  style={{
                    position: 'absolute',
                    top: -u(3),
                    right: u(6),
                    minWidth: u(17),
                    height: u(17),
                    paddingHorizontal: u(4),
                    borderRadius: 99,
                    borderWidth: 2,
                    borderColor: '#fff',
                    backgroundColor: colors.brand,
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <Text
                    maxFontSizeMultiplier={1}
                    style={{ color: '#fff', fontSize: u(9.5), fontWeight: '800' }}
                  >
                    {awaiting}
                  </Text>
                </View>
              ) : null}
            </View>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(11), fontWeight: active ? '700' : '500', color: tint }}
            >
              {label}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}
