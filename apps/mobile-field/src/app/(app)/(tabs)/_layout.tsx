import { usePathname } from 'expo-router';
import { Tabs } from 'expo-router/js-tabs';
import { StatusBar } from 'expo-status-bar';
import { useCallback, useState } from 'react';
import { View, type LayoutChangeEvent } from 'react-native';
import { TabBar } from '@/components';
import { AssistantSheet } from '@/features/assistant';
import { useAwaitingCount } from '@/features/support';
import { useKeyboardOpen } from '@/hooks/useKeyboardOverlap';
import {
  resolveRouteScreenContext,
  useAssistantScreenSnapshot,
} from '@/lib/assistantContext';
import {
  AppTopBar,
  mascotBubbleAllowedForPath,
  mascotVisibleForPath,
  SmartMascotBubble,
  useMascotReminder,
} from '@/features/tasks';

const DEFAULT_GREETING = 'Xin chào! Bạn cần tra cứu hay ghi nhận gì cho trang trại hôm nay?';

/**
 * Every screen behind sign-in sits in these tabs: the same top bar (who, bell, theme, language) above and the same tab
 * bar under it, whatever opened it. The tabs are the five of the bar; the rest are hidden routes that light their tab.
 * One persistent floating mascot and AssistantSheet live here so lookup routes share one smooth dock and session.
 */
export default function TabsLayout() {
  const awaitingCount = useAwaitingCount();
  const pathname = usePathname();
  const reminder = useMascotReminder();
  const screenSnap = useAssistantScreenSnapshot();
  const keyboardOpen = useKeyboardOpen();
  const [assistantOpen, setAssistantOpen] = useState(false);
  const [headerHeight, setHeaderHeight] = useState(0);
  const [tabBarHeight, setTabBarHeight] = useState(0);
  const isFullScreenCamera = pathname === '/scan' || pathname.startsWith('/scan/');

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
  const bubbleAllowed = mascotBubbleAllowedForPath(pathname);
  const screenContext = resolveRouteScreenContext(pathname, screenSnap);
  const greeting = reminder.message || DEFAULT_GREETING;

  return (
    <View style={{ flex: 1 }}>
      {/* Single route-aware StatusBar for all signed-in screens: light over full-screen camera, dark elsewhere. */}
      <StatusBar style={isFullScreenCamera ? 'light' : 'dark'} />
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
          isFullScreenCamera || keyboardOpen ? null : (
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
        <Tabs.Screen name="month" />
        <Tabs.Screen name="history" />
        <Tabs.Screen name="task/[id]" />
        <Tabs.Screen name="run/[id]" />
        <Tabs.Screen name="intake/[id]" />
        <Tabs.Screen name="bell" />
        <Tabs.Screen name="ask" />
        <Tabs.Screen name="act" />
        <Tabs.Screen name="self" />
        {/* Bò: a cow, a report about it and its readings sent for review. */}
        <Tabs.Screen name="cow/[id]" />
        <Tabs.Screen name="report/[id]" />
        <Tabs.Screen name="readings/[id]" />
        <Tabs.Screen name="readings/index" />
        {/* Hỗ trợ: a ticket, the history and a new one. */}
        <Tabs.Screen name="support/[id]" />
        <Tabs.Screen name="support/history" />
        <Tabs.Screen name="support/new" />
        {/* Nhận diện AI, Đổi mật khẩu & Chi tiết điểm. */}
        <Tabs.Screen name="scan" />
        <Tabs.Screen name="change-password" />
        <Tabs.Screen name="points" />
      </Tabs>

      <SmartMascotBubble
        visible={mascotVisible}
        insetTop={headerHeight}
        insetBottom={tabBarHeight}
        message={reminder.message}
        badgeCount={0}
        suppressBubble={assistantOpen || reminder.suppress || !bubbleAllowed}
        onPressMascot={openAssistant}
        onPressBubble={openAssistant}
      />
      <AssistantSheet
        open={assistantOpen}
        onClose={closeAssistant}
        greeting={greeting}
        screenContext={screenContext}
        openTasks={screenSnap.todayTasks}
      />
    </View>
  );
}
