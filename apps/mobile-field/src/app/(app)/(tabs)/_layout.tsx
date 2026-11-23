import { Tabs } from 'expo-router/js-tabs';
import { TabBar } from '@/components';
import { useAwaitingCount } from '@/features/support';
import { AppTopBar } from '@/features/tasks';

/**
 * Every screen behind sign-in sits in these tabs: the same top bar (who, bell, theme, language) above and the same tab
 * bar under it, whatever opened it. The tabs are the five of the bar; the rest are hidden routes that light their tab.
 */
export default function TabsLayout() {
  const awaitingCount = useAwaitingCount();
  return (
    <Tabs
      screenOptions={{ headerShown: true, header: () => <AppTopBar /> }}
      backBehavior="history"
      tabBar={(props) => <TabBar {...props} supportBadgeCount={awaitingCount} />}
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
      {/* Nhận diện AI. */}
      <Tabs.Screen name="scan" />
    </Tabs>
  );
}
