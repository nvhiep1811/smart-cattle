import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { isCarried, lateDays } from '../features/tasks/utils/carry.ts';

describe('work left from the days before', () => {
  it('keeps only work still to do: not done, not called off, not waiting for the owner', () => {
    const t = (status: string) => ({ id: status, status, scheduledAt: '2026-11-05T07:00:00' });
    const kept = [t('PLANNED'), t('IN_PROGRESS'), t('COMPLETED'), t('CANCELLED')].filter((x) =>
      isCarried(x, undefined),
    );
    assert.deepEqual(
      kept.map((x) => x.status),
      ['PLANNED', 'IN_PROGRESS'],
    );
    assert.equal(isCarried(t('IN_PROGRESS'), 'SUBMITTED'), false);
    assert.equal(isCarried(t('IN_PROGRESS'), 'RETURNED'), true);
  });

  it('leaves a missed plan task (a past feeding or dose) to the owner: it is not made up later', () => {
    const feed = { id: 'f', status: 'PLANNED', scheduledAt: '2026-11-05T06:00:00' };
    assert.equal(isCarried(feed, undefined, '2026-11-05'), false);
    assert.equal(isCarried(feed, undefined, null), true);
  });

  it('marks the days whose own work is still open, so the work stays on its day', () => {
    const tasks = [
      { id: 'a', status: 'PLANNED', scheduledAt: '2026-11-10T21:00:00' },
      { id: 'b', status: 'IN_PROGRESS', scheduledAt: '2026-11-09T14:00:00' },
      { id: 'c', status: 'IN_PROGRESS', scheduledAt: '2026-11-08T14:00:00' },
      { id: 'd', status: 'PLANNED', scheduledAt: '2026-11-07T06:00:00' },
    ];
    const review = new Map([['c', 'SUBMITTED' as const]]);
    const plan = new Map([['d', '2026-11-07']]);
    assert.deepEqual([...lateDays(tasks, review, plan)].sort(), ['2026-11-09', '2026-11-10']);
  });
});
