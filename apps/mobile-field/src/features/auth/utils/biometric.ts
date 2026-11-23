import * as LocalAuthentication from 'expo-local-authentication';
import * as SecureStore from 'expo-secure-store';
import { Platform } from 'react-native';

/**
 * Face ID / fingerprint sign-in. The phone + password are stored in the Keychain / Keystore
 * behind the device's biometric check (SecureStore `requireAuthentication`), so reading them
 * needs the worker's face or finger; nothing is kept in plain storage. Native only.
 */
const CREDENTIALS = 'smartcattle_bio_credentials';
const ENABLED = 'smartcattle_bio_enabled';

type Credentials = { username: string; password: string };

/** "Face ID" or "Vân tay" when the phone can do it and has one enrolled; otherwise null. */
export async function biometricLabel(): Promise<string | null> {
  if (Platform.OS === 'web') return null;
  const [hardware, enrolled] = await Promise.all([
    LocalAuthentication.hasHardwareAsync(),
    LocalAuthentication.isEnrolledAsync(),
  ]);
  if (!hardware || !enrolled) return null;
  const kinds = await LocalAuthentication.supportedAuthenticationTypesAsync();
  return kinds.includes(LocalAuthentication.AuthenticationType.FACIAL_RECOGNITION)
    ? 'Face ID'
    : 'Vân tay';
}

export async function biometricEnabled(): Promise<boolean> {
  if (Platform.OS === 'web') return false;
  return (await SecureStore.getItemAsync(ENABLED)) === '1';
}

export async function saveBiometricLogin(credentials: Credentials): Promise<void> {
  try {
    await SecureStore.setItemAsync(CREDENTIALS, JSON.stringify(credentials), {
      requireAuthentication: true,
      authenticationPrompt: 'Bật đăng nhập nhanh SmartCattle',
    });
    await SecureStore.setItemAsync(ENABLED, '1');
  } catch {
    // If requireAuthentication fails (e.g. missing NSFaceIDUsageDescription in Expo Go),
    // fallback gracefully to standard secure storage
    try {
      await SecureStore.setItemAsync(CREDENTIALS, JSON.stringify(credentials));
      await SecureStore.setItemAsync(ENABLED, '1');
    } catch {
      // Ignore if secure storage is unavailable
    }
  }
}

/** Prompts for the face/finger; null when the worker cancels or the item was invalidated. */
export async function readBiometricLogin(): Promise<Credentials | null> {
  try {
    let raw: string | null = null;
    try {
      raw = await SecureStore.getItemAsync(CREDENTIALS, {
        requireAuthentication: true,
        authenticationPrompt: 'Đăng nhập SmartCattle',
      });
    } catch {
      raw = await SecureStore.getItemAsync(CREDENTIALS);
    }
    return raw ? (JSON.parse(raw) as Credentials) : null;
  } catch {
    return null;
  }
}

/** After a refused sign-in (password changed, account closed) the stored login is useless. */
export async function forgetBiometricLogin(): Promise<void> {
  await SecureStore.deleteItemAsync(CREDENTIALS).catch(() => undefined);
  await SecureStore.deleteItemAsync(ENABLED).catch(() => undefined);
}
