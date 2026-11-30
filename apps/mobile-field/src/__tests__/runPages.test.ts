import assert from 'node:assert/strict';
import test from 'node:test';
import { pageCount, runPages, taskSteps } from '../features/tasks/utils/taskSteps.ts';

const water = {
  taskType: 'water',
  evidence: [
    { kind: 'cam' as const, label: 'Ảnh máng trước khi châm', optional: false },
    { kind: 'trough' as const, label: 'Máng còn nước hay hết', optional: false },
    { kind: 'cam' as const, label: 'Ảnh máng sau khi châm', optional: false },
  ],
  submitted: [],
};

test('a trough choice after a photo is answered on the photo screen: two screens, not three', () => {
  const { pages, choiceOf } = runPages(taskSteps(water).steps);
  assert.deepEqual(
    pages.map((p) => p.index),
    [0, 2],
  );
  assert.equal(choiceOf.get(0)?.index, 1);
  assert.equal(choiceOf.has(2), false);
});

test('a trough choice with no photo before it stays a screen of its own', () => {
  const alone = { ...water, evidence: [water.evidence[1], water.evidence[0]] };
  const { pages, choiceOf } = runPages(taskSteps(alone).steps);
  assert.deepEqual(
    pages.map((p) => p.index),
    [0, 1],
  );
  assert.equal(choiceOf.size, 0);
});

test("the task screen counts the run's screens: Máng nước is two, done once the photo and the choice are in", () => {
  const sent = (index: number, value: unknown) => ({ index, value }) as never;
  assert.deepEqual(pageCount(taskSteps(water).steps), { done: 0, total: 2 });
  assert.deepEqual(pageCount(taskSteps({ ...water, submitted: [sent(0, ['a'])] }).steps), {
    done: 0,
    total: 2,
  });
  assert.deepEqual(
    pageCount(taskSteps({ ...water, submitted: [sent(0, ['a']), sent(1, 'EMPTY')] }).steps),
    { done: 1, total: 2 },
  );
});
