import assert from 'node:assert/strict';
import test from 'node:test';
import { createFeedback, forBoard, handOutBatch } from '../assignmentFeedback.ts';

const slot = 'case:1|08:30';
const date = '2026-12-17';

test('one board shares pending rows and errors between both views', () => {
  const initial = createFeedback('farm-A', date);
  const busy = forBoard(initial.scope, { key: slot, busy: true })(initial);
  const failed = forBoard(initial.scope, { key: slot, error: 'conflict' })(busy);
  const settled = forBoard(initial.scope, { key: slot, busy: false })(failed);
  assert.equal(initial.pending.size, 0);
  assert.equal(busy.pending.has(slot), true);
  assert.equal(settled.errors[slot], 'conflict');
  assert.equal(settled.pending.size, 0);
});

test('late errors, completion and bulk progress cannot overwrite another visit to the same slot', () => {
  const old = createFeedback('farm-A', date);
  for (const next of [
    createFeedback('farm-B', date),
    createFeedback('farm-A', '2026-12-18'),
    createFeedback('farm-A', date),
  ]) {
    const current = forBoard(next.scope, { key: slot, busy: true })(next);
    assert.equal(forBoard(old.scope, { key: slot, busy: false })(current), current);
    assert.equal(forBoard(old.scope, { key: slot, error: 'conflict' })(current), current);
    assert.equal(forBoard(old.scope, { bulk: { done: 1, of: 2 } })(current), current);
    assert.equal(current.pending.has(slot), true);
    assert.deepEqual(current.errors, {});
    assert.equal(current.bulk, null);
  }
});

test('navigating away stops the remaining assignments but does not undo the one in flight', async () => {
  const sent: number[] = [];
  let active = true;
  await handOutBatch(
    [1, 2],
    async (row) => {
      sent.push(row);
      active = false;
    },
    () => active,
    () => {},
  );
  assert.deepEqual(sent, [1]);
});

test('batch reports progress sequentially and clears it even on failure', async () => {
  const progress: unknown[] = [];
  const report = (value: unknown) => progress.push(value);
  await handOutBatch(
    [1, 2],
    async () => {},
    () => true,
    report,
  );
  assert.deepEqual(progress, [{ done: 0, of: 2 }, { done: 1, of: 2 }, { done: 2, of: 2 }, null]);
  await assert.rejects(
    handOutBatch(
      [1],
      async () => {
        throw new Error('unexpected');
      },
      () => true,
      report,
    ),
    /unexpected/,
  );
  assert.equal(progress.at(-1), null);
});
