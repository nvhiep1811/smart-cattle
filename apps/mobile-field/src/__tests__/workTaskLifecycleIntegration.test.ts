import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { WorkTask, WorkTaskSourceType } from '../api/tasks.api.ts';
import { buildCurrentWeekDays } from '../features/tasks/utils/calendar.ts';
import { timeStringToMinutes } from '../features/tasks/utils/skyAtmosphere.ts';

test('Work Task Lifecycle: Source types and titles match domain taxonomy', () => {
  const sources: WorkTaskSourceType[] = ['STANDALONE', 'FEEDING', 'CARE', 'VACCINATION'];
  assert.equal(sources.length, 4);

  // Standalone task requires title, dueAt, priority
  const standalone: WorkTask = {
    id: 'w1',
    farmId: 'f1',
    scheduledAt: '2026-10-27T08:00:00',
    assignedMembershipId: 'm1',
    status: 'PLANNED',
    sourceType: 'STANDALONE',
    title: 'Sửa vòi nước chuồng A',
    description: 'Máng nước số 2 rò rỉ',
    dueAt: '2026-10-27T10:00:00',
    priority: 'URGENT',
    progressPercent: 0,
    version: 0,
  };

  assert.ok(standalone.title);
  assert.ok(standalone.dueAt);
  assert.equal(standalone.priority, 'URGENT');
});

test('Work Task Lifecycle: Database constraint ck_work_progress enforcement', () => {
  // Database rule V59:
  // (status = 'COMPLETED' AND progress_percent = 100)
  // OR (status <> 'COMPLETED' AND progress_percent BETWEEN 0 AND 99)
  const isValidTaskProgress = (task: Pick<WorkTask, 'status' | 'progressPercent'>) => {
    if (task.status === 'COMPLETED') {
      return task.progressPercent === 100;
    }
    return task.progressPercent >= 0 && task.progressPercent <= 99;
  };

  assert.equal(isValidTaskProgress({ status: 'COMPLETED', progressPercent: 100 }), true);
  assert.equal(isValidTaskProgress({ status: 'COMPLETED', progressPercent: 99 }), false);
  assert.equal(isValidTaskProgress({ status: 'IN_PROGRESS', progressPercent: 50 }), true);
  assert.equal(isValidTaskProgress({ status: 'IN_PROGRESS', progressPercent: 100 }), false);
  assert.equal(isValidTaskProgress({ status: 'PLANNED', progressPercent: 0 }), true);
});

test('Work Task Lifecycle: Solar Arc t parameter normalization', () => {
  // Day shift is 06:00 (360 min) to 18:00 (1080 min) = 720 minutes span
  const computeArcT = (timeStr: string) => {
    const minutes = timeStringToMinutes(timeStr);
    return Math.max(0.06, Math.min(0.94, (minutes - 360) / 720));
  };

  // 06:00 -> start (clamped to 0.06 min margin)
  assert.equal(computeArcT('06:00'), 0.06);

  // 07:00 -> (420 - 360) / 720 = 60 / 720 = 0.0833
  const t0700 = computeArcT('07:00');
  assert.ok(t0700 > 0.08 && t0700 < 0.09);

  // 12:00 -> (720 - 360) / 720 = 360 / 720 = 0.5 (exact noon apex)
  assert.equal(computeArcT('12:00'), 0.5);

  // 18:00 -> end (clamped to 0.94 max margin)
  assert.equal(computeArcT('18:00'), 0.94);

  // 05:00 (before shift) -> clamped to 0.06
  assert.equal(computeArcT('05:00'), 0.06);

  // 19:00 (after shift) -> clamped to 0.94
  assert.equal(computeArcT('19:00'), 0.94);
});

test('Work Task Lifecycle: buildCurrentWeekDays across month transition', () => {
  // Test with a base date at end of month (e.g. 2026-10-31 Saturday)
  const oct31 = new Date(2026, 9, 31); // October 31, 2026
  const days = buildCurrentWeekDays(oct31);

  assert.equal(days.length, 7);
  // Monday of this week should be 2026-10-26
  assert.equal(days[0].dayOfWeek, 'T2');
  assert.equal(days[0].dayNumber, '26');

  // Saturday should be October 31 and selected
  assert.equal(days[5].dayOfWeek, 'T7');
  assert.equal(days[5].dayNumber, '31');
  assert.equal(days[5].isSelected, true);

  // Sunday of this week should cross into November 01
  assert.equal(days[6].dayOfWeek, 'CN');
  assert.equal(days[6].dayNumber, '01');
});

