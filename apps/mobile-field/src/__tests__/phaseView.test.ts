import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { PhaseItem } from '@smartcattle/task-core';
import { phaseView } from '../features/tasks/utils/phaseView.ts';

const at = (s: string) => new Date(s).getTime();
const item = (over: Partial<PhaseItem> = {}): PhaseItem => ({
  taskId: 't1',
  phase: 'UPCOMING',
  startsAt: '2026-11-29T16:00:00',
  dueAt: '2026-11-29T16:30:00',
  lateness: { kind: 'NONE', minutes: 0, charged: false, excused: false },
  ...over,
});

test('the card says the server phase, moved on by the clock offline', () => {
  // The answer came at 15:50 by both clocks; offline since.
  const offset = 0;
  assert.deepEqual(phaseView(item(), offset, at('2026-11-29T15:55:00')), {
    label: 'SẮP TỚI',
    late: null,
  });
  assert.deepEqual(phaseView(item(), offset, at('2026-11-29T16:20:00')), {
    label: 'CHƯA BẮT ĐẦU',
    late: 'Bắt đầu muộn 20 phút',
  });
  assert.deepEqual(phaseView(item(), offset, at('2026-11-29T17:10:00')), {
    label: 'CHƯA BẮT ĐẦU',
    late: 'Trễ 40 phút',
  });
});

test("the phone's fast clock does not make work late early", () => {
  // The phone runs 10 minutes fast: its 16:35 is the server's 16:25, not past the end yet.
  const offset = -10 * 60_000;
  assert.equal(phaseView(item(), offset, at('2026-11-29T16:35:00'))?.late, 'Bắt đầu muộn 25 phút');
});

test("phases people make are the server's and an excused lateness is said so", () => {
  const view = phaseView(item({ phase: 'RETURNED' }), 0, at('2026-11-29T16:10:00'));
  assert.equal(view?.label, 'TRẢ LẠI');
  const excused = item({
    phase: 'DONE',
    lateness: { kind: 'OVERDUE', minutes: 40, charged: true, excused: true },
  });
  assert.deepEqual(phaseView(excused, 0, at('2026-11-29T20:00:00')), {
    label: 'XONG',
    late: 'Đã miễn trễ',
  });
  assert.equal(phaseView(undefined, 0, at('2026-11-29T20:00:00')), null);
});
