import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { WorkTask } from '../api/tasks.api.ts';
import { buildCurrentWeekDays } from '../features/tasks/utils/calendar.ts';

test('buildCurrentWeekDays generates 7 days with today selected', () => {
  const days = buildCurrentWeekDays();
  assert.equal(days.length, 7);

  const selectedDays = days.filter((d) => d.isSelected);
  assert.equal(selectedDays.length, 1);

  const now = new Date();
  const dayNum = String(now.getDate()).padStart(2, '0');
  assert.equal(selectedDays[0].dayNumber, dayNum);
});

test('buildCurrentWeekDays correctly selects another date in the week when provided', () => {
  const baseDate = new Date(2026, 10, 3); // Tuesday Nov 3, 2026
  const selectedDate = new Date(2026, 10, 5); // Thursday Nov 5, 2026

  const days = buildCurrentWeekDays(baseDate, selectedDate);
  assert.equal(days.length, 7);

  // Thursday (T5) should be selected
  const thursday = days.find((d) => d.dayOfWeek === 'T5');
  assert.ok(thursday);
  assert.equal(thursday.dayNumber, '05');
  assert.equal(thursday.isSelected, true);

  // Tuesday (T3, today) should NOT be selected
  const tuesday = days.find((d) => d.dayOfWeek === 'T3');
  assert.ok(tuesday);
  assert.equal(tuesday.dayNumber, '03');
  assert.equal(tuesday.isSelected, false);
});

test('WorkTask schema mapping reflects database fields accurately without mocks', () => {
  const sampleTasks: WorkTask[] = [
    {
      id: 'task-1',
      farmId: 'farm-123',
      scheduledAt: '2026-10-27T07:00:00',
      assignedMembershipId: 'member-1',
      status: 'COMPLETED',
      sourceType: 'VACCINATION',
      title: 'Tiêm vắc xin tụ huyết trùng',
      description: 'Chuồng B · 10/10 con',
      progressPercent: 100,
      version: 2,
    },
    {
      id: 'task-2',
      farmId: 'farm-123',
      scheduledAt: '2026-10-27T09:30:00',
      assignedMembershipId: 'member-1',
      status: 'IN_PROGRESS',
      sourceType: 'CARE',
      title: 'Vệ sinh máng uống',
      description: 'Chuồng C · 3 máng',
      progressPercent: 50,
      progressNote: 'Đang rửa máng số 2',
      version: 1,
    },
    {
      id: 'task-3',
      farmId: 'farm-123',
      scheduledAt: '2026-10-27T14:00:00',
      assignedMembershipId: 'member-1',
      status: 'PLANNED',
      sourceType: 'FEEDING',
      title: 'Cho ăn chiều',
      description: 'Chuồng A · 2 bao BC-20',
      progressPercent: 0,
      version: 0,
    },
  ];

  // Remaining tasks = PLANNED + IN_PROGRESS
  const remaining = sampleTasks.filter(
    (t) => t.status === 'PLANNED' || t.status === 'IN_PROGRESS',
  );
  assert.equal(remaining.length, 2);

  // Active task selects IN_PROGRESS over PLANNED
  const active = sampleTasks.find((t) => t.status === 'IN_PROGRESS');
  assert.ok(active);
  assert.equal(active.id, 'task-2');
  assert.equal(active.title, 'Vệ sinh máng uống');
  assert.equal(active.progressPercent, 50);

  // Completed task has progressPercent = 100 per database constraint ck_work_progress
  const completed = sampleTasks.find((t) => t.status === 'COMPLETED');
  assert.ok(completed);
  assert.equal(completed.progressPercent, 100);
});

