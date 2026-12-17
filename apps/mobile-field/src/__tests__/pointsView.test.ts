import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  describePointLine,
  filterPointLines,
  formatDelayMinutes,
  formatMonthLabel,
  monthPointsView,
  shiftMonth,
  summarizePoints,
  type RawPointLine,
} from '../features/profile/utils/pointsView.ts';

const base = (overrides: Partial<RawPointLine>): RawPointLine => ({
  id: 'p1',
  kind: 'LATE_NORMAL',
  points: -1,
  reason: 'Việc quá hạn',
  workTaskId: 't1',
  taskTitle: 'Cho ăn sáng · Chuồng A',
  cattleCode: null,
  day: '2026-12-01',
  at: '2026-12-01T02:00:00Z',
  reversesId: null,
  dueAt: '2026-12-01T08:30:00',
  handedInAt: null,
  taskStatus: 'IN_PROGRESS',
  taskDescription: 'Chuồng A · 12 con',
  ...overrides,
});

describe('worker points user-facing view helpers', () => {
  it('withholds the score until the API confirms a record for the member', () => {
    assert.deepEqual(monthPointsView(undefined, false, 'fetching'), {
      status: 'loading',
      total: null,
    });
    assert.deepEqual(monthPointsView(undefined, false, 'paused'), {
      status: 'offline',
      total: null,
    });
    assert.deepEqual(monthPointsView(undefined, true, 'idle'), {
      status: 'unavailable',
      total: null,
    });
    assert.deepEqual(monthPointsView(null, false, 'idle'), { status: 'unavailable', total: null });
    assert.deepEqual(monthPointsView({ total: 0 }, false, 'idle'), { status: 'ready', total: 0 });
  });

  it('keeps confirmed points visible when a refresh fails or is waiting for connectivity', () => {
    assert.deepEqual(monthPointsView({ total: -3 }, true, 'idle'), { status: 'cached', total: -3 });
    assert.deepEqual(monthPointsView({ total: 2 }, false, 'paused'), {
      status: 'cached',
      total: 2,
    });
  });
  it('formats delay minutes into natural Vietnamese durations', () => {
    assert.equal(formatDelayMinutes(0), null);
    assert.equal(formatDelayMinutes(42), 'trễ 42 phút');
    assert.equal(formatDelayMinutes(60), 'trễ 1 giờ');
    assert.equal(formatDelayMinutes(135), 'trễ 2 giờ 15 phút');
    assert.equal(formatDelayMinutes(1500), 'trễ 1 ngày 1 giờ');
  });

  it('summarizes earned, deducted, net total, and active overdue count excluding excused tasks', () => {
    const lines: RawPointLine[] = [
      base({
        id: 'p-excuse',
        kind: 'LATE_EXCUSED',
        points: 1,
        reversesId: 'p-late-1',
        reason: 'Miễn tính trễ: Mưa bão',
      }),
      base({
        id: 'p-late-1',
        kind: 'LATE_NORMAL',
        points: -1,
        workTaskId: 't1',
        taskTitle: 'Máng nước',
      }),
      base({
        id: 'p-late-2',
        kind: 'LATE_URGENT',
        points: -2,
        workTaskId: 't2',
        taskTitle: 'Kiểm tra bò sốt',
      }),
      base({
        id: 'p-ok',
        kind: 'READINGS_OK',
        points: 1,
        workTaskId: 't3',
        taskTitle: 'Cập nhật thông số',
        cattleCode: 'BL-004',
      }),
    ];

    const summary = summarizePoints(lines);
    assert.equal(summary.total, -1);
    assert.equal(summary.earned, 2);
    assert.equal(summary.deducted, -3);
    // p-late-1 was reversed by p-excuse -> only p-late-2 counts as active overdue!
    assert.equal(summary.overdueCount, 1);
    assert.equal(summary.reversedIds.has('p-late-1'), true);
    assert.equal(summary.reversedIds.has('p-late-2'), false);
  });

  it('describes overdue unsubmitted vs submitted-late tasks clearly in Vietnamese', () => {
    const notSubmitted = describePointLine(
      base({
        id: 'p1',
        kind: 'LATE_NORMAL',
        taskTitle: 'Cho ăn sáng · Chuồng A',
        dueAt: '2026-12-01T08:30:00',
        handedInAt: null,
        taskStatus: 'PLANNED',
      }),
      new Set(),
    );
    assert.equal(notSubmitted.title, 'Cho ăn sáng');
    assert.equal(notSubmitted.context, 'Chuồng A');
    assert.match(notSubmitted.explanation, /Hạn 08:30/);
    assert.match(notSubmitted.explanation, /Chưa nộp/);
    assert.equal(notSubmitted.reversed, false);

    const lateSubmit = describePointLine(
      base({
        id: 'p2',
        kind: 'LATE_URGENT',
        points: -2,
        taskTitle: 'Kiểm tra lại bò ốm',
        cattleCode: 'BL-009',
        dueAt: '2026-12-01T08:30:00',
        handedInAt: '2026-12-01T09:12:00',
        taskStatus: 'COMPLETED',
        taskDescription: null,
      }),
      new Set(),
    );
    assert.equal(lateSubmit.title, 'Kiểm tra lại bò ốm');
    assert.equal(lateSubmit.context, 'Bò BL-009');
    assert.match(lateSubmit.explanation, /Việc khẩn nộp sau hạn/);
    assert.match(lateSubmit.explanation, /08:30/);
    assert.match(lateSubmit.explanation, /09:12/);
    assert.match(lateSubmit.explanation, /trễ 42 phút/);
  });

  it('marks reversed charges and explains excused/bonus entries naturally', () => {
    const excusedCharge = describePointLine(
      base({ id: 'p-old', kind: 'LATE_NORMAL', points: -1 }),
      new Set(['p-old']),
    );
    assert.equal(excusedCharge.reversed, true);

    const reversal = describePointLine(
      base({
        id: 'p-rev',
        kind: 'LATE_EXCUSED',
        points: 1,
        reason: 'Miễn tính trễ: Mưa bão',
        reversesId: 'p-old',
      }),
      new Set(['p-old']),
    );
    assert.match(reversal.explanation, /Hoàn điểm/);
    assert.match(reversal.explanation, /Mưa bão/);

    const heldWrong = describePointLine(
      base({
        id: 'p-hw',
        kind: 'HELD_WRONG',
        points: -2,
        taskTitle: 'Cập nhật thông số',
        cattleCode: 'BL-012',
        reason: 'Không gửi phiếu khẩn, chủ trại không đồng ý',
      }),
      new Set(),
    );
    assert.match(heldWrong.explanation, /báo khẩn/);
  });

  it('filters lines by all, minus, and plus and shifts YYYY-MM months safely across year boundaries', () => {
    const lines = [
      base({ id: 'a', points: -1 }),
      base({ id: 'b', points: 2 }),
      base({ id: 'c', points: -2 }),
    ];
    assert.equal(filterPointLines(lines, 'all').length, 3);
    assert.deepEqual(
      filterPointLines(lines, 'minus').map((x) => x.id),
      ['a', 'c'],
    );
    assert.deepEqual(
      filterPointLines(lines, 'plus').map((x) => x.id),
      ['b'],
    );

    assert.equal(shiftMonth('2026-01', -1), '2025-12');
    assert.equal(shiftMonth('2026-12', 1), '2027-01');
  });

  it('produces clean natural English labels and explanations when locale is en', () => {
    assert.equal(formatDelayMinutes(42, 'en'), '42 min late');
    assert.equal(formatMonthLabel('2026-12', 'en', new Date('2026-12-01')), 'December');
    assert.equal(formatMonthLabel('2025-11', 'en', new Date('2026-12-01')), 'November 2025');

    const enLine = describePointLine(
      base({
        kind: 'LATE_NORMAL',
        cattleCode: 'BL-007',
        dueAt: '2026-12-01T08:30:00',
        handedInAt: '2026-12-01T09:12:00',
      }),
      new Set(),
      'en',
    );
    assert.match(enLine.context ?? '', /Cow BL-007/);
    assert.match(enLine.explanation, /Submitted late/);
    assert.match(enLine.explanation, /42 min late/);
  });

  it('describes OTHER_WORK_OK cleanly in VI and EN', () => {
    const raw = base({
      kind: 'OTHER_WORK_OK',
      points: 1,
      reason: 'Chủ trại duyệt việc khác',
      taskTitle: 'Việc khác · Chuồng A',
      dueAt: null,
      handedInAt: null,
    });
    const vi = describePointLine(raw, new Set(), 'vi');
    assert.equal(vi.dayLabel, '01/12');
    assert.equal(vi.title, 'Việc khác');
    assert.equal(vi.context, 'Chuồng A');
    assert.equal(vi.explanation, 'Chủ trại đã duyệt việc khác');

    const en = describePointLine(raw, new Set(), 'en');
    assert.equal(en.dayLabel, '12/01');
    assert.equal(en.explanation, 'Owner approved extra field work');
  });
});
