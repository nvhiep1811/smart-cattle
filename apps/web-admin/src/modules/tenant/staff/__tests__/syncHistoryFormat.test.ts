import assert from 'node:assert/strict';
import test from 'node:test';
import {
  formatSyncClockTime,
  groupSyncEventsByDay,
  syncEventPresentation,
} from '../syncHistoryFormat.ts';

test('syncEventPresentation maps all 5 event kinds and outbox counts to semantic label keys', () => {
  assert.deepEqual(syncEventPresentation('INITIAL_SYNC', 0), {
    labelKey: 'initial_sync',
    count: 0,
  });
  assert.deepEqual(syncEventPresentation('APP_OPEN', 0), {
    labelKey: 'app_open',
    count: 0,
  });
  assert.deepEqual(syncEventPresentation('ONLINE_RECOVERY', 0), {
    labelKey: 'online_recovery',
    count: 0,
  });
  assert.deepEqual(syncEventPresentation('OUTBOX_FLUSH', 3), {
    labelKey: 'outbox_flush_count',
    count: 3,
  });
  assert.deepEqual(syncEventPresentation('OUTBOX_FLUSH', 0), {
    labelKey: 'outbox_flush_generic',
    count: 0,
  });
  assert.deepEqual(syncEventPresentation('MANUAL_REFRESH', 0), {
    labelKey: 'manual_refresh',
    count: 0,
  });
});

test('groupSyncEventsByDay groups newest-first events into today, yesterday, and formatted dates', () => {
  const now = new Date('2026-12-01T12:30:00Z');
  const groups = groupSyncEventsByDay(
    [
      { id: '1', occurredAt: '2026-12-01T12:15:00Z' },
      { id: '2', occurredAt: '2026-12-01T08:00:00Z' },
      { id: '3', occurredAt: '2026-11-30T10:00:00Z' },
      { id: '4', occurredAt: '2026-11-25T09:00:00Z' },
    ],
    now,
  );
  assert.equal(groups.length, 3);
  assert.equal(groups[0].bucket, 'today');
  assert.equal(groups[0].items.length, 2);
  assert.equal(groups[1].bucket, 'yesterday');
  assert.equal(groups[1].items.length, 1);
  assert.equal(groups[2].bucket, 'date');
  assert.equal(groups[2].dayLabel, '25/11');
});

test('formatSyncClockTime returns HH:mm or em dash for invalid timestamps', () => {
  assert.match(formatSyncClockTime('2026-12-01T12:15:00Z'), /^\d{2}:\d{2}$/);
  assert.equal(formatSyncClockTime('not-a-date'), '—');
});
