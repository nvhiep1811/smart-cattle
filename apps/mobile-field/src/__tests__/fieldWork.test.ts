import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  cowLog,
  cowTimeline,
  herdOrder,
  scoreTone,
  stamp,
  tempTone,
} from '../features/cattle/utils/cowView.ts';
import { actionsFor, findActions } from '../features/act/utils/actions.ts';
import { plan, readKg, readTemp } from '../features/health/utils/report.ts';
import { checkRequest, requestTitle, statusLook } from '../features/requests/utils/requests.ts';
import { noticeKind, noticeLink, splitNotices } from '../features/notifications/utils/notice.ts';

test('scan timestamps follow the calendar date order without shifting the local time', () => {
  const scan = '2026-12-16T19:05:00';
  assert.equal(stamp(scan, 'vi'), '19:05 · 16/12');
  assert.equal(stamp(scan, 'en'), '19:05 · 12/16');
});

test('tempTone reads a reading the way the triage does', () => {
  assert.equal(tempTone(null), 'none');
  assert.equal(tempTone(38.6), 'ok');
  assert.equal(tempTone(39.5), 'fever');
  assert.equal(tempTone(40), 'high');
});

test('scoreTone splits the health index into three bands', () => {
  assert.equal(scoreTone(null), 'none');
  assert.equal(scoreTone(85), 'good');
  assert.equal(scoreTone(67), 'watch');
  assert.equal(scoreTone(40), 'bad');
});

test('herdOrder puts cows with a case or a fever first, then by code', () => {
  const cows = [
    { id: 'a', code: 'SC-3', temp: 38.5 },
    { id: 'b', code: 'SC-1', temp: 38.4 },
    { id: 'c', code: 'SC-2', temp: 39.8 },
    { id: 'd', code: 'SC-0', temp: null },
  ];
  const flagged = new Set(['d']);
  assert.deepEqual(
    herdOrder(cows, (c) => flagged.has(c.id) || (tempTone(c.temp) !== 'ok' && c.temp != null)).map(
      (c) => c.id,
    ),
    ['d', 'c', 'b', 'a'],
  );
});

test('cowLog merges reports, readings, weigh-ins and vaccines newest first without repeating a report reading', () => {
  const log = cowLog({
    cases: [
      {
        observedAt: '2026-11-06T07:10:00',
        symptoms: 'Bỏ ăn',
        severity: 'MODERATE',
        temperature: 39.7,
        recordedBy: 'Bảo',
      },
    ],
    temperatures: [
      { celsius: 39.7, observedAt: '2026-11-06T07:10:00' },
      { celsius: 38.6, observedAt: '2026-11-07T06:30:00' },
    ],
    weights: [
      { measuredAt: '2026-10-01T00:00:00', weightKg: 300 },
      { measuredAt: '2026-11-05T08:00:00', weightKg: 331 },
    ],
    vaccinations: { given: [{ vaccineName: 'LMLM', vaccinatedAt: '2026-10-20T09:00:00' }] },
  });
  assert.deepEqual(
    log.map((e) => [e.kind, e.at]),
    [
      ['temp', '2026-11-07T06:30:00'],
      ['case', '2026-11-06T07:10:00'],
      ['weight', '2026-11-05T08:00:00'],
      ['vaccine', '2026-10-20T09:00:00'],
      ['intake', '2026-10-01T00:00:00'],
    ],
  );
  assert.equal(log[1].by, 'Bảo');
  assert.equal(log[2].text, '331 kg · +31 kg');
});

test('cowLog lists the skin scans in the record and a healthy reading sent for review as a reading', () => {
  const log = cowLog({
    cases: [
      {
        observedAt: '2026-11-09T07:00:00',
        symptoms: 'Cập nhật thông số: khoẻ',
        severity: 'MILD',
        temperature: 38.4,
        recordedBy: 'Bảo',
      },
    ],
    temperatures: [{ celsius: 38.4, observedAt: '2026-11-09T07:00:00' }],
    weights: [],
    vaccinations: { given: [] },
    scans: [
      { analyzedAt: '2026-11-11T05:00:00Z', label: 'LSD', confidence: 91.4, recordedBy: 'Mai' },
      { analyzedAt: '2026-11-01T05:00:00Z', label: 'HEALTHY', confidence: 66.2, recordedBy: 'Bảo' },
    ],
  });
  assert.deepEqual(
    log.map((e) => [e.kind, e.text, e.by]),
    [
      ['skin', 'Da · Nghi viêm da nổi cục · 91%', 'Mai'],
      ['temp', '38,4 °C', 'Bảo'],
      ['skin', 'Da · Không thấy nốt · 66%', 'Bảo'],
    ],
  );
});

test('cowLog shows a temperature taken without Khoẻ or a sign as a reading, not a report', () => {
  const log = cowLog({
    cases: [
      {
        observedAt: '2026-11-13T07:00:00',
        symptoms: 'Cập nhật thông số: đo nhiệt',
        severity: 'MILD',
        temperature: 38.6,
        recordedBy: 'Mai',
      },
    ],
    temperatures: [{ celsius: 38.6, observedAt: '2026-11-13T07:00:00' }],
    weights: [],
    vaccinations: { given: [] },
  });
  assert.deepEqual(
    log.map((e) => [e.kind, e.text, e.by]),
    [['temp', '38,6 °C', 'Mai']],
  );
});

test("cowTimeline gathers one person's minute into one moment and keeps another person apart", () => {
  const log = cowLog({
    cases: [
      {
        observedAt: '2026-11-11T19:07:00',
        symptoms: 'Cập nhật thông số: Ủ rũ, đứng một chỗ',
        severity: 'MILD',
        temperature: 40.1,
        recordedBy: 'Bảo',
      },
      {
        observedAt: '2026-11-11T19:07:00',
        symptoms: 'Bỏ ăn',
        severity: 'MODERATE',
        temperature: null,
        recordedBy: 'Hùng',
      },
    ],
    temperatures: [{ celsius: 40.1, observedAt: '2026-11-11T19:07:00' }],
    weights: [
      { measuredAt: '2026-08-20T00:00:00', weightKg: 248 },
      { measuredAt: '2026-11-11T19:07:00', weightKg: 262 },
    ],
    vaccinations: { given: [] },
    scans: [
      {
        analyzedAt: new Date(2026, 10, 11, 19, 7, 30).toISOString(),
        label: 'HEALTHY',
        confidence: 66.2,
        recordedBy: 'Bảo',
      },
    ],
  });
  const days = cowTimeline(log, new Date(2026, 10, 12, 8, 0));
  assert.deepEqual(
    days.map((d) => d.label),
    ['Hôm qua · 11/11', '20/08'],
  );
  assert.deepEqual(
    cowTimeline(log, new Date(2026, 10, 12, 8, 0), 'en').map((d) => d.label),
    ['Yesterday · 11/11', '08/20'],
  );
  // The weigh-in names no one, so it joins the readings sent that minute; Hùng's report stays his own.
  assert.deepEqual(
    days[0].moments.map((m) => [m.time, m.title, m.detail, m.by, m.bad]),
    [
      [
        '19:07',
        'Cập nhật thông số',
        '40,1° · 262 kg ↑14 · Ủ rũ, đứng một chỗ · Da ổn 66%',
        'Bảo',
        true,
      ],
      ['19:07', 'Bỏ ăn', null, 'Hùng', true],
    ],
  );
  assert.deepEqual(
    days[1].moments.map((m) => [m.time, m.title]),
    [[null, 'Nhập trại · 248 kg']],
  );
});

test('cowTimeline names today and other years, and leaves a lone reading as it is', () => {
  const log = cowLog({
    cases: [],
    temperatures: [{ celsius: 38.8, observedAt: '2026-11-12T07:42:00' }],
    weights: [
      { measuredAt: '2025-12-30T00:00:00', weightKg: 200 },
      { measuredAt: '2026-11-10T09:42:00', weightKg: 230 },
    ],
    vaccinations: { given: [] },
  });
  const days = cowTimeline(log, new Date(2026, 10, 12, 8, 0));
  assert.deepEqual(
    days.map((d) => d.label),
    ['Hôm nay · 12/11', '10/11', '30/12/2025'],
  );
  assert.deepEqual(
    days.map((d) => d.moments.map((m) => [m.time, m.title, m.detail, m.by, m.bad])),
    [
      [['07:42', '38,8 °C', null, null, false]],
      // A lone weigh-in is written as it is inside a form.
      [['09:42', '230 kg ↑30', null, null, false]],
      [[null, 'Nhập trại · 200 kg', null, null, false]],
    ],
  );
});

test('cowTimeline says a reading once when two records of one form carry it', () => {
  const twice = {
    observedAt: '2026-11-07T11:47:00',
    symptoms: 'Cập nhật thông số: Ho',
    severity: 'MILD' as const,
    temperature: 42,
    recordedBy: 'Bảo',
  };
  const days = cowTimeline(
    cowLog({
      cases: [twice, { ...twice }],
      temperatures: [],
      weights: [],
      vaccinations: { given: [] },
    }),
    new Date(2026, 10, 12, 8, 0),
  );
  assert.deepEqual(
    days[0].moments.map((m) => m.detail),
    ['42° · Ho'],
  );
});

test('cowLog lists other work done for the cow with what was done and who did it', () => {
  const log = cowLog({
    cases: [],
    temperatures: [],
    weights: [],
    vaccinations: { given: [] },
    works: [{ note: 'Rửa vết xước chân sau', doneAt: '2026-11-11T16:20:00', doneBy: 'Bảo' }],
  });
  assert.deepEqual(
    log.map((e) => [e.kind, e.text, e.by]),
    [['work', 'Việc khác: Rửa vết xước chân sau', 'Bảo']],
  );
});

test('cowLog shows a plain temperature check as a reading, not as a report', () => {
  const log = cowLog({
    cases: [
      {
        observedAt: '2026-11-06T20:52:00',
        symptoms: 'Đo nhiệt',
        severity: 'MILD',
        temperature: 38.6,
        recordedBy: 'Bảo',
      },
      {
        observedAt: '2026-11-06T19:24:00',
        symptoms: 'Đo nhiệt theo phác đồ Viêm phổi',
        severity: 'MILD',
        temperature: 39.1,
        recordedBy: 'Bảo',
      },
    ],
    temperatures: [{ celsius: 38.6, observedAt: '2026-11-06T20:52:00' }],
    weights: [],
    vaccinations: { given: [] },
  });
  assert.deepEqual(
    log.map((e) => [e.kind, e.text, e.by]),
    [
      ['temp', '38,6 °C', 'Bảo'],
      ['temp', '39,1 °C · theo phác đồ Viêm phổi', 'Bảo'],
    ],
  );
});

test('actionsFor offers a cow only its readings, bathing and hoof trimming, and the barn its own work', () => {
  // Reports, exams, moves and isolation are not the worker's to start: readings that are not right lead there.
  const cow = actionsFor('cow');
  assert.deepEqual(
    cow.map((a) => [a.key, a.tier]),
    [
      ['readings', 'review'],
      ['bath', 'review'],
      ['hoof', 'review'],
    ],
  );
  const barn = actionsFor('barn');
  assert.deepEqual(
    barn.filter((a) => a.tier !== 'review').map((a) => a.key),
    ['broken', 'supply'],
  );
  // Looking over or measuring a lot is the owner's plan, not the worker's own; nothing that moves, sells or medicates
  // cattle is reported as done either.
  assert.equal(
    barn.some((a) => a.taskType === 'herdcheck' || a.taskType === 'readings'),
    false,
  );
  for (const a of [...cow, ...barn].filter((x) => x.tier === 'review'))
    assert.ok(!['move', 'sell', 'cull', 'vacc', 'treat', 'feed', 'intake'].includes(a.taskType!));
});

test('findActions matches without Vietnamese marks', () => {
  const all = actionsFor('cow');
  // Temperature, weight and the skin scan are one: Cập nhật thông số.
  assert.deepEqual(
    findActions(all, 'nhiet').map((a) => a.key),
    ['readings'],
  );
  assert.deepEqual(
    findActions(all, 'quet da').map((a) => a.key),
    ['readings'],
  );
  assert.deepEqual(
    findActions(all, 'mong').map((a) => a.key),
    ['hoof'],
  );
  assert.equal(findActions(all, '').length, all.length);
});

test('readTemp and readKg accept a comma and refuse values out of range', () => {
  assert.equal(readTemp(''), null);
  assert.equal(readTemp('39,7'), 39.7);
  assert.equal(readTemp('48'), undefined);
  assert.equal(readKg('331'), 331);
  assert.equal(readKg('0'), undefined);
  assert.equal(readKg(''), null);
});

test('plan sends a health record only when there is something to report, and a weigh-in when weighed', () => {
  const at = '2026-11-07T07:00:00';
  assert.deepEqual(
    plan({
      cattleId: 'c',
      at,
      signs: [],
      labels: [],
      extra: [],
      note: '',
      temp: null,
      kg: 331,
      separation: null,
    }),
    {
      health: null,
      weigh: { measuredAt: at, weightKg: 331 },
    },
  );
  const p = plan({
    cattleId: 'c',
    at,
    signs: ['ANOREXIA'],
    labels: ['Bỏ ăn'],
    extra: ['Chảy máu mũi'],
    note: 'đứng riêng',
    temp: 39.7,
    kg: null,
    separation: { mode: 'IN_PLACE' },
  });
  assert.equal(p.weigh, null);
  assert.equal(p.health?.symptoms, 'Bỏ ăn, Chảy máu mũi. đứng riêng');
  assert.deepEqual(p.health?.signs, ['ANOREXIA']);
  assert.equal(p.health?.temperature, 39.7);
  assert.equal(p.health?.note, 'Chảy máu mũi. đứng riêng');
  assert.deepEqual(p.health?.separation, { mode: 'IN_PLACE' });
  assert.equal(
    plan({
      cattleId: 'c',
      at,
      signs: [],
      labels: [],
      extra: [],
      note: '',
      temp: 38.6,
      kg: null,
      separation: null,
    }).health?.symptoms,
    'Đo nhiệt',
  );
  assert.equal(p.health?.severity, null);
  // Only typed signs, no temperature: the server cannot triage, so the report says it is mild.
  assert.equal(
    plan({
      cattleId: 'c',
      at,
      signs: [],
      labels: [],
      extra: ['Chảy máu mũi'],
      note: '',
      temp: null,
      kg: null,
      separation: null,
    }).health?.severity,
    'MILD',
  );
});

test('checkRequest mirrors the server rules for each request type', () => {
  assert.equal(
    checkRequest({ type: 'CATTLE_MOVE', reason: ' ', cattleIds: ['c'], toBarnId: 'b' }),
    'Ghi lý do',
  );
  assert.equal(
    checkRequest({ type: 'CATTLE_MOVE', reason: 'Chật', cattleIds: ['c'] }),
    'Chọn chuồng đến',
  );
  assert.equal(
    checkRequest({ type: 'CATTLE_MOVE', reason: 'Chật', cattleIds: ['c'], toBarnId: 'b' }),
    null,
  );
  assert.equal(
    checkRequest({ type: 'SUPPLY', reason: 'Hết', supplyName: 'Cám', supplyUnit: 'bao' }),
    'Ghi số lượng',
  );
  assert.equal(
    checkRequest({
      type: 'SUPPLY',
      reason: 'Hết',
      supplyName: 'Cám',
      supplyUnit: 'bao',
      supplyQuantity: 2,
    }),
    null,
  );
});

test('requestTitle and statusLook word a request for the worker', () => {
  assert.equal(
    requestTitle({
      type: 'CATTLE_MOVE',
      cattle: [{ cattleId: 'c', code: 'SC-1', fromBarnName: 'A' }],
      toBarnName: 'B',
      supplyName: null,
      supplyQuantity: null,
      supplyUnit: null,
    }),
    'Chuyển SC-1 sang B',
  );
  assert.equal(
    requestTitle({
      type: 'SUPPLY',
      cattle: [],
      toBarnName: null,
      supplyName: 'Cám',
      supplyQuantity: 2,
      supplyUnit: 'bao',
    }),
    'Xin 2 bao Cám',
  );
  assert.equal(statusLook('PENDING').label, 'Chờ chủ trại');
  assert.equal(statusLook('REJECTED').tone, 'danger');
});

test('requestTitle keeps Vietnamese decimal notation in the request list', () => {
  assert.equal(
    requestTitle({
      type: 'SUPPLY',
      cattle: [],
      toBarnName: null,
      supplyName: 'Cám',
      supplyQuantity: 2.5,
      supplyUnit: 'kg',
    }),
    'Xin 2,5 kg Cám',
  );
});

test('noticeLink opens the task, the ticket or the request list a notice is about', () => {
  assert.deepEqual(noticeLink('WORK_TASK', 't1'), { to: 'task', id: 't1' });
  assert.deepEqual(noticeLink('SUPPORT_TICKET', 's1'), { to: 'support', id: 's1' });
  assert.deepEqual(noticeLink('FIELD_REQUEST', 'r1'), { to: 'requests' });
  assert.equal(noticeLink('HEALTH_RECORD', 'h1'), null);
  assert.equal(noticeKind('HEALTH_RECORD', 'NORMAL'), 'health');
  assert.equal(noticeKind(null, 'NORMAL'), 'other');
});

test('a dose step reads its unit from the label and shows the dose the protocol asks for, not a weight', async () => {
  const { runStep, planDose } = await import('../features/tasks/utils/cowRun.ts');
  assert.deepEqual(
    runStep([
      { kind: 'tag', label: 'Thẻ tai' },
      { kind: 'num', label: 'Liều đã tiêm (ml)' },
    ]),
    {
      index: 1,
      kind: 'num',
      label: 'Liều đã tiêm',
      unit: 'ml',
    },
  );
  assert.equal(
    planDose('Viêm móng, què · 7 ngày · ngày 1/7 · 30 ml Oxytetracycline 20% LA'),
    '30 ml Oxytetracycline 20% LA',
  );
  assert.equal(planDose('Chuồng B · 2,5 liều Vắc-xin LMLM'), '2,5 liều Vắc-xin LMLM');
  assert.equal(planDose('Chuồng A · Bò tơ · 25 con · 30 phút'), null);
  assert.equal(planDose(null), null);
});

test('runStep picks the per-cow evidence item and readValue keeps the server ranges', async () => {
  const { runStep, readValue, runState } = await import('../features/tasks/utils/cowRun.ts');
  assert.deepEqual(
    runStep([
      { kind: 'kg', label: 'Phiếu cân' },
      { kind: 'cam', label: 'Ảnh' },
    ]),
    {
      index: 0,
      kind: 'kg',
      label: 'Phiếu cân',
      unit: 'kg',
    },
  );
  // A temperature is never typed cow by cow: it goes with the cow's Cập nhật thông số.
  assert.equal(runStep([{ kind: 'temp', label: 'Nhiệt độ từng con' }]), null);
  assert.equal(runStep([{ kind: 'cam', label: 'Ảnh' }]), null);
  assert.equal(readValue('kg', '452,5'), 452.5);
  assert.equal(readValue('kg', 'x'), undefined);
  assert.equal(readValue('kg', '0'), undefined);
  assert.equal(readValue('kg', ''), null);

  const t = (
    code: string,
    done: boolean,
    value: number | null,
    skipped: 'NOT_FOUND' | null = null,
  ) => ({
    cattleId: code,
    code,
    position: 0,
    results: value == null ? [] : [{ index: 0, value }],
    skipped,
    doneAt: done ? '2026-11-07T07:00:00' : null,
    lastWeightKg: null,
    lastTemperature: null,
    ok: false,
    readingsTaskId: null,
    note: null,
  });
  const s = runState([
    t('A', true, 452),
    t('B', true, 461),
    t('C', true, null, 'NOT_FOUND'),
    t('D', false, null),
    t('E', false, null),
  ]);
  assert.equal(s.current?.code, 'D');
  assert.equal(s.next?.code, 'E');
  assert.deepEqual(
    s.flag.map((x) => x.code),
    ['C'],
  );
  assert.equal(s.done.length, 3);
});

test('cowLog folds the check at intake into the one intake entry, as the owner portal does', () => {
  const log = cowLog({
    cases: [
      {
        observedAt: '2026-11-13T18:54:00',
        symptoms: 'Khám lúc nhập: khoẻ',
        severity: 'MILD',
        temperature: 38.6,
        recordedBy: 'Bảo',
      },
    ],
    temperatures: [{ celsius: 38.6, observedAt: '2026-11-13T18:54:00' }],
    weights: [{ measuredAt: '2026-11-13T00:00:00', weightKg: 349.2 }],
    vaccinations: { given: [] },
  });
  assert.deepEqual(
    log.map((e) => [e.kind, e.text, e.by]),
    [['intake', 'Nhập trại · 349,2 kg · 38,6 °C · khoẻ', 'Bảo']],
  );
  const sick = cowLog({
    cases: [
      {
        observedAt: '2026-11-13T18:54:00',
        symptoms: 'Khám lúc nhập: Ho',
        severity: 'MODERATE',
        temperature: 39.6,
        recordedBy: 'Bảo',
      },
    ],
    temperatures: [],
    weights: [{ measuredAt: '2026-11-13T00:00:00', weightKg: 300 }],
    vaccinations: { given: [] },
  });
  assert.deepEqual(
    sick.map((e) => [e.kind, e.text]),
    [['intake', 'Nhập trại · 300 kg · 39,6 °C · Ho']],
  );
});

test('splitNotices puts unread urgent work, health and requests first and keeps the rest newest first', () => {
  const n = (id: string, type: string | null, priority: string, read = false) => ({
    id,
    relatedResourceType: type,
    priority,
    readAt: read ? '2026-11-15T08:00:00Z' : null,
  });
  const { now, rest } = splitNotices([
    n('a', 'WORK_TASK', 'NORMAL'),
    n('b', 'WORK_TASK', 'HIGH'),
    n('c', 'HEALTH_RECORD', 'NORMAL'),
    n('d', 'WORK_TASK', 'HIGH', true),
    n('e', 'FIELD_REQUEST', 'NORMAL'),
    n('f', null, 'URGENT'),
  ]);
  assert.deepEqual(
    now.map((x) => x.id),
    ['b', 'c', 'e', 'f'],
  );
  assert.deepEqual(
    rest.map((x) => x.id),
    ['a', 'd'],
  );
});
