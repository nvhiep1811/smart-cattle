import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  DRAFT_MAX_AGE_MS,
  draftExpired,
  draftUsable,
  emptyDraft,
  mergeValues,
  shouldPruneDraft,
  toSend,
  validDraftValue,
  type DraftSpec,
  type StepDraft,
} from '../features/tasks/utils/stepDraft.ts';
import { parseEvidence } from '../features/tasks/utils/taxonomy.ts';
import { swipeDecision } from '../utils/swipeStep.ts';

const NOW_ISO = '2026-11-29T08:00:00.000Z';
const NOW_MS = Date.parse(NOW_ISO);

const feedSpec: DraftSpec = {
  workTaskId: 'task-feed-1',
  evidence: [
    { kind: 'cam', label: 'Ảnh máng trước khi đổ', optional: false },
    { kind: 'trough', label: 'Máng còn hay hết', optional: false },
    { kind: 'num', label: 'Số bao đã đổ', optional: false },
    { kind: 'cam', label: 'Ảnh các bao đã đổ', optional: false },
  ],
  submitted: [],
  review: { state: 'OPEN', handedInAt: null },
};

test('draftUsable accepts open or returned work when baseHandedInAt matches and draft is not expired', () => {
  const draft = emptyDraft('task-feed-1', feedSpec, 1, NOW_ISO);
  assert.equal(draftUsable(draft, feedSpec, 'PLANNED', NOW_MS), true);
  assert.equal(draftUsable(draft, feedSpec, 'IN_PROGRESS', NOW_MS), true);

  const returnedSpec: DraftSpec = {
    ...feedSpec,
    review: { state: 'RETURNED', handedInAt: '2026-11-29T07:30:00' },
  };
  const redoDraft = emptyDraft('task-feed-1', returnedSpec, 0, NOW_ISO);
  assert.equal(redoDraft.baseHandedInAt, '2026-11-29T07:30:00');
  assert.equal(draftUsable(redoDraft, returnedSpec, 'IN_PROGRESS', NOW_MS), true);
});

test('draftUsable rejects handed-in, accepted, completed, stale baseHandedInAt, or expired (>7d) drafts', () => {
  const draft = emptyDraft('task-feed-1', feedSpec, 0, NOW_ISO);
  assert.equal(draftUsable(null, feedSpec, 'IN_PROGRESS', NOW_MS), false);
  assert.equal(draftUsable(draft, feedSpec, 'COMPLETED', NOW_MS), false);
  assert.equal(draftUsable(draft, feedSpec, 'CANCELLED', NOW_MS), false);
  assert.equal(
    draftUsable(
      draft,
      { ...feedSpec, review: { state: 'SUBMITTED', handedInAt: '2026-11-29T09:00:00' } },
      'IN_PROGRESS',
      NOW_MS,
    ),
    false,
  );
  assert.equal(
    draftUsable(
      draft,
      { ...feedSpec, review: { state: 'ACCEPTED', handedInAt: '2026-11-29T09:00:00' } },
      'IN_PROGRESS',
      NOW_MS,
    ),
    false,
  );
  // Handed in on another device and returned: handedInAt moved on, so the old draft must be dropped.
  assert.equal(
    draftUsable(
      draft,
      { ...feedSpec, review: { state: 'RETURNED', handedInAt: '2026-11-29T09:15:00' } },
      'IN_PROGRESS',
      NOW_MS,
    ),
    false,
  );
  assert.equal(
    draftUsable({ ...draft, taskId: 'other-task' }, feedSpec, 'IN_PROGRESS', NOW_MS),
    false,
  );
  // Draft older than 7 days is rejected.
  assert.equal(draftUsable(draft, feedSpec, 'IN_PROGRESS', NOW_MS + DRAFT_MAX_AGE_MS + 1), false);
});

test('draftExpired and shouldPruneDraft drop drafts that are missing, older than 7 days, or not open for this worker', () => {
  const fresh = emptyDraft('t-open', feedSpec, 0, NOW_ISO);
  const old = emptyDraft(
    't-old',
    feedSpec,
    0,
    new Date(NOW_MS - DRAFT_MAX_AGE_MS - 1000).toISOString(),
  );
  const openIds = new Set(['t-open', 't-old']);

  assert.equal(draftExpired(fresh, NOW_MS), false);
  assert.equal(draftExpired(old, NOW_MS), true);
  assert.equal(draftExpired({ savedAt: 'not-a-date' }, NOW_MS), true);

  assert.equal(shouldPruneDraft('t-open', fresh, openIds, NOW_MS), false);
  assert.equal(shouldPruneDraft('t-old', old, openIds, NOW_MS), true);
  assert.equal(shouldPruneDraft('t-cancelled-or-reassigned', fresh, openIds, NOW_MS), true);
  assert.equal(shouldPruneDraft('t-open', null, openIds, NOW_MS), true);
});

test('mergeValues overlays draft values onto submitted values and never lets false hide a server true', () => {
  const draft: StepDraft = {
    ...emptyDraft('task-feed-1', feedSpec, 1, NOW_ISO),
    values: { 1: 'EMPTY', 2: 4, 3: false },
  };
  const merged = mergeValues(draft, [
    { index: 0, value: ['att-1'] },
    { index: 1, value: 'LEFT' },
    { index: 3, value: true },
  ]);
  assert.deepEqual(merged, {
    0: ['att-1'],
    1: 'EMPTY',
    2: 4,
    3: true,
  });
  assert.deepEqual(mergeValues(null, [{ index: 1, value: 'LEFT' }]), { 1: 'LEFT' });
});

test('validDraftValue delegates to parseEvidence and also supports array tags', () => {
  assert.equal(validDraftValue('trough', 'LEFT'), parseEvidence('trough', 'LEFT'));
  assert.equal(validDraftValue('trough', 'BAD'), null);
  assert.equal(validDraftValue('temp', '38,5'), parseEvidence('temp', '38,5'));
  assert.equal(validDraftValue('temp', 29), parseEvidence('temp', '29'));
  assert.equal(validDraftValue('ok', true), parseEvidence('ok', true));
  assert.equal(validDraftValue('ok', false), null);
  assert.deepEqual(validDraftValue('tag', ['SC-01', ' SC-02 ', '']), ['SC-01', 'SC-02']);
  assert.equal(validDraftValue('num', ['1']), null);
});

test('toSend keeps only valid typed evidence values that differ from server submitted', () => {
  const spec: DraftSpec = {
    workTaskId: 'task-step-1',
    evidence: [
      { kind: 'cam', label: 'Ảnh chuồng', optional: false },
      { kind: 'trough', label: 'Máng', optional: false },
      { kind: 'num', label: 'Số bao', optional: false },
      { kind: 'temp', label: 'Nhiệt độ', optional: false },
      { kind: 'doc', label: 'Ghi chú', optional: true },
      { kind: 'ok', label: 'Xác nhận', optional: false },
      { kind: 'tag', label: 'Thẻ tai', optional: false },
    ],
    submitted: [
      { index: 1, value: 'LEFT' },
      { index: 2, value: 5 },
      { index: 6, value: ['SC-01', 'SC-02'] },
    ],
  };

  const draft: StepDraft = {
    ...emptyDraft('task-step-1', spec, 2, NOW_ISO),
    values: {
      0: ['ignored-photo'],
      1: 'LEFT',
      2: 4,
      3: '38,5',
      4: '   ',
      5: false,
      6: 'SC-01, SC-02',
    },
  };

  assert.deepEqual(toSend(draft, spec), [
    { index: 2, value: 4 },
    { index: 3, value: 38.5 },
  ]);

  const partial: StepDraft = {
    ...emptyDraft('task-step-1', spec, 3, NOW_ISO),
    values: {
      3: '3',
      4: 'Máng sạch',
      5: true,
      6: 'SC-01, SC-03',
    },
  };
  assert.deepEqual(toSend(partial, spec), [
    { index: 4, value: 'Máng sạch' },
    { index: 5, value: true },
    { index: 6, value: ['SC-01', 'SC-03'] },
  ]);
});

test('swipeDecision honours 25% width or >600 velocity and blocks disallowed directions', () => {
  const width = 400;
  assert.equal(swipeDecision(-80, -200, width, true, true), 0);
  assert.equal(swipeDecision(80, 200, width, true, true), 0);

  assert.equal(swipeDecision(110, 100, width, true, false), -1);
  assert.equal(swipeDecision(30, 650, width, true, false), -1);
  assert.equal(swipeDecision(150, 800, width, false, true), 0);

  assert.equal(swipeDecision(-110, -100, width, false, true), 1);
  assert.equal(swipeDecision(-30, -650, width, false, true), 1);
  assert.equal(swipeDecision(-150, -800, width, true, false), 0);
});
