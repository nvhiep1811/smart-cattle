import { Redirect } from 'expo-router';
import { DevConsoleScreen } from '@/features/dev';

/** API test console (server address, raw requests, live log). Dev builds only. */
export default function DevRoute() {
  if (!__DEV__) return <Redirect href="/" />;
  return <DevConsoleScreen />;
}
