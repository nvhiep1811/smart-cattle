import assert from 'node:assert/strict';
import { test } from 'node:test';
import { setupI18n, type Messages } from '@lingui/core';
import { detectLocale, matchLocale } from './locale.ts';
import { formatters } from './format.ts';
import { activateLocale } from './setup.ts';

test('a saved choice wins over the device, unknown languages fall back to Vietnamese', () => {
  assert.equal(detectLocale('en', 'vi-VN'), 'en');
  assert.equal(detectLocale(null, 'th-TH', 'en-GB'), 'en');
  assert.equal(detectLocale(null, 'th-TH'), 'vi');
  assert.equal(matchLocale('EN_us'), 'en');
});

test('a superseded catalog load does not replace the active navigation labels', async () => {
  const i18n = setupI18n();
  let resolveOldCatalog!: (catalog: Messages) => void;
  const oldCatalog = new Promise<Messages>((resolve) => {
    resolveOldCatalog = resolve;
  });
  let current = true;
  const oldActivation = activateLocale(i18n, 'en', () => oldCatalog, () => current);
  current = false;

  await activateLocale(i18n, 'vi', () => ({ 'test.navigation.tasks': 'Việc' }), () => true);
  resolveOldCatalog({ 'test.navigation.tasks': 'Tasks' });
  await oldActivation;

  assert.equal(i18n.locale, 'vi');
  assert.equal(i18n._('test.navigation.tasks'), 'Việc');
});

test('money and weight follow the chosen language', () => {
  assert.equal(formatters('vi').money(1250000).replace(/\s/g, ' '), '1.250.000 ₫');
  assert.equal(formatters('en').money(1250000), '₫1,250,000');
  assert.equal(formatters('vi').weight(412.35), '412,4 kg');
  assert.equal(formatters('en').weight(412.35), '412.4 kg');
});

test('dates use the farm time zone, not the device one', () => {
  const midnightUtc = Date.UTC(2026, 10, 7, 23, 30);
  assert.equal(formatters('vi').date(midnightUtc, 'date', 'Asia/Ho_Chi_Minh'), '08/11/2026');
  assert.equal(formatters('en').date(midnightUtc, 'time', 'Asia/Ho_Chi_Minh'), '06:30');
});

test('formatters are built once per locale and options', () => {
  const t0 = performance.now();
  const f = formatters('vi');
  for (let i = 0; i < 10000; i++) f.money(i * 1000);
  assert.ok(
    performance.now() - t0 < 200,
    '10 000 cached money formats must take well under 200 ms',
  );
});

test('errors read by code in the active language, else by HTTP status', async () => {
  const { i18n } = await import('@lingui/core');
  const { errorMessage } = await import('./errors.ts');
  const { messages: en } = await import('../locales/en.ts');
  assert.match(errorMessage('SUBSCRIPTION_LIMIT_EXCEEDED', 409), /giới hạn của gói/);
  i18n.loadAndActivate({ locale: 'en', messages: en });
  assert.equal(errorMessage('INVALID_CREDENTIALS', 401), 'Wrong username or password.');
  assert.equal(
    errorMessage('SOMETHING_NEW', 429),
    "You're going too fast. Wait a minute and try again.",
  );
  assert.equal(
    errorMessage(undefined, 0),
    "Can't reach the server. Check your connection and try again.",
  );
  assert.equal(
    errorMessage(null, 503),
    'The service is briefly unavailable. Try again in a few minutes.',
  );
});
