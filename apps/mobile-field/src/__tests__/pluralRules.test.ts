import assert from 'node:assert/strict';
import test from 'node:test';
import { setupI18n } from '@lingui/core';
import { messages as en } from '../i18n/locales/en.ts';
import { messages as vi } from '../i18n/locales/vi.ts';

test('English counts render on Android without native Intl.PluralRules', async () => {
  const original = Object.getOwnPropertyDescriptor(Intl, 'PluralRules');
  Reflect.deleteProperty(Intl, 'PluralRules');
  try {
    await import('../i18n/pluralRules.ts');
    const i18n = setupI18n({ locale: 'en', messages: { en, vi } });
    const id = Object.keys(en).find((key) =>
      JSON.stringify(en[key]).includes('["ahead","plural"'),
    );
    assert.ok(id);
    assert.equal(i18n._(id, { ahead: 1 }), '1 task left');
    assert.equal(i18n._(id, { ahead: 10 }), '10 tasks left');
    i18n.activate('vi');
    assert.equal(i18n._(id, { ahead: 1 }), '1 việc còn lại');
    assert.equal(i18n._(id, { ahead: 10 }), '10 việc còn lại');
  } finally {
    if (original) Object.defineProperty(Intl, 'PluralRules', original);
    else Reflect.deleteProperty(Intl, 'PluralRules');
  }
});
