import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { pouredOff, taskSteps } from '../features/tasks/utils/taskSteps.ts';

// Feeding as the server lists it: bags from the store, trough before, bags poured, trough after, leftovers (optional).
const feed = {
  taskType: 'feed',
  evidence: [
    { kind: 'num' as const, label: 'Nhận cám ở kho (bao)', optional: false },
    { kind: 'cam' as const, label: 'Ảnh máng trước khi đổ', optional: false },
    { kind: 'num' as const, label: 'Số bao đã đổ', optional: false },
    { kind: 'cam' as const, label: 'Ảnh máng sau khi đổ', optional: false },
    { kind: 'cam' as const, label: 'Ảnh máng thừa sau 2 giờ', optional: true },
  ],
  submitted: [] as { index: number; value: number | string | boolean | (number | string)[] }[],
};

describe('the steps of a task', () => {
  it('opens feeding one step at a time', () => {
    const fresh = taskSteps(feed);
    assert.deepEqual(
      fresh.steps.map((s) => s.state),
      ['active', 'locked', 'locked', 'locked', 'locked'],
    );
    assert.equal(fresh.steps[0].input, 'bags');

    const took = taskSteps({ ...feed, submitted: [{ index: 0, value: 4 }] });
    assert.deepEqual(
      took.steps.map((s) => s.state),
      ['done', 'active', 'locked', 'locked', 'locked'],
    );
    // A photo step counts once the server has a scanned photo bound to it (its value lists the photos).
    const shot = taskSteps({
      ...feed,
      submitted: [
        { index: 0, value: 4 },
        { index: 1, value: ['8750c424-08be-4f14-a830-cab5a8f3b299'] },
      ],
    });
    assert.equal(shot.steps[1].state, 'done');
    assert.equal(shot.steps[2].state, 'active');
    assert.equal(shot.current, 2);
  });

  it('is ready once every required step is done; optional ones never hold it back', () => {
    const photo = (index: number) => ({ index, value: [`photo-${index}`] });
    const almost = taskSteps({
      ...feed,
      submitted: [{ index: 0, value: 4 }, photo(1), { index: 2, value: 3.5 }],
    });
    assert.equal(almost.ready, false);
    assert.equal(almost.missing, 1);
    const all = taskSteps({
      ...feed,
      submitted: [{ index: 0, value: 4 }, photo(1), { index: 2, value: 3.5 }, photo(3)],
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
      taskType: 'headcount',
      evidence: [{ kind: 'num', label: 'Số đếm', optional: false }],
      submitted: [],
    });
    assert.equal(count.steps[0].blind, true);
    assert.equal(count.steps[0].input, 'number');
  });

  it('shows the ration on the bags poured and asks why when they differ', () => {
    const planned = { ...feed, rationBags: 3.5 };
    assert.equal(taskSteps(planned).steps[2].ration, 3.5);
    assert.equal(taskSteps(planned).steps[0].ration, undefined);
    const right = {
      ...planned,
      submitted: [
        { index: 0, value: 4 },
        { index: 2, value: 3.5 },
      ],
    };
    assert.equal(pouredOff(right), null);
    const more = {
      ...planned,
      submitted: [
        { index: 0, value: 4 },
        { index: 2, value: 4 },
      ],
    };
    assert.deepEqual(pouredOff(more), { ration: 3.5, poured: 4 });
    // No ration known (not from a lot's plan): nothing to explain.
    assert.equal(pouredOff({ ...more, rationBags: null }), null);
  });
});
