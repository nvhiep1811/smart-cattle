import { router } from 'expo-router';
import type { BottomTabBarProps } from 'expo-router/js-tabs';
import { Camera, LifeBuoy, ListCheck, Tag, User, type LucideIcon } from 'lucide-react-native';
import type { MessageDescriptor } from '@lingui/core';
import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { Pressable, Text, View } from 'react-native';
import { colors, MAX_SCALE, useDesign } from '@/constants';
import { selectionFeedback } from '@/utils/motion';
import { emitTabScrollToTop } from '@/utils/tabScrollToTop';

export interface TabBarProps extends BottomTabBarProps {
  supportBadgeCount?: number;
}

interface TabItemConfig {
  key: 'home' | 'herd' | 'scan' | 'support' | 'me';
  label: MessageDescriptor;
  icon: LucideIcon;
  route?: string;
}

/**
 * Exact tab order and icons matching the reference design (SupportList.dc.html & screenshot):
 * 1. Việc -> ListCheck (3 lines + checkmark)
 * 2. Bò -> Tag (cattle ear tag with hole)
 * 3. Nhận diện AI -> camera shortcut, not a navigation destination
 * 4. Hỗ trợ -> LifeBuoy (support ring with badge 1)
 * 5. Tôi -> User (worker profile)
 */
const ITEMS: TabItemConfig[] = [
  { key: 'home', label: msg`Việc`, icon: ListCheck, route: 'home' },
  { key: 'herd', label: msg`Bò`, icon: Tag, route: 'herd' },
  { key: 'scan', label: msg`Nhận diện AI`, icon: Camera },
  { key: 'support', label: msg`Hỗ trợ`, icon: LifeBuoy, route: 'support' },
  { key: 'me', label: msg`Tôi`, icon: User, route: 'me' },
];

/**
 * Bottom Navigation Bar:
 * Selected destination uses the brand tint and stronger icon and label weights.
 * Badge: 18x18 green circle (#00875a) with white text '1'.
 */
export function TabBar({
  state,
  emitter,
  navigateToTab,
  insets,
  supportBadgeCount = 0,
}: TabBarProps) {
  const { u } = useDesign();
  const current = state.routes[state.index]?.name;
  // A screen inside a tab (Việc's month calendar) keeps that tab lit.
  const litFor: Record<string, string> = {
    month: 'home',
    history: 'home',
    'task/[id]': 'home',
    'run/[id]': 'home',
    'intake/[id]': 'home',
    bell: 'home',
    ask: 'home',
    // Work a worker starts themselves is opened from a cow or a barn, so it stays under Bò.
    act: 'herd',
    self: 'herd',
    'cow/[id]': 'herd',
    'report/[id]': 'herd',
    'readings/[id]': 'herd',
    'readings/index': 'herd',
    'support/[id]': 'support',
    'support/history': 'support',
    'support/new': 'support',
    'change-password': 'me',
    'notification-preferences': 'me',
    points: 'me',
  };
  const { t } = useLingui();

  // Only show badge when there are real tickets awaiting member confirmation in DB
  const badgeCount = supportBadgeCount;

  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'stretch',
        backgroundColor: '#ffffff',
        borderTopWidth: 1,
        borderTopColor: '#e6e8e6',
        paddingTop: u(8),
        paddingBottom: Math.max(insets.bottom, u(12)),
        paddingHorizontal: u(4),
      }}
    >
      {ITEMS.map(({ key, label: labelMessage, icon: Icon, route }) => {
        const here = route === current;
        const active = route !== undefined && (here || (!!current && litFor[current] === route));
        const label = t(labelMessage);

        const tint = active ? colors.brandInk : colors.inkMuted;
        const strokeWidth = active ? 2.2 : 1.8;
        const fontWeight = active ? '600' : '500';

        return (
          <Pressable
            key={key}
            accessibilityRole={route ? 'tab' : 'button'}
            accessibilityState={route ? { selected: active } : undefined}
            accessibilityLabel={label}
            android_ripple={{ color: 'rgba(0,0,0,0.06)', borderless: true }}
            onPress={() => {
              selectionFeedback();
              if (!route) {
                router.push('/scan');
                return;
              }
              const target = state.routes.find((r) => r.name === route);
              if (!target) return;
              const event = emitter.emit({
                type: 'tabPress',
                target: target.key,
                canPreventDefault: true,
              });
              if (here) {
                emitTabScrollToTop(route);
                return;
              }
              if (!event.defaultPrevented) navigateToTab(target.key);
            }}
            style={{
              flex: 1,
              flexDirection: 'column',
              alignItems: 'center',
              justifyContent: 'flex-start',
              minHeight: 50,
              gap: u(4),
            }}
          >
            <View
              style={{
                width: u(44),
                height: u(30),
                alignItems: 'center',
                justifyContent: 'center',
                position: 'relative',
              }}
            >
              <Icon size={u(25)} strokeWidth={strokeWidth} color={tint} />

              {/* Notification Badge on "Hỗ trợ" Tab (Exact match with reference design) */}
              {key === 'support' && badgeCount > 0 ? (
                <View
                  accessibilityLabel={t`${badgeCount} phiếu đang xử lý`}
                  style={{
                    position: 'absolute',
                    top: -u(5),
                    right: -u(9),
                    minWidth: u(18),
                    height: u(18),
                    paddingHorizontal: u(4),
                    borderRadius: u(9),
                    backgroundColor: '#00875a',
                    borderWidth: 2,
                    borderColor: '#ffffff',
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <Text
                    maxFontSizeMultiplier={1}
                    style={{
                      color: '#ffffff',
                      fontSize: u(10),
                      fontWeight: '600',
                      lineHeight: u(13),
                      textAlign: 'center',
                    }}
                  >
                    {badgeCount}
                  </Text>
                </View>
              ) : null}
            </View>

            {/* Tab Label */}
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                alignSelf: 'stretch',
                paddingHorizontal: u(2),
                fontSize: u(11),
                lineHeight: u(13),
                fontWeight,
                color: tint,
                textAlign: 'center',
              }}
            >
              {label}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}
