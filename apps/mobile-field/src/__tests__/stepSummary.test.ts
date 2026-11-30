import assert from 'node:assert/strict';
import { test } from 'node:test';
import { stepSummary } from '../features/tasks/utils/stepSummary.ts';

const feed = {
  taskType: 'feed',
  rationBags: 5,
  evidence: [
    { kind: 'cam' as const, label: 'Ảnh máng trước khi đổ', optional: false },
    { kind: 'trough' as const, label: 'Máng còn hay hết', optional: false },
    { kind: 'num' as const, label: 'Số bao đã đổ', optional: false },
    { kind: 'cam' as const, label: 'Ảnh các bao đã đổ', optional: false },
  ],
};

test('a feeding reads Máng, Ảnh máng, Số bao lấy, Ảnh bao; bags off the ration stand out', () => {
  const lines = stepSummary(
    { ...feed, submitted: [{ index: 0, value: ['a'] }, { index: 1, value: 'LEFT' }, { index: 2, value: 4 }, { index: 3, value: ['b', 'c'] }] },
    { 3: [{ uri: 'file://b', state: 'sent' }, { uri: 'file://c', state: 'sending' }] },
  );
  assert.deepEqual(lines.map((l) => l.label), ['Máng', 'Ảnh máng', 'Số bao lấy', 'Ảnh bao']);
  assert.equal(lines[0].value, 'Còn thức ăn');
  assert.deepEqual([lines[2].value, lines[2].tone], ['4 bao', 'warning']);
  assert.equal(lines[1].count, 1);
  assert.deepEqual([lines[3].count, lines[3].pending, lines[3].uris], [2, 1, ['file://b', 'file://c']]);
});

test('poured as the ration it reads plainly; a step not done says —', () => {
  const lines = stepSummary({ ...feed, submitted: [{ index: 2, value: 5 }] });
  assert.deepEqual([lines[2].value, lines[2].tone], ['5 bao', 'ink']);
  assert.deepEqual([lines[0].value, lines[0].tone], ['—', 'muted']);
  assert.equal(lines[1].count, 0);
});

test('other work keeps its steps in order with their own names', () => {
  const lines = stepSummary({
    taskType: 'vacc',
    evidence: [
      { kind: 'tag', label: 'Thẻ tai', optional: false },
      { kind: 'doc', label: 'Số lô thuốc', optional: false },
      { kind: 'cam', label: 'Ảnh tiêm', optional: false },
    ],
    submitted: [{ index: 0, value: ['BL-001', 'BL-002'] }, { index: 1, value: 'LMLM-2611' }],
  });
  assert.deepEqual(
    lines.map((l) => [l.label, l.value ?? l.count]),
    [['Thẻ tai', '2 thẻ'], ['Số lô thuốc', 'LMLM-2611'], ['Ảnh tiêm', 0]],
  );
});
