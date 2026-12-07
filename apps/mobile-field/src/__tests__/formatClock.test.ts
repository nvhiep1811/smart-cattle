import { test } from 'node:test';
import assert from 'node:assert/strict';
import { formatClock } from '../utils/formatClock.ts';

test('formatClock keeps farm-local LocalDateTime wall-clock hours intact', () => {
  assert.equal(formatClock('2026-12-01T08:30:00'), '08:30');
  assert.equal(formatClock('2026-12-01T23:05:12'), '23:05');
});

test('formatClock converts UTC Instant timestamps into device local HH:mm', () => {
  const iso = '2026-12-01T01:30:00Z';
  const d = new Date(iso);
  const expected = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
  assert.equal(formatClock(iso), expected);
});

test('formatClock returns fallback for empty or invalid values', () => {
  assert.equal(formatClock(null, '08:00'), '08:00');
  assert.equal(formatClock(undefined), '');
});
