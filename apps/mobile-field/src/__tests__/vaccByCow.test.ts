import assert from 'node:assert/strict';
import { test } from 'node:test';
import { vaccByCow } from '../features/tasks/utils/checkRun.ts';

const ev = (...kinds: string[]) => kinds.map((kind) => ({ kind }));

test('a catalogue vaccination (vial label, batch, each cow) is done cow by cow', () => {
  assert.equal(vaccByCow({ taskType: 'vacc', evidence: ev('cam', 'doc', 'cam') }), true);
});

test('a vaccination with evidence of its own stays step by step, as the server says', () => {
  assert.equal(vaccByCow({ taskType: 'vacc', evidence: ev('tag', 'doc', 'cam') }), false); // from before: ear tags typed
  assert.equal(vaccByCow({ taskType: 'vacc', evidence: ev('doc') }), false); // the owner's own
  assert.equal(vaccByCow({ taskType: 'vacc', evidence: [] }), false);
});

test('other work is never a vaccination run', () => {
  assert.equal(vaccByCow({ taskType: 'bath', evidence: ev('cam', 'cam') }), false);
});
