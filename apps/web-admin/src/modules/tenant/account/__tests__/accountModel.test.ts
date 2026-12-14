import assert from 'node:assert/strict';
import test from 'node:test';
import {
  canChangeToPlan,
  clampCows,
  matchesSchedule,
  planQuoteInput,
  renewalInput,
  nextMeterTick,
  formatSavingsPercent,
  isFixedCatalog,
  isFixedPlan,
  isWindowMeter,
  meterIncluded,
  meterRatio,
  meterTone,
  minCows,
  monthlyOf,
  orderedMeters,
  periodPriceOf,
  windowCountdown,
  windowHoursOf,
} from '../accountModel.ts';

test('the default plan is comparison-only, even if marked purchasable', () => {
  assert.equal(canChangeToPlan({ defaultPlan: true, purchasable: false }), false);
  assert.equal(canChangeToPlan({ defaultPlan: true, purchasable: true }), false);
  assert.equal(canChangeToPlan({ defaultPlan: false, purchasable: false }), false);
  assert.equal(canChangeToPlan({ defaultPlan: false, purchasable: true }), true);
});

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

test('fixed-period detection, window meter parsing, countdown, and server savings formatting', () => {
  assert.equal(isFixedPlan({ pricingModel: 'FIXED_PERIOD' }), true);
  assert.equal(isFixedPlan({ pricingModel: 'LEGACY_FORMULA' }), false);
  assert.equal(
    isFixedCatalog([{ pricingModel: 'LEGACY_FORMULA' }, { pricingModel: 'FIXED_PERIOD' }]),
    true,
  );
  assert.equal(isFixedCatalog([{ pricingModel: 'LEGACY_FORMULA' }]), false);

  const plan = {
    billingPeriods: [
      {
        billingPeriodMonths: 1 as const,
        priceVnd: 199_000,
        currency: 'VND' as const,
        priceRevision: 1,
      },
      {
        billingPeriodMonths: 12 as const,
        priceVnd: 1_990_000,
        currency: 'VND' as const,
        priceRevision: 2,
      },
    ],
  };
  assert.equal(periodPriceOf(plan, 1)?.priceVnd, 199_000);
  assert.equal(periodPriceOf(plan, 12)?.priceRevision, 2);

  assert.equal(isWindowMeter({ resets: 'WINDOW_5H' }), true);
  assert.equal(isWindowMeter({ resets: 'MONTHLY' }), false);
  assert.equal(windowHoursOf({ resets: 'WINDOW_5H' }), 5);
  assert.equal(windowHoursOf({ resets: 'WINDOW_6H' }), 6);

  const now = Date.parse('2026-10-15T10:00:00Z');
  assert.deepEqual(windowCountdown('2026-10-15T14:25:00Z', now), { hours: 4, minutes: 25 });
  assert.deepEqual(windowCountdown('2026-10-15T10:00:20Z', now), { hours: 0, minutes: 1 });
  assert.equal(windowCountdown('2026-10-15T09:59:59Z', now), null);
  assert.equal(windowCountdown(null, now), null);

  assert.equal(formatSavingsPercent(16.67), '16,67%');
  assert.equal(formatSavingsPercent(20), '20%');
  assert.equal(formatSavingsPercent(0), null);
  assert.equal(formatSavingsPercent(null), null);
});

test('mixed catalogs use the pricing model of each individual plan', () => {
  const fixed = { id: 'std', pricingModel: 'FIXED_PERIOD' as const };
  const legacy = { id: 'old', pricingModel: 'LEGACY_FORMULA' as const };
  assert.deepEqual(planQuoteInput(fixed, 150, 1), { planId: 'std', billingPeriodMonths: 1 });
  assert.deepEqual(planQuoteInput(legacy, 150, 1), { planId: 'old', cows: 150 });
  assert.deepEqual(planQuoteInput(fixed, null, 12), { planId: 'std', billingPeriodMonths: 12 });
});

test('a booking changes the renewal plan and period even across pricing models', () => {
  const current = { id: 'old', cows: 150, billingPeriodMonths: null };
  const next = { planId: 'std', billingPeriodMonths: 12 as const, cows: null };
  assert.deepEqual(renewalInput(current, next), { planId: 'std', billingPeriodMonths: 12 });
  assert.deepEqual(renewalInput(current, null), { planId: 'old', cows: 150 });
  assert.deepEqual(renewalInput(current, null, { pricingModel: 'FIXED_PERIOD' }), {
    planId: 'old',
    billingPeriodMonths: 12,
  });
  assert.equal(matchesSchedule(next, { planId: 'std', billingPeriodMonths: 1 }), false);
  assert.equal(matchesSchedule(next, { planId: 'std', billingPeriodMonths: 12 }), true);
  assert.equal(matchesSchedule(next, { planId: 'std', cows: 150 }), false);
  assert.equal(matchesSchedule({ planId: 'old', cows: 100 }, { planId: 'old', cows: 150 }), false);
});

test('meter timer ticks on the next displayed minute or expiry and stops when idle', () => {
  const now = Date.parse('2026-12-15T07:00:00Z');
  const at = (ms: number) => new Date(now + ms).toISOString();
  assert.equal(nextMeterTick([at(121000), at(30000)], now), 1000);
  assert.equal(nextMeterTick([at(60000), at(30000)], now), 30000);
  assert.equal(nextMeterTick([at(0), null, undefined, 'invalid'], now), null);
});
