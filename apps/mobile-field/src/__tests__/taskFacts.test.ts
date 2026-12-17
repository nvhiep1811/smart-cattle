import assert from 'node:assert/strict';
import { test } from 'node:test';
import { taskFacts } from '../features/tasks/utils/taskFacts.ts';

test('a feeding splits into one fact a line, the lot keeping its own dot', () => {
  assert.deepEqual(
    taskFacts(
      'Chuồng A · Brahman lai · 20/11 · 5 con · Cám hỗn hợp tăng trọng · 1 bao/con',
      'Cho ăn sáng',
      'feed',
    ),
    {
      place: 'Chuồng A',
      facts: [
        { label: 'Lô', value: 'Brahman lai · 20/11' },
        { label: 'Số con', value: '5 con' },
        { label: 'Thức ăn', value: 'Cám hỗn hợp tăng trọng' },
        { label: 'Định mức', value: '1 bao/con' },
      ],
    },
  );
});

test('a vaccine names its vaccine without saying vắc-xin twice, and its dose', () => {
  const { facts } = taskFacts(
    'Chuồng A · Brahman lai · 20/11 · 5 con · Vắc-xin LMLM · 1 liều/con',
    'Tiêm LMLM',
    'vacc',
  );
  assert.deepEqual(facts.slice(2), [
    { label: 'Vắc-xin', value: 'LMLM' },
    { label: 'Liều', value: '1 liều/con' },
  ]);
});

test('a lot over two barns keeps both as the place', () => {
  const r = taskFacts('Chuồng A, Chuồng B · Lô thử bán · 9 con', 'Kiểm tra đàn', 'herdcheck');
  assert.equal(r.place, 'Chuồng A, Chuồng B');
  assert.deepEqual(r.facts, [
    { label: 'Lô', value: 'Lô thử bán' },
    { label: 'Số con', value: '9 con' },
  ]);
});

test("an owner's own text stays whole as a note; no barn means the farm", () => {
  assert.deepEqual(taskFacts('Sửa vòi nước bị rò', 'Sửa vòi', 'repair'), {
    place: 'Tại trại',
    facts: [{ label: 'Ghi chú', value: 'Sửa vòi nước bị rò' }],
  });
  assert.deepEqual(taskFacts(null, 'Dọn kho', null), { place: 'Tại trại', facts: [] });
});

test('cows listed by their tags are left to the work', () => {
  const { facts } = taskFacts('Chuồng A · BL-001, BL-002', 'Cân bò', 'weigh', ['BL-001', 'BL-002']);
  assert.deepEqual(facts, []);
});
