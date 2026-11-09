import { Redirect, Stack } from 'expo-router';
import { useSession } from '@/features/auth';

/** Everything behind sign-in. A remote sign-out lands on /login, which then shows why. */
export default function AppLayout() {
  const { state } = useSession();
  if (state.status === 'loading') return null;
  if (state.status === 'signedOut') return <Redirect href="/login" />;
  return (
    <Stack screenOptions={{ headerShown: false }}>
      <Stack.Screen name="scan" options={{ presentation: 'fullScreenModal', animation: 'fade' }} />
      <Stack.Screen name="cow/[id]" options={{ presentation: 'modal' }} />
    </Stack>
  );
}
