import { usePathname } from 'expo-router';
import { Tabs } from 'expo-router/js-tabs';
import { StatusBar } from 'expo-status-bar';
import { useCallback, useState } from 'react';
import { View, type LayoutChangeEvent } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { TabBar } from '@/components';
import { AssistantSheet } from '@/features/assistant';
import { FieldGuideProvider } from '@/features/onboarding';
import { useI18n } from '@/i18n';
import { useAwaitingCount } from '@/features/support';
import { useKeyboardOpen } from '@/hooks/useKeyboardOverlap';
import { AssistantLauncher } from '@/lib/assistantLauncher';
import { shouldHideFieldTabs } from '@/lib/fieldNavigation';
import { useDesign } from '@/theme';
import { resolveRouteScreenContext, useAssistantScreenSnapshot } from '@/lib/assistantContext';
import {
  AppTopBar,
  mascotVisibleForPath,
  SmartMascotBubble,
  useMascotReminder,
} from '@/features/tasks';

const DEFAULT_GREETING = 'Xin chào! Bạn cần tra cứu hay ghi nhận gì cho trang trại hôm nay?';
const DETAIL_OPTIONS = { headerShown: false } as const;

/**
 * Top-level tabs share the app bar. A detail route with a stand-alone back/title bar hides the app bar.
 * One persistent floating mascot and AssistantSheet live here so lookup routes share one smooth dock and session.
 */
export default function TabsLayout() {
  const awaitingCount = useAwaitingCount();
  const pathname = usePathname();
  const reminder = useMascotReminder();
  const screenSnap = useAssistantScreenSnapshot();
  const keyboardOpen = useKeyboardOpen();
  const { top } = useSafeAreaInsets();
  const { u } = useDesign();
  const [assistantOpen, setAssistantOpen] = useState(false);
  const [headerHeight, setHeaderHeight] = useState(0);
  const [tabBarHeight, setTabBarHeight] = useState(0);
  const isFullScreenCamera = pathname === '/scan' || pathname.startsWith('/scan/');
  const hidesTabBar = shouldHideFieldTabs(pathname, keyboardOpen);

  const openAssistant = useCallback(() => setAssistantOpen(true), []);
  const closeAssistant = useCallback(() => setAssistantOpen(false), []);

  const onHeaderLayout = useCallback((e: LayoutChangeEvent) => {
    const h = Math.round(e.nativeEvent.layout.height);
    setHeaderHeight((prev) => (prev === h ? prev : h));
  }, []);
  const onTabBarLayout = useCallback((e: LayoutChangeEvent) => {
    const h = Math.round(e.nativeEvent.layout.height);
    setTabBarHeight((prev) => (prev === h ? prev : h));
  }, []);

  const mascotVisible = !keyboardOpen && !isFullScreenCamera && mascotVisibleForPath(pathname);
  const screenContext = resolveRouteScreenContext(pathname, screenSnap);
  const { locale } = useI18n();
  const greeting =
    reminder.message ||
    (locale === 'en' ? 'What would you like to check or record today?' : DEFAULT_GREETING);

  return (
    <View style={{ flex: 1 }}>
      <FieldGuideProvider>
        {/* Single route-aware StatusBar for all signed-in screens: light over full-screen camera, dark elsewhere. */}
        <StatusBar style={isFullScreenCamera ? 'light' : 'dark'} />
        <AssistantLauncher.Provider value={keyboardOpen ? undefined : openAssistant}>
          <Tabs
            screenOptions={{
              headerShown: !isFullScreenCamera,
              header: () => (
                <View onLayout={onHeaderLayout}>
                  <AppTopBar />
                </View>
              ),
            }}
            backBehavior="history"
            tabBar={(props) =>
              hidesTabBar ? null : (
                <View onLayout={onTabBarLayout}>
                  <TabBar {...props} supportBadgeCount={awaitingCount} />
                </View>
              )
            }
          >
            <Tabs.Screen name="home" />
            <Tabs.Screen name="herd" />
            <Tabs.Screen name="support" />
            <Tabs.Screen name="me" />
            {/* Việc: its month calendar, a task, a task done cow by cow, an intake, and the field's own reports and asks. */}
            <Tabs.Screen name="month" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="history" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="task/[id]" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="run/[id]" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="intake/[id]" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="bell" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="ask" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="act" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="self" options={DETAIL_OPTIONS} />
            {/* Bò: a cow, a report about it and its readings sent for review. */}
            <Tabs.Screen name="cow/[id]" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="report/[id]" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="readings/[id]" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="readings/index" options={DETAIL_OPTIONS} />
            {/* Hỗ trợ: a ticket, the history and a new one. */}
            <Tabs.Screen name="support/[id]" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="support/history" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="support/new" options={DETAIL_OPTIONS} />
            {/* Nhận diện AI, Đổi mật khẩu & Chi tiết điểm. */}
            <Tabs.Screen name="scan" />
            <Tabs.Screen name="change-password" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="points" options={DETAIL_OPTIONS} />
            <Tabs.Screen name="notification-preferences" options={DETAIL_OPTIONS} />
          </Tabs>
        </AssistantLauncher.Provider>

        <SmartMascotBubble
          visible={mascotVisible}
          insetTop={Math.max(headerHeight, top + u(76))}
          insetBottom={tabBarHeight}
          suppressBubble
          onPressMascot={openAssistant}
        />
        <AssistantSheet
          open={assistantOpen}
          onClose={closeAssistant}
          greeting={greeting}
          screenContext={screenContext}
          openTasks={screenSnap.todayTasks}
        />
      </FieldGuideProvider>
    </View>
  );
}
