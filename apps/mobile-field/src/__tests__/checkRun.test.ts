import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { TaskTarget } from '../api/acceptance.api.ts';
import {
  byTag,
  CHECK_KINDS,
  checkState,
  clock,
  measured,
  outcomeOf,
  saleSplit,
  skipNote,
  unbroken,
  withoutCowList,
} from '../features/tasks/utils/checkRun.ts';

const cow = (n: number, done: Partial<TaskTarget> = {}): TaskTarget => ({
  cattleId: `c${n}`,
  code: `SC-2800${n}`,
  position: n,
  results: [],
  skipped: null,
  doneAt: null,
  lastWeightKg: null,
  lastTemperature: null,
  ok: false,
  readingsTaskId: null,
  note: null,
  ...done,
});

const at = '2026-11-15T16:40:00';

test('each cow is fine, has its readings sent, or was skipped with why', () => {
  assert.equal(outcomeOf(cow(1)), null);
  assert.equal(outcomeOf(cow(1, { ok: true, doneAt: at })), 'ok');
  assert.equal(outcomeOf(cow(1, { readingsTaskId: 't1', doneAt: at })), 'sent');
  assert.equal(
    outcomeOf(cow(1, { skipped: 'NOT_FOUND', note: 'Không có ở chuồng', doneAt: at })),
    'skipped',
  );
});

test('the card holds the cow picked out of order, then goes back to the order', () => {
  const list = [
    cow(1, { ok: true, doneAt: at }),
    cow(2),
    cow(3),
    cow(4, { skipped: 'NOT_FOUND', doneAt: at }),
  ];
  const inOrder = checkState(list, null);
  assert.equal(inOrder.current?.code, 'SC-28002');
  assert.equal(inOrder.picked, false);
  assert.deepEqual(
    inOrder.rest.map((t) => t.code),
    ['SC-28003'],
  );
  assert.deepEqual(
    inOrder.skipped.map((t) => t.code),
    ['SC-28004'],
  );

  const picked = checkState(list, 'c3');
  assert.equal(picked.current?.code, 'SC-28003');
  assert.equal(picked.picked, true);
  assert.equal(picked.next?.code, 'SC-28002');
  assert.deepEqual(
    picked.rest.map((t) => t.code),
    ['SC-28002'],
  );

  // A pick already recorded (or not of the work) is let go: the next in order is on the card.
  assert.equal(checkState(list, 'c1').current?.code, 'SC-28002');
  assert.equal(checkState(list, 'nope').current?.code, 'SC-28002');
});

test('a scanned tag finds its cow whatever its case, and says whether it is left', () => {
  const list = [cow(1, { ok: true, doneAt: at }), cow(2)];
  assert.deepEqual(byTag(list, ' sc-28002 ')?.left, true);
  assert.deepEqual(byTag(list, 'SC-28001')?.left, false);
  assert.equal(byTag(list, 'SC-99999'), null);
});

test('what was measured and the note of a skip read plainly', () => {
  assert.equal(measured(38.55, 301), '38,6 °C · 301 kg');
  assert.equal(measured(null, 290.25), '290,3 kg');
  assert.equal(measured(null, null), '');
  assert.equal(skipNote('Không có ở chuồng', '  cửa sau mở '), 'Không có ở chuồng · cửa sau mở');
  assert.equal(skipNote('Lý do khác', ''), 'Lý do khác');
  assert.equal(skipNote('Khác', 'x'.repeat(400)).length, 300);
});

test('Cân & giao bò: a cow whose readings showed nothing is on the truck, the rest are held back', () => {
  assert.ok(CHECK_KINDS.includes('sell'));
  const boarded = cow(1, { doneAt: at, readingsTaskId: 'r1', boardedAt: at });
  const signs = cow(2, { doneAt: at, readingsTaskId: 'r2', boardedAt: null });
  const kept = cow(3, { doneAt: at, skipped: 'OTHER', note: 'Giữ lại' });
  const gone = cow(4, { doneAt: at, skipped: 'NOT_FOUND', note: 'Không thấy' });
  assert.equal(outcomeOf(boarded), 'boarded');
  assert.equal(outcomeOf(signs), 'sent');
  assert.equal(outcomeOf(kept), 'skipped');
  const split = saleSplit([boarded, signs, kept, gone]);
  assert.deepEqual(
    split.boarded.map((c) => c.code),
    ['SC-28001'],
  );
  assert.deepEqual(
    split.held.map((c) => c.code),
    ['SC-28002', 'SC-28003', 'SC-28004'],
  );
  assert.equal(clock(at), '16:40');
});

test("a task's text drops the list of its cows when they are shown on their own", () => {
  const codes = ['SC-27001', 'SC-27002'];
  assert.equal(
    withoutCowList('Xuất bán Lứa vỗ béo tháng này · SC-27001, SC-27002', codes),
    'Xuất bán Lứa vỗ béo tháng này',
  );
  // A list naming another cow is not this task's list: it stays.
  assert.equal(
    withoutCowList('Ghi chú · SC-27001, SC-99999', codes),
    'Ghi chú · SC-27001, SC-99999',
  );
  assert.equal(withoutCowList('Xuất bán · SC-27001', []), 'Xuất bán · SC-27001');
  assert.ok(!unbroken('SC-27001').includes('-'));
});
