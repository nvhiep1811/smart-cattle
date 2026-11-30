import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { toLocalDayKey, toLocalDayString, workTaskKeys } from '../lib/workTaskKeys.ts';

describe('homePrefetch keys and farm-local date formatting', () => {
  it('builds consistent YYYY-MM-DD day keys and start/end boundaries', () => {
    const d = new Date(2026, 10, 5, 14, 35, 0);
    assert.equal(toLocalDayKey(d), '2026-11-05');
    assert.equal(toLocalDayString(d, false), '2026-11-05T00:00:00');
    assert.equal(toLocalDayString(d, true), '2026-11-05T23:59:59');
  });

  it('produces identical today query keys for login prefetch and HomeScreen consumption', () => {
    assert.deepEqual(workTaskKeys.today('farm-1', 'mem-1', '2026-11-30'), [
      'work-tasks',
      'farm-1',
      'today',
      'mem-1',
      '2026-11-30',
    ]);
    assert.deepEqual(workTaskKeys.daySpecs('farm-1', '2026-11-30'), [
      'work-tasks',
      'farm-1',
      'day-specs',
      '2026-11-30',
    ]);
  });
});
