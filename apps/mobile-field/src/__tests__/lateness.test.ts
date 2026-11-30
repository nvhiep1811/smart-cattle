import assert from 'node:assert/strict';
import { test } from 'node:test';
import { lateness } from '../features/tasks/utils/lateness.ts';

const at = (s: string) => new Date(s).getTime();

test('lateness (no server answer yet) says it as the server would: a late start is told, only past its end is "Trễ"', () => {
  const task = {
    status: 'PLANNED',
    scheduledAt: '2026-11-15T08:00:00',
    dueAt: '2026-11-15T08:30:00',
  };
  assert.equal(lateness(task, at('2026-11-15T07:59:00')), null);
  assert.deepEqual(lateness(task, at('2026-11-15T08:15:00')), {
    kind: 'start',
    text: 'Bắt đầu muộn 15 phút',
  });
  assert.deepEqual(lateness(task, at('2026-11-15T09:10:00')), {
    kind: 'due',
    text: 'Trễ 40 phút',
  });
  assert.deepEqual(lateness({ ...task, status: 'IN_PROGRESS' }, at('2026-11-15T08:20:00')), null);
  assert.deepEqual(lateness({ ...task, status: 'IN_PROGRESS' }, at('2026-11-15T10:00:00')), {
    kind: 'due',
    text: 'Trễ 1 giờ 30',
  });
  assert.deepEqual(lateness(task, at('2026-11-17T09:00:00')), {
    kind: 'due',
    text: 'Trễ 2 ngày',
  });
  assert.equal(lateness({ ...task, status: 'COMPLETED' }, at('2026-11-15T10:00:00')), null);
});
