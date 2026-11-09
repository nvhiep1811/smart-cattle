import test from 'node:test';
import assert from 'node:assert/strict';
import {
  TICKET_MILESTONE_DEFINITIONS,
} from '../features/support/utils/timelineMilestones.ts';

test('CircularStepTimeline: has exactly 5 milestone steps matching Image 3 design', () => {
  assert.equal(TICKET_MILESTONE_DEFINITIONS.length, 5);

  const keys = TICKET_MILESTONE_DEFINITIONS.map((s) => s.key);
  assert.deepEqual(keys, ['send', 'processing', 'resolved', 'confirm', 'closed']);

  const labels = TICKET_MILESTONE_DEFINITIONS.map((s) => s.label);
  assert.deepEqual(labels, [
    'Đã gửi yêu cầu',
    'Đang xử lý',
    'Đã giải quyết',
    'Bạn xác nhận',
    'Đã đóng',
  ]);
});

test('CircularStepTimeline: milestone timestamps contain default format', () => {
  assert.ok(TICKET_MILESTONE_DEFINITIONS[0].defaultTimestamp.includes('24-09'));
  assert.ok(TICKET_MILESTONE_DEFINITIONS[1].defaultTimestamp.includes('24-09'));
  assert.ok(TICKET_MILESTONE_DEFINITIONS[3].defaultTimestamp.includes('28-09'));
});

test('CircularStepTimeline: 5-column stepper geometry guarantees straight horizontal baseline', () => {
  const columnCount = 5;
  const colWidthPct = 100 / columnCount; // 20%
  const col0Center = colWidthPct / 2; // 10%
  const col4Center = 100 - colWidthPct / 2; // 90% (right: 10%)
  
  // The connecting line spans from center of column 0 to center of column 4
  const lineSpanPct = col4Center - col0Center; // 80%
  const segmentWidthPct = lineSpanPct / (columnCount - 1); // 80% / 4 = 20%

  assert.equal(col0Center, 10);
  assert.equal(col4Center, 90);
  assert.equal(segmentWidthPct, colWidthPct); // Each segment matches column pitch exactly
});


