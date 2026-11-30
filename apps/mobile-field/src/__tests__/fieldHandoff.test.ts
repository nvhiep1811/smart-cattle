import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  formatAnswerTimestamps,
  mergeConversationTimeline,
  planFieldHandoff,
  readItemLink,
  readListDestination,
  toApiScreenContext,
} from '../features/assistant/utils/fieldHandoff.ts';

test('toApiScreenContext keeps only verified UUIDs and returns undefined when empty', () => {
  assert.equal(toApiScreenContext(null), undefined);
  assert.equal(toApiScreenContext({ cattleCode: 'BL-003', barnName: 'Chuồng A' }), undefined);
  assert.deepEqual(
    toApiScreenContext({
      cattleId: 'c-1',
      cattleCode: 'BL-003',
      barnId: 'b-1',
      barnName: 'Chuồng A',
    }),
    { cattleId: 'c-1', barnId: 'b-1' },
  );
});

test('planFieldHandoff leaves read and advice questions untouched (returns null)', () => {
  assert.equal(planFieldHandoff('Lịch tiêm tuần này là gì?'), null);
  assert.equal(planFieldHandoff('Các chuồng đang nuôi bao nhiêu con?'), null);
  assert.equal(planFieldHandoff('Bò BL-003 lịch sử quét da gần nhất?'), null);
  assert.equal(planFieldHandoff('Bò nào đang cách ly?'), null);
  assert.equal(planFieldHandoff('Tồn kho cám hỗn hợp còn bao nhiêu?'), null);
});

test('planFieldHandoff routes weight/temperature updates to audited ReadingsScreen', () => {
  const withCow = planFieldHandoff('Ghi cân bò 395 kg', {
    cattleId: 'cow-3',
    cattleCode: 'BL-003',
    barnName: 'Chuồng B11',
  });
  assert.equal(withCow?.kind, 'READINGS');
  assert.equal(withCow?.pathname, '/readings/[id]');
  assert.deepEqual(withCow?.params, {
    id: 'cow-3',
    code: 'BL-003',
    barn: 'Chuồng B11',
  });
  assert.ok(withCow?.facts.some((f) => f.value.includes('395')));

  const withoutCow = planFieldHandoff('Cập nhật nhiệt độ 39.5 độ');
  assert.equal(withoutCow?.kind, 'READINGS');
  assert.equal(withoutCow?.pathname, '/herd');
});

test('planFieldHandoff matches open today WorkTask before falling back to SelfReport', () => {
  const openTasks = [
    { id: 'task-feed', title: 'Cho ăn sáng', sourceType: 'FEEDING_SCHEDULE', status: 'PLANNED' },
    { id: 'task-done', title: 'Tiêm phòng', sourceType: 'VACCINATION_SCHEDULE', status: 'COMPLETED' },
  ];

  const matched = planFieldHandoff('Đã cho ăn chuồng B11 5 bao', null, openTasks);
  assert.equal(matched?.kind, 'TASK');
  assert.equal(matched?.pathname, '/task/[id]');
  assert.deepEqual(matched?.params, { id: 'task-feed' });

  // Completed task is skipped -> falls back to audited self-report (/act).
  const fallback = planFieldHandoff(
    'Ghi tiêm vắc xin LMLM cho bò',
    { cattleId: 'cow-1', cattleCode: 'BL-001', barnName: 'Chuồng A' },
    openTasks,
  );
  assert.equal(fallback?.kind, 'SELF_REPORT');
  assert.equal(fallback?.pathname, '/act');
  assert.deepEqual(fallback?.params, {
    cattleId: 'cow-1',
    code: 'BL-001',
    barnName: 'Chuồng A',
  });
});

test('planFieldHandoff routes isolation, cattle move, supply, and skin scan to exact audited tabs', () => {
  const iso = planFieldHandoff('Xin cách ly con này vì nghi sốt', {
    cattleId: 'cow-5',
    cattleCode: 'BL-005',
    barnId: 'b-1',
    barnName: 'Chuồng A',
  });
  assert.equal(iso?.kind, 'FIELD_REQUEST');
  assert.equal(iso?.pathname, '/ask');
  assert.equal(iso?.params?.type, 'ISOLATION');
  assert.equal(iso?.params?.cattleId, 'cow-5');

  const move = planFieldHandoff('Đề xuất chuyển chuồng con BL-005');
  assert.equal(move?.kind, 'FIELD_REQUEST');
  assert.equal(move?.params?.type, 'CATTLE_MOVE');

  const supply = planFieldHandoff('Chuồng B hết cám hỗn hợp, xin thêm 10 bao');
  assert.equal(supply?.kind, 'FIELD_REQUEST');
  assert.equal(supply?.params?.type, 'SUPPLY');

  const scan = planFieldHandoff('Mở chụp kiểm tra da nổi cục');
  assert.equal(scan?.kind, 'SCAN');
  assert.equal(scan?.pathname, '/scan');
});

test('readItemLink resolves clickable destinations for READ rows', () => {
  assert.deepEqual(readItemLink('cattle.list', { id: 'cow-1', code: 'BL-001' }), {
    pathname: '/cow/[id]',
    params: { id: 'cow-1' },
  });
  assert.deepEqual(readItemLink('work.list', { id: 'task-1', title: 'Cho ăn' }), {
    pathname: '/task/[id]',
    params: { id: 'task-1' },
  });
  assert.deepEqual(readItemLink('diagnosis.history', { id: 'd-1', cattleId: 'cow-9' }), {
    pathname: '/cow/[id]',
    params: { id: 'cow-9' },
  });
  assert.deepEqual(readItemLink('barn.list', { id: 'b-1', name: 'Chuồng A' }), {
    pathname: '/herd',
  });
  assert.equal(readItemLink('stock.list', { id: 's-1', itemName: 'Cám' }), null);
});

test('formatAnswerTimestamps humanizes ISO date-times and dates without touching cattle codes', () => {
  const input =
    'Việc Cho ăn chiều lịch lúc 2026-11-30T16:00:00 (hạn 2026-11-30T16:30:00) cho bò BL-003, nhập ngày 2026-11-20.';
  assert.equal(
    formatAnswerTimestamps(input),
    'Việc Cho ăn chiều lịch lúc 16:00 · 30/11 (hạn 16:30 · 30/11) cho bò BL-003, nhập ngày 20/11/2026.',
  );

  // UTC instant collapses to readable calendar date.
  assert.equal(
    formatAnswerTimestamps('Cập nhật lúc 2026-11-30T01:33:53.747Z.'),
    'Cập nhật lúc 30/11/2026.',
  );
});

test('mergeConversationTimeline interleaves server messages and local handoffs by createdAt', () => {
  const m1 = { id: 'm1', createdAt: '2026-11-30T01:00:00Z' };
  const h1 = { id: 'h1', createdAt: '2026-11-30T01:01:00Z' };
  const m2 = { id: 'm2', createdAt: '2026-11-30T01:02:00Z' };

  const merged = mergeConversationTimeline([m1, m2], [h1]);
  assert.deepEqual(
    merged.map((entry) => `${entry.kind}:${entry.id}`),
    ['message:m1', 'handoff:h1', 'message:m2'],
  );
});

test('readListDestination returns overview screen when READ list is truncated', () => {
  assert.deepEqual(readListDestination('cattle.list'), { pathname: '/herd' });
  assert.deepEqual(readListDestination('barn.list'), { pathname: '/herd' });
  assert.deepEqual(readListDestination('work.list'), { pathname: '/home' });
  assert.deepEqual(readListDestination('field.request.list'), {
    pathname: '/ask',
    params: { type: 'SUPPLY' },
  });
  assert.equal(readListDestination('stock.list'), null);
});
