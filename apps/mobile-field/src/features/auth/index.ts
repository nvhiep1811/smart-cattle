/**
 * Auth Feature Public API
 * Exports session context, hooks, and screens for Expo Router routes.
 * Session & profile exports are defined first to eliminate circular dependency hazards.
 */

// 1. Session Context & Hooks (Public API needed early by AppProviders & consumers)
export { SessionProvider, useSession, useProfile } from './hooks/session';
export { normalizeDisplayName, toProfile, NoFarmError, type Profile } from './hooks/profile';
export { useAccountDisplayName, useSaveAccountDisplayName } from './hooks/useAccountDisplayName';

// 2. Screens for Expo Router routes
export { LoginScreen } from './screens/LoginScreen';
export { ActivateScreen } from './screens/ActivateScreen';
export { SetPasswordScreen } from './screens/SetPasswordScreen';
export { ResetPasswordScreen } from './screens/ResetPasswordScreen';
export { ChangePasswordScreen } from './screens/ChangePasswordScreen';
export { ReadyScreen } from './screens/ReadyScreen';
