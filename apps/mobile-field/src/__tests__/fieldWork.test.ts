import { test } from 'node:test';
import assert from 'node:assert/strict';
import { cowLog, herdOrder, scoreTone, tempTone } from '../features/cattle/utils/cowView.ts';
import { actionsFor, findActions } from '../features/act/utils/actions.ts';
import { plan, readKg, readTemp } from '../features/health/utils/report.ts';
import { checkRequest, requestTitle, statusLook } from '../features/requests/utils/requests.ts';
import { noticeKind, noticeLink } from '../features/notifications/utils/notice.ts';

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
    herdOrder(cows, (c) => flagged.has(c.id) || tempTone(c.temp) !== 'ok' && c.temp != null).map((c) => c.id),
    ['d', 'c', 'b', 'a'],
  );
});

test('cowLog merges reports, readings, weigh-ins and vaccines newest first without repeating a report reading', () => {
  const log = cowLog({
    cases: [
      { observedAt: '2026-11-06T07:10:00', symptoms: 'Bỏ ăn', severity: 'MODERATE', temperature: 39.7, recordedBy: 'Bảo' },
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

test('cowLog shows a plain temperature check as a reading, not as a report', () => {
  const log = cowLog({
    cases: [
      { observedAt: '2026-11-06T20:52:00', symptoms: 'Đo nhiệt', severity: 'MILD', temperature: 38.6, recordedBy: 'Bảo' },
      { observedAt: '2026-11-06T19:24:00', symptoms: 'Đo nhiệt theo phác đồ Viêm phổi', severity: 'MILD', temperature: 39.1, recordedBy: 'Bảo' },
    ],
    temperatures: [{ celsius: 38.6, observedAt: '2026-11-06T20:52:00' }],
    weights: [],
    vaccinations: { given: [] },
  });
  assert.deepEqual(log.map((e) => [e.kind, e.text, e.by]), [
    ['temp', '38,6 °C', 'Bảo'],
    ['temp', '39,1 °C · theo phác đồ Viêm phổi', 'Bảo'],
  ]);
});

test('actionsFor offers do-now, done-for-review and ask-first work for a cow, and the barn its own', () => {
  const cow = actionsFor('cow', { isolated: false });
  assert.deepEqual(
    cow.map((a) => [a.key, a.tier]),
    [
      ['report', 'now'],
      ['measure', 'now'],
      ['skin', 'now'],
      ['exam', 'review'],
      ['groom', 'review'],
      ['move', 'ask'],
      ['isolate', 'ask'],
    ],
  );
  assert.equal(actionsFor('cow', { isolated: true }).map((a) => a.key).includes('isolate'), false);
  const barn = actionsFor('barn', { isolated: false });
  assert.deepEqual(barn.filter((a) => a.tier !== 'review').map((a) => a.key), ['broken', 'supply']);
  // Herd work goes cow by cow; nothing that moves, sells or medicates cattle is reported as done.
  assert.deepEqual(barn.filter((a) => a.herd).map((a) => a.taskType), ['temp', 'weigh']);
  for (const a of [...cow, ...barn].filter((x) => x.tier === 'review'))
    assert.ok(!['move', 'sell', 'cull', 'vacc', 'treat', 'feed', 'intake'].includes(a.taskType!));
});

test('findActions matches without Vietnamese marks', () => {
  const all = actionsFor('cow', { isolated: false });
  assert.deepEqual(findActions(all, 'nhiet').map((a) => a.key), ['measure']);
  assert.deepEqual(findActions(all, 'cach ly').map((a) => a.key), ['isolate']);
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
  assert.deepEqual(plan({ cattleId: 'c', at, signs: [], labels: [], extra: [], note: '', temp: null, kg: 331, separation: null }), {
    health: null,
    weigh: { measuredAt: at, weightKg: 331 },
  });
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
  assert.equal(plan({ cattleId: 'c', at, signs: [], labels: [], extra: [], note: '', temp: 38.6, kg: null, separation: null }).health?.symptoms, 'Đo nhiệt');
  assert.equal(p.health?.severity, null);
  // Only typed signs, no temperature: the server cannot triage, so the report says it is mild.
  assert.equal(plan({ cattleId: 'c', at, signs: [], labels: [], extra: ['Chảy máu mũi'], note: '', temp: null, kg: null, separation: null }).health?.severity, 'MILD');
});

test('checkRequest mirrors the server rules for each request type', () => {
  assert.equal(checkRequest({ type: 'CATTLE_MOVE', reason: ' ', cattleIds: ['c'], toBarnId: 'b' }), 'Ghi lý do');
  assert.equal(checkRequest({ type: 'CATTLE_MOVE', reason: 'Chật', cattleIds: ['c'] }), 'Chọn chuồng đến');
  assert.equal(checkRequest({ type: 'CATTLE_MOVE', reason: 'Chật', cattleIds: ['c'], toBarnId: 'b' }), null);
  assert.equal(checkRequest({ type: 'SUPPLY', reason: 'Hết', supplyName: 'Cám', supplyUnit: 'bao' }), 'Ghi số lượng');
  assert.equal(checkRequest({ type: 'SUPPLY', reason: 'Hết', supplyName: 'Cám', supplyUnit: 'bao', supplyQuantity: 2 }), null);
});

test('requestTitle and statusLook word a request for the worker', () => {
  assert.equal(
    requestTitle({ type: 'CATTLE_MOVE', cattle: [{ cattleId: 'c', code: 'SC-1', fromBarnName: 'A' }], toBarnName: 'B', supplyName: null, supplyQuantity: null, supplyUnit: null }),
    'Chuyển SC-1 sang B',
  );
  assert.equal(
    requestTitle({ type: 'SUPPLY', cattle: [], toBarnName: null, supplyName: 'Cám', supplyQuantity: 2, supplyUnit: 'bao' }),
    'Xin 2 bao Cám',
  );
  assert.equal(statusLook('PENDING').label, 'Chờ chủ trại');
  assert.equal(statusLook('REJECTED').tone, 'danger');
});


test('noticeLink opens the task, the ticket or the request list a notice is about', () => {
  assert.deepEqual(noticeLink('WORK_TASK', 't1'), { to: 'task', id: 't1' });
  assert.deepEqual(noticeLink('SUPPORT_TICKET', 's1'), { to: 'support', id: 's1' });
  assert.deepEqual(noticeLink('FIELD_REQUEST', 'r1'), { to: 'requests' });
  assert.equal(noticeLink('HEALTH_RECORD', 'h1'), null);
  assert.equal(noticeKind('HEALTH_RECORD', 'NORMAL'), 'health');
  assert.equal(noticeKind(null, 'NORMAL'), 'other');
});

test('runStep picks the per-cow evidence item and readValue keeps the server ranges', async () => {
  const { runStep, readValue, runState } = await import('../features/tasks/utils/cowRun.ts');
  assert.deepEqual(runStep([{ kind: 'temp', label: 'Nhiệt độ từng con' }, { kind: 'cam', label: 'Ảnh' }]), {
    index: 0,
    kind: 'temp',
    label: 'Nhiệt độ từng con',
    unit: '°C',
  });
  assert.equal(runStep([{ kind: 'cam', label: 'Ảnh' }]), null);
  assert.equal(readValue('temp', '39,7'), 39.7);
  assert.equal(readValue('temp', '48'), undefined);
  assert.equal(readValue('kg', '0'), undefined);
  assert.equal(readValue('kg', ''), null);

  const t = (code: string, done: boolean, value: number | null, skipped: 'NOT_FOUND' | null = null) => ({
    cattleId: code,
    code,
    position: 0,
    results: value == null ? [] : [{ index: 0, value }],
    skipped,
    doneAt: done ? '2026-11-07T07:00:00' : null,
    lastWeightKg: null,
    lastTemperature: null,
  });
  const s = runState(
    [t('A', true, 38.6), t('B', true, 40.1), t('C', true, null, 'NOT_FOUND'), t('D', false, null), t('E', false, null)],
    { index: 0, kind: 'temp', label: '', unit: '°C' },
  );
  assert.equal(s.current?.code, 'D');
  assert.equal(s.next?.code, 'E');
  assert.deepEqual(s.flag.map((x) => x.code), ['B', 'C']);
  assert.equal(s.done.length, 3);
});
