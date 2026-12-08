import assert from 'node:assert/strict';
import { test } from 'node:test';
import { withPushChoice } from '../features/profile/utils/notificationPreferences.ts';

const preferences = {
  channels: ['IN_APP', 'EMAIL', 'PUSH'],
  enabledTypes: ['WORK', 'SCHEDULE'],
  quietHoursEnabled: true,
  quietHoursStart: '22:00:00',
  quietHoursEnd: '07:00:00',
  timeZone: 'Asia/Ho_Chi_Minh',
};

test('turning push off keeps in-app assignments and other delivery settings unchanged', () => {
  const off = withPushChoice(preferences, false);
  assert.deepEqual(off, { ...preferences, channels: ['IN_APP', 'EMAIL'] });
  assert.deepEqual(preferences.channels, ['IN_APP', 'EMAIL', 'PUSH']);
  assert.equal(withPushChoice(off, false), off);
  assert.deepEqual(withPushChoice(off, true), preferences);
});

test('opting into push respects an existing choice to disable other channels or categories', () => {
  const current = { ...preferences, channels: [], enabledTypes: [] };
  assert.deepEqual(withPushChoice(current, true), { ...current, channels: ['PUSH'] });
});
