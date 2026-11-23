import { Redirect, Stack } from 'expo-router';
import { useSession } from '@/features/auth';
// TEMP: push off while checking why data hangs on the iPhone.
// import { PushNotifications } from '@/features/notifications';

/** Everything behind sign-in. A remote sign-out lands on /login, which then shows why. */
export default function AppLayout() {
  const { state } = useSession();
  if (state.status === 'loading') return null;
  if (state.status === 'signedOut') return <Redirect href="/login" />;
  return (
    <>
      {/* <PushNotifications /> */}
      <Stack screenOptions={{ headerShown: false }} />
    </>
  );
}
