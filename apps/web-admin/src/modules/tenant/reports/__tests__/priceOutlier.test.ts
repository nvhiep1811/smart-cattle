import assert from 'node:assert/strict';
import test from 'node:test';
import { detectOutlierGroups, isPriceOutlier, priceDeviationMultiplier } from '../priceOutlier.ts';

test('normal market price rises and drops within 3x are never flagged as outliers', () => {
  assert.equal(isPriceOutlier(312_500, 312_500), false);
  assert.equal(isPriceOutlier(380_000, 312_500), false); // +22% market rise
  assert.equal(isPriceOutlier(240_000, 312_500), false); // -23% market drop
  assert.equal(isPriceOutlier(900_000, 312_500), false); // 2.88x still below 3x
  assert.equal(isPriceOutlier(110_000, 312_500), false); // 0.35x still above 1/3
});

test('extreme typo swings (>3x or <1/3) are flagged with accurate multiplier', () => {
  assert.equal(isPriceOutlier(3_127_888, 312_500), true);
  assert.equal(priceDeviationMultiplier(3_127_888, 312_500), 10);
  assert.equal(isPriceOutlier(31_250, 312_500), true);
  assert.equal(priceDeviationMultiplier(31_250, 312_500), 10);
});

test('detectOutlierGroups scopes date range tightly to active outlier logs only', () => {
  const medianMap = new Map<string, number | null>([['f1', 312_500]]);
  const groups = detectOutlierGroups(
    [
      {
        status: 'ACTIVE',
        fedAt: '2026-11-28T07:00:00',
        feedTypeId: 'f1',
        feedTypeName: 'Feed A',
        unit: 'bao',
        unitPrice: 312_500,
      },
      {
        status: 'ACTIVE',
        fedAt: '2026-11-29T22:17:00',
        feedTypeId: 'f1',
        feedTypeName: 'Feed A',
        unit: 'bao',
        unitPrice: 3_127_888,
      },
      {
        status: 'ACTIVE',
        fedAt: '2026-11-30T06:59:00',
        feedTypeId: 'f1',
        feedTypeName: 'Feed A',
        unit: 'bao',
        unitPrice: 3_127_888,
      },
      {
        status: 'VOIDED',
        fedAt: '2026-11-20T06:00:00',
        feedTypeId: 'f1',
        feedTypeName: 'Feed A',
        unit: 'bao',
        unitPrice: 9_999_999,
      },
    ],
    medianMap,
  );
  assert.equal(groups.length, 1);
  assert.equal(groups[0].outlierCount, 2);
  assert.equal(groups[0].fromDay, '2026-11-29');
  assert.equal(groups[0].toDayExclusive, '2026-12-01');
  assert.equal(groups[0].maxMultiplier, 10);
});
