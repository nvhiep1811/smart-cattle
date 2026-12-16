import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { barnName, dayStates, monthCells, monthStats } from '../features/tasks/utils/month.ts';

const task = (id: string, at: string, status: string) => ({ id, scheduledAt: at, status });

describe('a month of work', () => {
  it('lays the month out in weeks from Monday, blanks before the 1st', () => {
    const cells = monthCells(2026, 10); // November 2026 starts on a Sunday
    assert.equal(cells.length % 7, 0);
    assert.deepEqual(cells.slice(0, 7), [null, null, null, null, null, null, '2026-11-01']);
    assert.equal(cells.filter(Boolean).length, 30);
    assert.equal(cells.filter(Boolean).at(-1), '2026-11-30');
  });

  it('marks each day: all handed in or done, late when its own work is still open, else still to do', () => {
    const tasks = [
      task('a', '2026-11-09T06:00:00', 'COMPLETED'),
      task('b', '2026-11-09T09:00:00', 'IN_PROGRESS'), // handed in, waiting for the owner
      task('c', '2026-11-10T21:00:00', 'PLANNED'),
      task('d', '2026-11-12T07:00:00', 'PLANNED'),
      task('e', '2026-11-08T07:00:00', 'CANCELLED'),
    ];
    const review = new Map([['b', 'SUBMITTED' as const]]);
    const states = dayStates(tasks, review, new Map(), '2026-11-11');
    assert.equal(states.get('2026-11-09'), 'done');
    assert.equal(states.get('2026-11-10'), 'late');
    assert.equal(states.get('2026-11-12'), 'open');
    assert.equal(states.has('2026-11-08'), false);
  });

  it('counts the days done, the work still ahead and the work left late', () => {
    const tasks = [
      task('a', '2026-11-09T06:00:00', 'COMPLETED'),
      task('c', '2026-11-10T21:00:00', 'PLANNED'),
      task('f', '2026-11-10T06:00:00', 'PLANNED'), // a missed feeding of a plan: the owner's, not late
      task('d', '2026-11-12T07:00:00', 'PLANNED'),
      task('g', '2026-11-11T07:00:00', 'IN_PROGRESS'),
    ];
    const plan = new Map([['f', '2026-11-10']]);
    assert.deepEqual(monthStats(tasks, new Map(), plan, '2026-11-11'), {
      doneDays: 1,
      ahead: 2,
      late: 1,
    });
  });

  it('counts open plan tasks today and later, without carrying past plan tasks forward', () => {
    const tasks = [
      task('missed', '2026-11-10T07:00:00', 'PLANNED'),
      task('current', '2026-11-11T07:00:00', 'IN_PROGRESS'),
      task('next', '2026-11-12T07:00:00', 'PLANNED'),
      task('cancelled', '2026-11-12T08:00:00', 'CANCELLED'),
      task('sent', '2026-11-11T08:00:00', 'IN_PROGRESS'),
    ];
    const plan = new Map(tasks.map((t) => [t.id, t.scheduledAt.slice(0, 10)]));
    const review = new Map([['sent', 'SUBMITTED' as const]]);
    assert.deepEqual(monthStats(tasks, review, plan, '2026-11-11'), {
      doneDays: 0,
      ahead: 2,
      late: 0,
    });
  });

  it('reads the barn a worker goes to from the task text', () => {
    assert.equal(barnName('Chuồng A - Bò vỗ béo · thùng nước'), 'Chuồng A');
    assert.equal(barnName('Từ Chuồng cách ly · Khỏi bệnh'), 'Chuồng cách ly');
    assert.equal(barnName('chuyển chuồng'), null);
  });
});
