import assert from 'node:assert/strict';
import test from 'node:test';
import {
  barnPlan,
  canTickWellRow,
  fillStock,
  newRow,
  parseDecimal,
  rowErrors,
  serverRowError,
  settleRow,
  toRequestCows,
} from '../rows.ts';

const emptyCtx = { free: new Set<string>(), known: new Set<string>() };

test('normalizesCodesBeforeDuplicateCheck', () => {
  const rows = [
    { ...newRow('a'), tagSource: 'ON_COW' as const, code: ' vn-0101 ', weight: '400' },
    { ...newRow('b'), tagSource: 'ON_COW' as const, code: 'VN-0101', weight: '400' },
  ];
  assert.deepEqual(
    rowErrors(rows, emptyCtx).map((e) => [e.key, e.field, e.problem]),
    [['b', 'earTagCode', 'twice']],
  );
});

test('feverAtThresholdLocksWell', () => {
  assert.equal(parseDecimal('39,5'), 39.5);
  assert.equal(parseDecimal(''), null);
  assert.equal(parseDecimal('abc'), null);
  assert.equal(canTickWellRow({ ...newRow('a'), temperature: '39,5' }), false);
  assert.equal(canTickWellRow({ ...newRow('a'), temperature: '39,4' }), true);
  assert.equal(
    settleRow({
      ...newRow('a'),
      temperature: '40',
      condition: { well: true, signs: [], extra: [] },
    }).condition.well,
    false,
  );
  const feverWell = [
    {
      ...newRow('a'),
      tagSource: 'ON_COW' as const,
      code: 'VN-01',
      weight: '400',
      temperature: '39,5',
      condition: { well: true, signs: [], extra: [] },
    },
  ];
  assert.deepEqual(
    rowErrors(feverWell, emptyCtx).map((e) => [e.key, e.field, e.problem]),
    [['a', 'healthy', 'wellWithFever']],
  );
});

test('weightIsRequiredAndBounded', () => {
  const make = (key: string, weight: string) => ({
    ...newRow(key),
    tagSource: 'ON_COW' as const,
    code: `C-${key}`,
    weight,
  });
  assert.deepEqual(
    rowErrors(
      [make('1', ''), make('2', '29'), make('3', '1501'), make('4', '30'), make('5', '1500')],
      emptyCtx,
    ).map((e) => [e.key, e.field, e.problem]),
    [
      ['1', 'weightKg', 'required'],
      ['2', 'weightKg', 'range'],
      ['3', 'weightKg', 'range'],
    ],
  );
});

test('stockTagMustBeFreeAndOwnTagMustBeNew', () => {
  const ctx = { free: new Set(['T2']), known: new Set(['X']) };
  const rows = [
    { ...newRow('a'), tagSource: 'STOCK' as const, code: 'T1', weight: '400' },
    { ...newRow('b'), tagSource: 'STOCK' as const, code: 'T2', weight: '400' },
    { ...newRow('c'), tagSource: 'ON_COW' as const, code: 'x', weight: '400' },
  ];
  assert.deepEqual(
    rowErrors(rows, ctx).map((e) => [e.key, e.field, e.problem]),
    [
      ['a', 'earTagCode', 'notFree'],
      ['c', 'earTagCode', 'known'],
    ],
  );
});

test('serverRowErrorPointsAtTheRow', () => {
  const rows = [newRow('r0'), newRow('r1')];
  const err = serverRowError('cows[1].healthy: A cow showing signs of illness is not healthy', rows);
  assert.deepEqual(err, {
    key: 'r1',
    field: 'healthy',
    problem: 'range',
    text: 'A cow showing signs of illness is not healthy',
  });
  assert.equal(serverRowError('barnId: The barns have 3 free places', rows), null);
});

test('barnPlanFillsInOrderAndReportsShortage', () => {
  assert.deepEqual(barnPlan(5, [{ id: 'A', name: 'A', free: 3 }], null), {
    rows: [{ id: 'A', name: 'A', cows: 3 }],
    short: 2,
  });
  assert.deepEqual(
    barnPlan(5, [{ id: 'A', name: 'A', free: 3 }], { name: 'E', capacity: 2 }),
    {
      rows: [
        { id: 'A', name: 'A', cows: 3 },
        { id: 'new', name: 'E', cows: 2 },
      ],
      short: 0,
    },
  );
  // Extra barn receiving 0 cows is omitted from rows.
  assert.deepEqual(
    barnPlan(
      2,
      [
        { id: 'A', name: 'A', free: 3 },
        { id: 'B', name: 'B', free: 4 },
      ],
      null,
    ),
    { rows: [{ id: 'A', name: 'A', cows: 2 }], short: 0 },
  );
});

test('fillStockTakesTheNextFreeTagsOnce', () => {
  const rows = [
    { ...newRow('a'), code: 'T2' },
    newRow('b'),
    newRow('c'),
    { ...newRow('d'), tagSource: 'ON_COW' as const, code: '' },
  ];
  const filled = fillStock(rows, ['T1', 'T2', 'T3']);
  assert.deepEqual(
    filled.map((r) => r.code),
    ['T2', 'T1', 'T3', ''],
  );
});

test('toRequestCowsMapsNormalizedPayload', () => {
  const rows = [
    {
      ...newRow('a'),
      tagSource: 'ON_COW' as const,
      code: ' vn-1 ',
      weight: '412,5',
      temperature: '',
      condition: { well: false, signs: [], extra: [] },
    },
    {
      ...newRow('b'),
      tagSource: 'STOCK' as const,
      code: 'SC-01',
      weight: '390',
      temperature: '38,6',
      condition: { well: true, signs: [], extra: [] },
    },
  ];
  assert.deepEqual(toRequestCows(rows), [
    {
      tagSource: 'ON_COW',
      earTagCode: 'VN-1',
      weightKg: 412.5,
      temperature: null,
      healthy: null,
      signs: [],
      otherSigns: [],
      isolationBarnId: null,
    },
    {
      tagSource: 'STOCK',
      earTagCode: 'SC-01',
      weightKg: 390,
      temperature: 38.6,
      healthy: true,
      signs: [],
      otherSigns: [],
      isolationBarnId: null,
    },
  ]);
});
