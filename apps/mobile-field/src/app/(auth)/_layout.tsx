import { Stack } from 'expo-router';

/**
 * Sign-in screens. No signed-in redirect here: set-password signs in and then moves on to
 * /ready itself, and every successful sign-in replaces the stack, so these are never revisited.
 */
export default function AuthLayout() {
  return <Stack screenOptions={{ headerShown: false }} />;
}
