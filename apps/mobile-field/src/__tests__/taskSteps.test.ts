import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { taskSteps } from '../features/tasks/utils/taskSteps.ts';

// Feeding as the server lists it: bags from the store, trough before, bags poured, trough after, leftovers (optional).
const feed = {
  taskType: 'feed',
  evidence: [
    { kind: 'cam' as const, label: 'Ảnh máng trước khi đổ', optional: false },
    { kind: 'trough' as const, label: 'Máng còn hay hết', optional: false },
    { kind: 'num' as const, label: 'Số bao đã đổ', optional: false },
    { kind: 'cam' as const, label: 'Ảnh các bao đã đổ', optional: false },
  ],
  submitted: [] as { index: number; value: number | string | boolean | (number | string)[] }[],
};

describe('the steps of a task', () => {
  it('opens feeding one step at a time: the trough, Còn or Hết, the bags, their photos', () => {
    const fresh = taskSteps(feed);
    assert.deepEqual(
      fresh.steps.map((s) => s.state),
      ['active', 'locked', 'locked', 'locked'],
    );
    assert.equal(fresh.steps[0].input, 'photo');
    assert.equal(fresh.steps[1].input, 'trough');
    assert.equal(fresh.steps[2].input, 'bags');

    // A photo step counts once the server has a scanned photo bound to it (its value lists the photos).
    const shot = taskSteps({
      ...feed,
      submitted: [{ index: 0, value: ['8750c424-08be-4f14-a830-cab5a8f3b299'] }],
    });
    assert.equal(shot.steps[0].state, 'done');
    assert.equal(shot.steps[1].state, 'active');
    assert.equal(shot.current, 1);
  });

  it('is ready once every required step is done', () => {
    const photo = (index: number) => ({ index, value: [`photo-${index}`] });
    const almost = taskSteps({
      ...feed,
      submitted: [photo(0), { index: 1, value: 'EMPTY' }, { index: 2, value: 5 }],
    });
    assert.equal(almost.ready, false);
    assert.equal(almost.missing, 1);
    const all = taskSteps({
      ...feed,
      submitted: [photo(0), { index: 1, value: 'EMPTY' }, { index: 2, value: 5 }, photo(3)],
    });
    assert.equal(all.ready, true);
    assert.equal(all.doneRequired, 4);
    assert.equal(all.totalRequired, 4);
  });

  it('lets other work be done in any order', () => {
    const repair = taskSteps({
      taskType: 'exam',
      evidence: [
        { kind: 'doc', label: 'Triệu chứng', optional: false },
        { kind: 'cam', label: 'Ảnh', optional: false },
      ],
      submitted: [],
    });
    assert.deepEqual(
      repair.steps.map((s) => s.state),
      ['active', 'todo'],
    );
  });

  it('leaves video out until it can be recorded and marks counts made without the system number', () => {
    const vacc = taskSteps({
      taskType: 'vacc',
      evidence: [
        { kind: 'tag', label: 'Thẻ tai', optional: false },
        { kind: 'vid', label: 'Video', optional: false },
      ],
      submitted: [{ index: 0, value: ['C-01'] }],
    });
    assert.equal(vacc.ready, true);
    assert.equal(vacc.steps[1].input, 'video');
    const count = taskSteps({
      taskType: 'stockcount',
      evidence: [{ kind: 'num', label: 'Số đếm', optional: false }],
      submitted: [],
    });
    assert.equal(count.steps[0].blind, true);
    assert.equal(count.steps[0].input, 'number');
  });

  it('shows the bags suggested on the bags poured', () => {
    const planned = { ...feed, rationBags: 5 };
    assert.equal(taskSteps(planned).steps[2].ration, 5);
    assert.equal(taskSteps(planned).steps[0].ration, undefined);
  });
});
