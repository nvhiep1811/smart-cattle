import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { carryLabel, isCarried } from '../features/tasks/utils/carry.ts';

describe('work left from the days before', () => {
  it('says when it was due: yesterday by name, older by weekday and date', () => {
    assert.equal(carryLabel('2026-11-05T19:20:00', '2026-11-06'), 'Tồn từ hôm qua 19:20');
    assert.equal(carryLabel('2026-11-03T07:00:00', '2026-11-06'), 'Tồn từ T3 03/11 07:00');
  });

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
});
