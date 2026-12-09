import test from 'node:test';
import assert from 'node:assert/strict';
import type { TaskSpec } from '../api/acceptance.api.ts';
import { indexTaskSpecs } from '../features/tasks/utils/taskSpecs.ts';

function openSpec(id: string, planDate: string | null = null): TaskSpec {
  return {
    workTaskId: id,
    taskType: 'FEEDING',
    reviewLevel: 'auto',
    evidence: [],
    submitted: [],
    requiredDone: 0,
    requiredTotal: 0,
    planDate,
  };
}

test('a null task spec in an older batch does not hide other tasks or crash Home', () => {
  const old = openSpec('feed-1');
  const updated = openSpec('feed-1', '2026-12-09');
  const another = openSpec('feed-2');
  const indexed = indexTaskSpecs([null, old], [updated, null, another]);
  assert.deepEqual([...indexed.values()], [updated, another]);
});
