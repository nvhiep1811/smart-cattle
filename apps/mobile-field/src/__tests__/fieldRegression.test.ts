import assert from 'node:assert/strict';
import test from 'node:test';
import { setupI18n } from '@lingui/core';
import { messages as vi } from '../i18n/locales/vi.ts';
import { messages as en } from '../i18n/locales/en.ts';
import * as agent from '../features/assistant/utils/agentView.ts';
import * as requests from '../features/requests/utils/requests.ts';

test('barn attention uses English singular and plural without changing Vietnamese counts', () => {
  const i18n = setupI18n({ messages: { vi, en } });
  const id = Object.keys(vi).find((key) => JSON.stringify(vi[key]).includes(' con cần để ý'));
  assert.ok(id);
  i18n.activate('en');
  assert.equal(i18n._(id, { look: 1 }), '1 needs attention');
  assert.equal(i18n._(id, { look: 2 }), '2 need attention');
  i18n.activate('vi');
  assert.equal(i18n._(id, { look: 1 }), '1 con cần để ý');
});

test('show the local safety reminder only if the advice lacks a diagnosis warning', () => {
  for (const text of [
    'Chỉ tham khảo. Không thay thế chẩn đoán, không kê thuốc.',
    'This is not a diagnosis or prescription; consult a veterinarian.',
    'For guidance only. Not a veterinary diagnosis.',
  ]) {
    assert.equal(agent.needsAdviceReminder(text), false);
  }
  assert.equal(agent.needsAdviceReminder('Ask a veterinarian.'), true);
  assert.equal(agent.needsAdviceReminder('FCR'), true);
});

test('successful and queued requests reset all edits, keeping only explicit handoff defaults', () => {
  const supply = requests.initialRequestForm('SUPPLY');
  const edited = {
    ...supply,
    supplyName: 'QA',
    quantity: '1',
    reason: 'Test',
    unit: 'kg',
    urgency: 'URGENT' as const,
  };
  const fresh = requests.requestFormReducer(edited, { reset: supply });
  assert.deepEqual(
    [fresh.reason, fresh.supplyName, fresh.quantity, fresh.unit, fresh.urgency],
    ['', '', '', undefined, 'NORMAL'],
  );
  const handoff = requests.initialRequestForm('SUPPLY', 'Feed', {
    quantity: '2',
    unit: 'kg',
  });
  assert.deepEqual(requests.requestFormReducer(edited, { reset: handoff }), handoff);
  assert.equal(handoff.quantity, '2');
  assert.equal(requests.requestUnit(fresh.unit, 'en'), 'bag');
  assert.equal(requests.requestUnit(fresh.unit, 'vi'), 'bao');
  assert.equal(requests.requestUnit('bao', 'en'), 'bao');
  assert.equal(requests.requestUnit('', 'vi'), '');
  assert.equal(requests.requestUnit(handoff.unit, 'en'), 'kg');
  const isolate = requests.initialRequestForm('ISOLATION');
  assert.equal(isolate.urgency, 'HIGH');
  const moved = requests.requestFormReducer(isolate, { moved: true, toBarnId: 'b' });
  assert.equal(moved.moved, true);
  assert.deepEqual(requests.requestFormReducer(moved, { reset: isolate }), isolate);
});
