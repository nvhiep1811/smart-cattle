import test from 'node:test';
import assert from 'node:assert/strict';
import { setupI18n } from '@lingui/core';
import { messages as en } from '../i18n/locales/en.ts';
import { messages as pseudo } from '../i18n/locales/pseudo.ts';
import { messages as vi } from '../i18n/locales/vi.ts';

test('i18n: every Vietnamese message has an English and a pseudo translation', () => {
  const ids = Object.keys(vi).sort();
  assert.ok(ids.length > 0, 'the Vietnamese catalog is empty: run `pnpm i18n`');
  assert.deepEqual(Object.keys(en).sort(), ids);
  assert.deepEqual(Object.keys(pseudo).sort(), ids);
  for (const id of ids) {
    assert.ok(
      JSON.stringify(en[id]).length > 2,
      `empty English translation for ${JSON.stringify(vi[id])}`,
    );
  }
});

test('i18n: placeholders survive translation', () => {
  const i18n = setupI18n();
  i18n.load({ vi, en });
  const id = Object.keys(vi).find(
    (key) =>
      JSON.stringify(vi[key]).includes('việc hôm nay') &&
      JSON.stringify(vi[key]).includes('workedCount'),
  );
  assert.ok(id, 'the task progress message is in the catalog');
  i18n.activate('vi');
  assert.equal(i18n._(id, { workedCount: 2, totalCount: 22 }), '2/22 việc hôm nay');
  i18n.activate('en');
  assert.equal(i18n._(id, { workedCount: 2, totalCount: 22 }), '2/22 tasks today');
});

test('i18n: English preserves every field used in Vietnamese messages', () => {
  const fields = (message: unknown) =>
    Array.isArray(message)
      ? [...new Set(message.filter(Array.isArray).map(([field]) => field))].sort()
      : [];
  for (const id of Object.keys(vi)) {
    assert.deepEqual(fields(en[id]), fields(vi[id]), JSON.stringify(vi[id]));
  }
});

test('i18n: switching languages keeps the barn action and task counts in sync', () => {
  const i18n = setupI18n();
  i18n.load({ vi, en });
  const action = Object.keys(vi).find((id) => JSON.stringify(vi[id]) === '["Ghi việc"]');
  const count = Object.keys(vi).find(
    (id) => JSON.stringify(vi[id]) === '[["overdueCount"]," việc quá hạn"]',
  );
  assert.ok(action && count);
  i18n.activate('en');
  assert.equal(i18n._(action), 'Log work');
  assert.equal(i18n._(count, { overdueCount: 1 }), '1 overdue task');
  assert.equal(i18n._(count, { overdueCount: 3 }), '3 overdue tasks');
  i18n.activate('vi');
  assert.equal(i18n._(action), 'Ghi việc');
  assert.equal(i18n._(count, { overdueCount: 3 }), '3 việc quá hạn');
});
