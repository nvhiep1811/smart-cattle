import assert from 'node:assert/strict';
import test from 'node:test';
import {
  clampCows,
  meterIncluded,
  meterRatio,
  meterTone,
  minCows,
  monthlyOf,
  orderedMeters,
} from '../accountModel.ts';

test('ratio and tone follow the 85% and over-limit thresholds', () => {
  assert.equal(meterRatio({ used: 132, limit: 200 }), 0.66);
  assert.equal(meterTone({ used: 132, limit: 200 }), 'ok');
  assert.equal(meterTone({ used: 170, limit: 200 }), 'warn');
  assert.equal(meterTone({ used: 200, limit: 200 }), 'warn');
  assert.equal(meterTone({ used: 201, limit: 200 }), 'full');
  assert.equal(meterTone({ used: 5, limit: null }), 'ok');
});

test('an unlimited or empty limit never divides by zero', () => {
  assert.equal(meterRatio({ used: 5, limit: null }), 0);
  assert.equal(meterRatio({ used: 5, limit: 0 }), 0);
  assert.equal(meterIncluded({ limit: 0 }), false);
  assert.equal(meterIncluded({ limit: null }), true);
  assert.equal(meterIncluded({ limit: 3 }), true);
});

test('meters come back in canvas order with scan and bot kept apart', () => {
  const keys = orderedMeters([
    { key: 'farms', used: 2, limit: 3 },
    { key: 'bot', used: 1, limit: 2 },
    { key: 'cows', used: 1, limit: 2 },
    { key: 'scan', used: 1, limit: 2 },
    { key: 'staff', used: 1, limit: 2 },
  ]).map((m) => m.key);
  assert.deepEqual(keys, ['cows', 'staff', 'scan', 'bot', 'farms']);
});

test('the herd picker never goes below what is kept, rounded up to the step', () => {
  assert.equal(minCows(132), 150);
  assert.equal(minCows(0), 50);
  assert.equal(minCows(200), 200);
  assert.equal(clampCows(100, 132), 150);
  assert.equal(clampCows(5000, 132), 1000);
  assert.equal(clampCows(250, 132), 250);
});

test('monthly reading rounds to thousands and is zero for a free plan', () => {
  assert.equal(monthlyOf(3_490_000), 291_000);
  assert.equal(monthlyOf(0), 0);
});
