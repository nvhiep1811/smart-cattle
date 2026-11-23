import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import type { TaskCatalog, TaskSpec } from '../api/acceptance.api.ts';
import { describeTask, evidenceProgress, parseEvidence } from '../features/tasks/utils/taxonomy.ts';

// A slice of GET /task-types: the server is the one source of the taxonomy.
const catalog: TaskCatalog = {
  groups: [
    { key: 'care', name: 'Chăm sóc', color: '#0f766e' },
    { key: 'vet', name: 'Thú y', color: '#2563eb' },
    { key: 'site', name: 'Cơ sở & việc lẻ', color: '#64748b' },
  ],
  types: [
    {
      key: 'feed',
      group: 'care',
      name: 'Cho ăn',
      target: 'Chuồng',
      reviewLevel: 'auto',
      evidence: [
        { kind: 'kg', label: 'Số kg thực tế', optional: false },
        { kind: 'cam', label: 'Ảnh máng', optional: false },
      ],
    },
    {
      key: 'vacc',
      group: 'vet',
      name: 'Tiêm phòng',
      target: 'Lô / con',
      reviewLevel: 'verify',
      evidence: [
        { kind: 'tag', label: 'Thẻ tai', optional: false },
        { kind: 'doc', label: 'Số lô thuốc', optional: false },
      ],
    },
    {
      key: 'other',
      group: 'site',
      name: 'Việc khác',
      target: 'Khu vực',
      reviewLevel: 'light',
      evidence: [{ kind: 'cam', label: 'Ảnh', optional: false }],
    },
  ],
  evidenceKinds: ['cam', 'vid', 'doc', 'num', 'kg', 'temp', 'tag', 'ok'],
  reviewLevels: ['auto', 'light', 'verify', 'strict'],
};

const spec = (over: Partial<TaskSpec> = {}): TaskSpec => ({
  workTaskId: 't1',
  taskType: 'feed',
  reviewLevel: 'auto',
  evidence: [
    { kind: 'kg', label: 'Số kg thực tế', optional: false },
    { kind: 'cam', label: 'Ảnh máng', optional: false },
  ],
  submitted: [],
  requiredDone: 0,
  requiredTotal: 2,
  ...over,
});

describe('a task described from the shared taxonomy', () => {
  it('takes type, group and evidence from the task spec', () => {
    const d = describeTask('STANDALONE', spec(), catalog);
    assert.equal(d.taskTypeKey, 'feed');
    assert.equal(d.groupKey, 'care');
    assert.equal(d.typeName, 'Cho ăn');
    assert.deepEqual(
      d.evidenceActions.map((a) => a.kind),
      ['kg', 'cam'],
    );
  });

  it('falls back to the source type when a task has no spec', () => {
    const d = describeTask('VACCINATION', undefined, catalog);
    assert.equal(d.taskTypeKey, 'vacc');
    assert.equal(d.groupKey, 'vet');
    assert.deepEqual(
      d.evidenceActions.map((a) => a.kind),
      ['tag', 'doc'],
    );
    assert.equal(describeTask('STANDALONE', undefined, catalog).taskTypeKey, 'other');
  });

  it('still names the task before the taxonomy has loaded', () => {
    const d = describeTask('FEEDING', undefined, undefined);
    assert.equal(d.taskTypeKey, 'feed');
    assert.equal(d.groupKey, 'site');
    assert.deepEqual(d.evidenceActions, []);
  });
});

describe('evidence a worker types in', () => {
  it('reads numbers with a comma and keeps temperatures in range', () => {
    assert.equal(parseEvidence('kg', '16,5'), 16.5);
    assert.equal(parseEvidence('temp', '39.2'), 39.2);
    assert.equal(parseEvidence('temp', '52'), null);
    assert.equal(parseEvidence('num', 'nhiều'), null);
  });

  it('splits ear tags and trims notes', () => {
    assert.deepEqual(parseEvidence('tag', 'A-01, A-02  A-03'), ['A-01', 'A-02', 'A-03']);
    assert.equal(parseEvidence('doc', '  Lô thuốc 2410  '), 'Lô thuốc 2410');
    assert.equal(parseEvidence('doc', '   '), null);
    assert.equal(parseEvidence('ok', true), true);
    assert.equal(parseEvidence('ok', false), null);
  });

  it('is ready when every required typed item has a value; photos come with upload', () => {
    const s = spec();
    assert.deepEqual(evidenceProgress(s, {}), { done: 0, total: 2, ready: false, typedMissing: 1 });
    assert.deepEqual(evidenceProgress(s, { 0: 16.5 }), {
      done: 1,
      total: 2,
      ready: true,
      typedMissing: 0,
    });
    assert.deepEqual(evidenceProgress(spec({ submitted: [{ index: 0, value: 12 }] }), {}), {
      done: 1,
      total: 2,
      ready: true,
      typedMissing: 0,
    });
  });
});
