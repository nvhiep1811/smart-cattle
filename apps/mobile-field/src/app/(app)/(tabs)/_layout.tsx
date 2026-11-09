import { Tabs } from 'expo-router/js-tabs';
import { TabBar } from '@/components';
import { useAwaitingCount } from '@/features/support';

export default function TabsLayout() {
  const awaitingCount = useAwaitingCount();
  return (
    <Tabs
      screenOptions={{ headerShown: false }}
      tabBar={(props) => <TabBar {...props} supportBadgeCount={awaitingCount} />}
    >
      <Tabs.Screen name="home" />
      <Tabs.Screen name="herd" />
      <Tabs.Screen name="support" />
      <Tabs.Screen name="me" />
    </Tabs>
  );
}
