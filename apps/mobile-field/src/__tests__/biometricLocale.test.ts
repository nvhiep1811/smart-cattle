import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import test from 'node:test';
import { compileFunction } from 'node:vm';
import { setupI18n } from '@lingui/core';
import { messages as vi } from '../i18n/locales/vi.ts';
import { messages as en } from '../i18n/locales/en.ts';

test('biometric capability survives account locale changes without caching translated text', async () => {
  // Run the real Lingui macros, replacing only the native device and keychain modules.
  const load = createRequire(import.meta.url);
  const nativeLoad = createRequire(load.resolve('react-native'));
  const { transformFileSync } = load('@babel/core');
  const { code } = transformFileSync(load.resolve('../features/auth/utils/biometric.ts'), {
    caller: { name: 'metro', platform: 'android' },
  });
  const i18n = setupI18n({ messages: { vi, en } });
  const platform = { OS: 'android' };
  let enrolled = true;
  let kinds: readonly number[] = [];
  const mocks: Record<string, unknown> = {
    '@lingui/core': { i18n },
    'react-native': { Platform: platform },
    'expo-secure-store': {},
    'expo-local-authentication': {
      AuthenticationType: { FINGERPRINT: 1, FACIAL_RECOGNITION: 2 },
      hasHardwareAsync: async () => true,
      isEnrolledAsync: async () => enrolled,
      supportedAuthenticationTypesAsync: async () => kinds,
    },
  };
  const api = {} as typeof import('../features/auth/utils/biometric');
  compileFunction(code, ['exports', 'require'])(api, (id: string) => mocks[id] ?? nativeLoad(id));
  for (const [os, types, english, vietnamese] of [
    ['android', [1], 'Fingerprint', 'Vân tay'],
    ['android', [1, 2], 'Fingerprint', 'Vân tay'],
    ['android', [2], 'Face', 'Khuôn mặt'],
    ['android', [], 'Biometrics', 'Sinh trắc học'],
    ['ios', [1], 'Touch ID', 'Touch ID'],
    ['ios', [1, 2], 'Face ID', 'Face ID'],
  ] as const) {
    platform.OS = os;
    kinds = types;
    i18n.activate('vi');
    const before = await api.biometricCapability();
    i18n.activate('en');
    assert.equal(before?.label(), english);
    const after = await api.biometricCapability();
    i18n.activate('vi');
    assert.equal(after?.label(), vietnamese);
  }
  enrolled = false;
  assert.equal(await api.biometricCapability(), null);
});
