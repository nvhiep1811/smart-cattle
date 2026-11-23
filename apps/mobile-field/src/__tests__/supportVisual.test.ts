import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  when,
  clock,
  left,
  monthOf,
  stepDay,
  stepStamp,
  FIELD_CATEGORIES,
  STATUS_COLOR,
} from '../features/support/utils/timeFormat.ts';
import { colors } from '../theme/colors.ts';

test('when formats timestamps as "hôm nay HH:mm" for events occurring today', () => {
  const now = new Date(2026, 9, 26, 14, 30);
  const event = new Date(2026, 9, 26, 8, 15).toISOString();
  const formatted = when(event, now);
  assert.match(formatted, /^hôm nay \d{2}:\d{2}$/);
});

test('when formats timestamps as "hôm qua HH:mm" for events occurring yesterday', () => {
  const now = new Date(2026, 9, 26, 14, 30);
  const event = new Date(2026, 9, 25, 20, 10).toISOString();
  const formatted = when(event, now);
  assert.match(formatted, /^hôm qua \d{2}:\d{2}$/);
});

test('when formats timestamps as "DD-MM" for earlier events', () => {
  const now = new Date(2026, 9, 26, 14, 30);
  const event = new Date(2026, 9, 20, 10, 0).toISOString();
  const formatted = when(event, now);
  assert.match(formatted, /^\d{2}-\d{2}$/);
});

test('when returns empty string for null or undefined input', () => {
  assert.equal(when(null), '');
  assert.equal(when(undefined), '');
});

test('clock formats timestamp to HH:mm string', () => {
  const d = new Date(2026, 9, 26, 9, 5);
  const formatted = clock(d.toISOString());
  assert.equal(formatted, '09:05');
});

test('left returns "sắp tự đóng" when deadline is past or right now', () => {
  const now = Date.now();
  const pastIso = new Date(now - 1000).toISOString();
  assert.equal(left(pastIso, now), 'sắp tự đóng');
});

test('left returns "còn X ngày" when more than 24 hours remain', () => {
  const now = Date.now();
  const futureIso = new Date(now + 48 * 3600 * 1000).toISOString();
  assert.equal(left(futureIso, now), 'còn 2 ngày');
});

test('left returns "còn X giờ" when less than 24 hours remain', () => {
  const now = Date.now();
  const futureIso = new Date(now + 5 * 3600 * 1000).toISOString();
  assert.equal(left(futureIso, now), 'còn 5 giờ');
});

test('monthOf returns "Tháng M" format', () => {
  const iso = new Date(2026, 9, 15).toISOString(); // month index 9 is October (10)
  assert.equal(monthOf(iso), 'Tháng 10');
});

test('FIELD_CATEGORIES provides field-appropriate support categories', () => {
  assert.deepEqual(FIELD_CATEGORIES, ['TECHNICAL', 'ACCOUNT', 'OTHER']);
});

test('STATUS_COLOR correctly maps ticket lifecycle states to design tokens', () => {
  assert.equal(STATUS_COLOR.OPEN, colors.inkMuted);
  assert.equal(STATUS_COLOR.IN_PROGRESS, colors.brandInk);
  assert.equal(STATUS_COLOR.RESOLVED, colors.ink);
  assert.equal(STATUS_COLOR.CLOSED, colors.inkMuted);
});

test('timeline step stamps stay short enough for the narrow step columns', () => {
  const at = new Date(2026, 9, 29, 21, 29).toISOString();
  assert.equal(stepStamp(at), '21:29 29-10');
  assert.equal(stepDay(new Date(2026, 10, 1, 13, 16).toISOString()), '01-11');
  assert.equal(stepStamp(null), '');
});
