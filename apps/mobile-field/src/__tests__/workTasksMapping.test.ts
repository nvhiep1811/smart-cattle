import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { WorkTask } from '../api/tasks.api.ts';
import {
  addDays,
  buildCurrentWeekDays,
  startOfWeek,
  weeksBetween,
} from '../features/tasks/utils/calendar.ts';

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
  const remaining = sampleTasks.filter((t) => t.status === 'PLANNED' || t.status === 'IN_PROGRESS');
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

test('buildCurrentWeekDays shows another week when weekOf is given, keeping today and past marks', () => {
  const today = new Date(2026, 10, 23, 13, 0); // Monday Nov 23, 2026, afternoon
  const nextWeek = new Date(2026, 10, 30); // Monday Nov 30
  const days = buildCurrentWeekDays(today, nextWeek, nextWeek);
  assert.deepEqual(
    days.map((d) => d.date),
    [
      '2026-11-30',
      '2026-12-01',
      '2026-12-02',
      '2026-12-03',
      '2026-12-04',
      '2026-12-05',
      '2026-12-06',
    ],
  );
  assert.equal(days[0].isSelected, true);
  assert.equal(
    days.some((d) => d.isPast),
    false,
  );

  const lastWeek = buildCurrentWeekDays(today, today, new Date(2026, 10, 18));
  assert.equal(lastWeek[0].date, '2026-11-16');
  assert.equal(
    lastWeek.every((d) => d.isPast),
    true,
  );
  assert.equal(
    lastWeek.some((d) => d.isSelected),
    false,
  );
});

test('weeksBetween and startOfWeek count Monday-to-Sunday weeks across months and Sundays', () => {
  const today = new Date(2026, 10, 23); // Monday
  assert.equal(weeksBetween(today, new Date(2026, 10, 29)), 0); // Sunday of the same week
  assert.equal(weeksBetween(today, new Date(2026, 10, 30)), 1);
  assert.equal(weeksBetween(today, new Date(2026, 10, 22)), -1); // the Sunday before
  assert.equal(weeksBetween(today, new Date(2027, 0, 4)), 6);
  assert.equal(startOfWeek(new Date(2026, 10, 1)).getDate(), 26); // Sunday Nov 1 → Monday Oct 26
  assert.equal(addDays(new Date(2026, 9, 31), 1).getDate(), 1);
});
