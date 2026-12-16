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

test('an explicit animal overrides screen focus only by asking the worker to choose', () => {
  const cow = { cattleId: 'current', cattleCode: 'SC-01', barnName: 'A' };
  for (const input of [
    'Xin chuyển chuồng cho SC-02',
    'Cập nhật cân nặng cho SC-02',
    'Request a barn transfer for SC-02',
    'Update weight for SC-02',
    'Xin cách ly bò BHX-B2-061',
  ]) {
    const card = planFieldHandoff(input, cow);
    assert.equal(card?.pathname, '/herd', input);
    assert.equal(card?.params, undefined);
    assert.deepEqual(card?.facts, []);
  }
  assert.equal(planFieldHandoff('Update weight for SC-01', cow, [], 'en')?.params?.id, 'current');
  for (const input of [
    'Đừng chuyển chuồng',
    'Không cần cách ly nữa',
    'Do not request isolation',
    'How do I update weight?',
    'Đã cách ly chưa?',
  ]) {
    assert.equal(planFieldHandoff(input, cow), null, input);
  }
});

test('English worker shortcuts open the intended local form, never submit or conflate requests', () => {
  const cow = { cattleId: 'c-1', cattleCode: 'BHX-B2-061', barnName: 'Vỗ béo B2' };
  for (const [prompt, path, type] of [
    ['Update weight or temperature', '/herd', undefined],
    ['Request supplies', '/ask', 'SUPPLY'],
    ['Request isolation', '/ask', 'ISOLATION'],
    ['Request a barn transfer', '/ask', 'CATTLE_MOVE'],
    ['Open skin scan', '/scan', undefined],
  ] as const) {
    const target = type === 'ISOLATION' || type === 'CATTLE_MOVE' ? { cattleId: 'c-1' } : null;
    const card = planFieldHandoff(prompt, target, [], 'en');
    assert.equal(card?.pathname, path, prompt);
    assert.equal(card?.params?.type, type);
    assert.doesNotMatch(JSON.stringify(card), /[^\x00-\x7F]/);
  }
  const card = planFieldHandoff('Update weight or temperature', cow, [], 'en');
  assert.equal(card?.params?.id, cow.cattleId);
  assert.equal(card?.facts[1]?.value, cow.barnName);
  assert.equal(card?.badge, 'Not submitted');
  assert.equal(planFieldHandoff('How do I request supplies?', cow, [], 'en'), null);
  assert.equal(planFieldHandoff('What tasks do I have today?', null, [], 'en'), null);
  assert.equal(planFieldHandoff('Xin thêm vật tư', cow, [], 'en')?.badge, 'Not submitted');
});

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

test('planFieldHandoff does not turn unpunctuated lookups into action cards', () => {
  for (const text of [
    'Lịch sử chuyển chuồng của BL-005',
    'Danh sách bò đang cách ly',
    'Xem ảnh lần quét da gần nhất',
    'Tồn kho chuồng B sắp hết cám loại nào',
    'Bò nào đang cách ly',
    'Làm sao biết bò có cần cách ly',
  ]) {
    assert.equal(planFieldHandoff(text), null, text);
  }
});

test('planFieldHandoff distinguishes asking if a task is done from reporting it', () => {
  const openTasks = [{ id: 'task-feed', title: 'Cho ăn sáng', status: 'PLANNED' }];
  for (const text of [
    'Đã cho ăn chuồng B11 chưa?',
    'Đã cho ăn chuồng B11 chưa',
    'Đã cho ăn chuồng B11?',
  ]) {
    assert.equal(planFieldHandoff(text, null, openTasks), null, text);
  }
  assert.equal(
    planFieldHandoff('Đã cho ăn chuồng B11 5 bao.', null, openTasks)?.params?.id,
    'task-feed',
  );
});

test('planFieldHandoff keeps explicit requests even when phrased politely as a question', () => {
  assert.equal(planFieldHandoff('Xin thêm cám được không?')?.params?.type, 'SUPPLY');
  assert.equal(
    planFieldHandoff('Đề xuất chuyển chuồng cho bò này được không?', { cattleId: 'c-1' })?.params
      ?.type,
    'CATTLE_MOVE',
  );
  assert.equal(planFieldHandoff('Mở quét da giúp tôi nhé?')?.pathname, '/scan');
});

test('planFieldHandoff carries a clearly named supply without setting a quantity or unit', () => {
  for (const [prompt, supplyName] of [
    ['Xin thêm cám được không?', 'cám'],
    ['Xin thêm cám viên nhé', 'cám viên'],
    ['Cần thêm thức ăn', 'thức ăn'],
    ['Xin thêm rơm', 'rơm'],
  ]) {
    const handoff = planFieldHandoff(prompt);
    assert.equal(handoff?.pathname, '/ask', prompt);
    assert.deepEqual(handoff?.params, { type: 'SUPPLY', supplyName }, prompt);
  }
});

test('planFieldHandoff keeps the explicit supply amount and unit in an editable draft', () => {
  for (const [prompt, supplyName, supplyQuantity, supplyUnit] of [
    ['Xin thêm 5 bao cám', 'cám', '5', 'bao'],
    ['Xin thêm 2,5 kg cám viên được không?', 'cám viên', '2,5', 'kg'],
    ['Cần thêm 0,01 tấn rơm', 'rơm', '0,01', 'tấn'],
    ['Xin thêm 100000 kg rơm', 'rơm', '100000', 'kg'],
  ]) {
    const handoff = planFieldHandoff(prompt);
    assert.equal(handoff?.pathname, '/ask', prompt);
    assert.equal(handoff?.badge, 'Chưa gửi', prompt);
    assert.deepEqual(
      handoff?.params,
      { type: 'SUPPLY', supplyName, supplyQuantity, supplyUnit },
      prompt,
    );
  }
});

test('planFieldHandoff previews the supply values that will be filled in the form', () => {
  for (const [prompt, expected] of [
    ['Xin thêm 5 bao cám', [{ label: 'Vật tư', value: '5 bao cám' }]],
    ['Xin thêm 2,5 kg cám viên được không?', [{ label: 'Vật tư', value: '2,5 kg cám viên' }]],
    ['Xin thêm cám', [{ label: 'Vật tư', value: 'cám' }]],
    ['Xin thêm 0 bao cám', [{ label: 'Vật tư', value: 'cám' }]],
    ['Xin thêm cám hoặc cỏ', [{ label: 'Loại yêu cầu', value: 'Cấp vật tư' }]],
  ] as const) {
    const handoff = planFieldHandoff(prompt, { barnName: 'B11' });
    assert.equal(handoff?.title, 'Xin vật tư / thức ăn', prompt);
    assert.equal(handoff?.ctaLabel, 'Mở phiếu vật tư', prompt);
    assert.deepEqual(handoff?.facts, [{ label: 'Chuồng', value: 'B11' }, ...expected], prompt);
    assert.equal(handoff?.badge, 'Chưa gửi', prompt);
  }
});

test('planFieldHandoff leaves invalid quantity and unit unfilled', () => {
  for (const quantity of ['0', '-5', '100000,01', '1,000', '1.000']) {
    const prompt = `Xin thêm ${quantity} bao cám`;
    assert.deepEqual(
      planFieldHandoff(prompt)?.params,
      { type: 'SUPPLY', supplyName: 'cám' },
      prompt,
    );
  }
  assert.equal(
    planFieldHandoff('Xin thêm 2 bao cám hoặc 3 bó cỏ')?.params?.supplyQuantity,
    undefined,
  );
  assert.equal(planFieldHandoff('Xin thêm 2 cám')?.params?.supplyUnit, undefined);
  assert.equal(planFieldHandoff('Tồn kho 5 bao cám còn không?'), null);
});

test('planFieldHandoff still opens a blank supply draft when the item cannot be isolated safely', () => {
  for (const prompt of [
    'Xin thêm cám hoặc cỏ',
    'Xin thêm vật tư',
    'Xin thêm cám nhãn A',
    'Chuồng B hết cám hỗn hợp, xin thêm 10 bao',
  ]) {
    assert.deepEqual(planFieldHandoff(prompt)?.params, { type: 'SUPPLY' }, prompt);
  }
  assert.equal(planFieldHandoff('Tồn kho cám viên còn bao nhiêu?'), null);
});

test('planFieldHandoff labels unsent forms as not submitted, not awaiting review', () => {
  const cow = { cattleId: 'cow-1', cattleCode: 'BL-001' };
  const cases = [
    { text: 'Xin thêm cám được không?', pathname: '/ask' },
    { text: 'Xin cách ly con này', context: cow, pathname: '/ask' },
    { text: 'Đề xuất chuyển chuồng cho bò này', context: cow, pathname: '/ask' },
    { text: 'Ghi cân bò 395 kg', context: cow, pathname: '/readings/[id]' },
    { text: 'Ghi cân bò 395 kg', pathname: '/herd' },
    { text: 'Đã dọn chuồng B11', pathname: '/act' },
  ];

  for (const { text, context, pathname } of cases) {
    const handoff = planFieldHandoff(text, context);
    assert.equal(handoff?.pathname, pathname, text);
    assert.equal(handoff?.badge, 'Chưa gửi', text);
  }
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
    {
      id: 'task-done',
      title: 'Tiêm phòng',
      sourceType: 'VACCINATION_SCHEDULE',
      status: 'COMPLETED',
    },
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

test('planFieldHandoff opens the work list rather than choosing the first of multiple matching assigned tasks', () => {
  const feedA = {
    id: 'feed-a',
    title: 'Cho ăn chuồng A',
    sourceType: 'FEEDING',
    status: 'PLANNED',
  };
  const feedB = {
    id: 'feed-b',
    title: 'Cho ăn chuồng B11',
    sourceType: 'FEEDING',
    status: 'IN_PROGRESS',
  };
  for (const tasks of [
    [feedA, feedB],
    [feedB, feedA],
  ]) {
    const handoff = planFieldHandoff('Đã cho ăn chuồng B11 5 bao', null, tasks);
    assert.equal(handoff?.kind, 'TASK');
    assert.equal(handoff?.pathname, '/home');
    assert.equal(handoff?.params?.id, undefined);
  }
});

test('planFieldHandoff still opens a unique matching task when other candidates are closed or unrelated', () => {
  const handoff = planFieldHandoff('Đã cho ăn chuồng B11 5 bao', null, [
    { id: 'old-feed', title: 'Cho ăn chuồng A', sourceType: 'FEEDING', status: 'CANCELLED' },
    { id: 'open-care', title: 'Tắm bò', sourceType: 'CARE', status: 'PLANNED' },
    { id: 'open-feed', title: 'Cho ăn chuồng B11', sourceType: 'FEEDING', status: 'PLANNED' },
  ]);
  assert.equal(handoff?.pathname, '/task/[id]');
  assert.equal(handoff?.params?.id, 'open-feed');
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

  const move = planFieldHandoff('Đề xuất chuyển chuồng con BL-005', { cattleId: 'cow-5' });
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

test('missing animal context requires a selection before an isolation or transfer request', () => {
  for (const prompt of [
    'Xin cách ly',
    'Xin chuyển chuồng',
    'Request isolation',
    'Request a barn transfer',
  ]) {
    assert.equal(planFieldHandoff(prompt)?.pathname, '/herd');
  }
});

test('readListDestination returns overview screen when READ list is truncated', () => {
  assert.deepEqual(readListDestination('cattle.list'), { pathname: '/herd' });
  assert.deepEqual(readListDestination('barn.list'), { pathname: '/herd' });
  assert.deepEqual(readListDestination('work.list'), { pathname: '/home' });
  const history = { pathname: '/bell', params: { tab: 'requests' } };
  assert.deepEqual(readListDestination('field.request.list'), history);
  assert.deepEqual(readItemLink('field.request.list', { id: 'r1' }), history);
  assert.equal(readListDestination('stock.list'), null);
});
