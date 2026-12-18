import { t as ui } from '@lingui/core/macro';
import * as LocalAuthentication from 'expo-local-authentication';
import * as SecureStore from 'expo-secure-store';
import { Platform } from 'react-native';

/**
 * Biometric quick sign-in backed by hardware Keychain / Keystore + LocalAuthentication.
 * Every read and write is gated behind `LocalAuthentication.authenticateAsync` — credentials are
 * never read when biometric verification fails or is cancelled, and `WHEN_UNLOCKED_THIS_DEVICE_ONLY`
 * avoids double prompts and works reliably across both Expo Go and standalone iOS/Android builds.
 */
const CREDENTIALS = 'smartcattle_bio_credentials';
const ENABLED = 'smartcattle_bio_enabled';
const STORE_OPTS: SecureStore.SecureStoreOptions = {
  keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
};

type Credentials = { username: string; password: string };

export type BiometricKind = 'face' | 'fingerprint';

export interface BiometricInfo {
  // Sign-in can activate a different account locale before the opt-in dialog opens.
  label: () => string;
  kind: BiometricKind;
  enabled: boolean;
}

/** Platform-appropriate label & kind ("Face ID" / "Touch ID" on iOS; "Vân tay" / "Sinh trắc học" on Android). */
export async function biometricCapability(): Promise<Omit<BiometricInfo, 'enabled'> | null> {
  if (Platform.OS === 'web') return null;
  const [hardware, enrolled] = await Promise.all([
    LocalAuthentication.hasHardwareAsync(),
    LocalAuthentication.isEnrolledAsync(),
  ]);
  if (!hardware || !enrolled) return null;
  const kinds = await LocalAuthentication.supportedAuthenticationTypesAsync();
  const hasFace = kinds.includes(LocalAuthentication.AuthenticationType.FACIAL_RECOGNITION);
  const hasFinger = kinds.includes(LocalAuthentication.AuthenticationType.FINGERPRINT);
  if (Platform.OS === 'ios') {
    return hasFace
      ? { label: () => 'Face ID', kind: 'face' }
      : { label: () => 'Touch ID', kind: 'fingerprint' };
  }
  if (hasFinger) return { label: () => ui`Vân tay`, kind: 'fingerprint' };
  if (hasFace) return { label: () => ui`Khuôn mặt`, kind: 'face' };
  return { label: () => ui`Sinh trắc học`, kind: 'fingerprint' };
}

export async function biometricLabel(): Promise<string | null> {
  const cap = await biometricCapability();
  return cap?.label() ?? null;
}

export async function biometricEnabled(): Promise<boolean> {
  if (Platform.OS === 'web') return false;
  return (await SecureStore.getItemAsync(ENABLED).catch(() => null)) === '1';
}

export async function saveBiometricLogin(credentials: Credentials): Promise<boolean> {
  if (Platform.OS === 'web') return false;
  try {
    const auth = await LocalAuthentication.authenticateAsync({
      promptMessage: ui`Bật đăng nhập nhanh SmartCattle`,
      cancelLabel: ui`Huỷ`,
      disableDeviceFallback: false,
    });
    if (!auth.success) return false;
    // Remove any legacy entry saved with incompatible keychain ACL before writing fresh credentials.
    await SecureStore.deleteItemAsync(CREDENTIALS).catch(() => undefined);
    await SecureStore.setItemAsync(CREDENTIALS, JSON.stringify(credentials), STORE_OPTS);
    await SecureStore.setItemAsync(ENABLED, '1', STORE_OPTS);
    return true;
  } catch (err) {
    console.warn('Could not save biometric credentials.', err);
    await forgetBiometricLogin();
    return false;
  }
}

/** Prompts for biometric verification; returns null whenever the user cancels or verification fails. */
export async function readBiometricLogin(): Promise<Credentials | null> {
  if (Platform.OS === 'web') return null;
  try {
    const auth = await LocalAuthentication.authenticateAsync({
      promptMessage: ui`Đăng nhập SmartCattle`,
      cancelLabel: ui`Huỷ`,
      disableDeviceFallback: false,
    });
    if (!auth.success) return null;
    const raw = await SecureStore.getItemAsync(CREDENTIALS);
    return raw ? (JSON.parse(raw) as Credentials) : null;
  } catch (err) {
    console.warn('Could not read biometric credentials.', err);
    return null;
  }
}

/** After a refused sign-in (password changed, account closed) the stored login is useless. */
export async function forgetBiometricLogin(): Promise<void> {
  await SecureStore.deleteItemAsync(CREDENTIALS).catch(() => undefined);
  await SecureStore.deleteItemAsync(ENABLED).catch(() => undefined);
}
