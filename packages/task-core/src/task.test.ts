import { test } from 'node:test';
import assert from 'node:assert/strict';
import { clockOffset, lateText, rollForward, type PhaseItem } from './index.ts';

const at = (hhmm: string) => `2026-11-29T${hhmm}:00`;
const item = (over: Partial<PhaseItem> = {}): PhaseItem => ({
  taskId: 't1',
  phase: 'UPCOMING',
  startsAt: at('16:00'),
  dueAt: at('16:30'),
  lateness: { kind: 'NONE', minutes: 0, charged: false, excused: false },
  ...over,
});
const ms = (iso: string) => new Date(iso).getTime();

test('offline, work not started moves on by the clock: upcoming, then due (started late), then overdue', () => {
  assert.equal(rollForward(item(), at('15:59')).phase, 'UPCOMING');
  const due = rollForward(item(), at('16:12'));
  assert.equal(due.phase, 'DUE');
  assert.deepEqual(due.lateness, { kind: 'START_LATE', minutes: 12, charged: false, excused: false });
  const over = rollForward(item(), at('17:15'));
  assert.equal(over.lateness.kind, 'OVERDUE');
  assert.equal(over.lateness.minutes, 45);
});

test('offline, phases people make are never guessed: started, handed in or done work keeps its phase', () => {
  for (const phase of ['IN_PROGRESS', 'SUBMITTED', 'RETURNED', 'BLOCKED', 'DONE', 'CANCELLED'] as const) {
    const kept = rollForward(item({ phase }), at('16:10'));
    assert.equal(kept.phase, phase);
  }
  // Open work still turns overdue by the clock; handed-in or finished work does not.
  assert.equal(rollForward(item({ phase: 'IN_PROGRESS' }), at('17:00')).lateness.kind, 'OVERDUE');
  assert.equal(rollForward(item({ phase: 'SUBMITTED' }), at('17:00')).lateness.kind, 'NONE');
  // The server's charge stands as it said it.
  const charged = { kind: 'OVERDUE' as const, minutes: 40, charged: true, excused: false };
  assert.deepEqual(rollForward(item({ phase: 'DONE', lateness: charged }), at('20:00')).lateness, charged);
});

test("the phone's clock is set right by the server's time", () => {
  // The phone runs 7 minutes fast: its 16:17 is the server's 16:10.
  const offset = clockOffset(at('16:00'), ms(at('16:07')));
  assert.equal(offset, -7 * 60_000);
});

test('"Trễ" only for late work that costs points; a late start is told plainly; an excuse is said', () => {
  assert.equal(lateText({ kind: 'OVERDUE', minutes: 45, charged: true, excused: false })?.tone, 'danger');
  assert.match(lateText({ kind: 'OVERDUE', minutes: 45, charged: true, excused: false })!.text, /45/);
  assert.equal(lateText({ kind: 'START_LATE', minutes: 15, charged: false, excused: false })?.tone, 'warning');
  assert.equal(lateText({ kind: 'OVERDUE', minutes: 45, charged: true, excused: true })?.tone, 'neutral');
  assert.equal(lateText({ kind: 'NONE', minutes: 0, charged: false, excused: false }), null);
});
