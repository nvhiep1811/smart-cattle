import test from 'node:test';
import assert from 'node:assert/strict';
import { computePeriodSavings, parseFixedDraft, type FixedPlanDraft } from '../fixedPlanModel.ts';

test('Standard 199k monthly / 1.990k yearly matches exact VND savings table', () => {
  const s = computePeriodSavings(199_000, 1_990_000);
  assert.equal(s.twelveMonthRetailVnd, 2_388_000);
  assert.equal(s.monthlyEquivalentRoundedVnd, 165_833);
  assert.equal(s.yearlySavingsVnd, 398_000);
  assert.equal(s.monthlySavingsRoundedVnd, 33_167);
  assert.equal(s.savingsPercentRounded, 16.67);
  assert.equal(s.hasSavings, true);
  assert.equal(s.payTenMonths, true);
  assert.equal(s.warnNoSavings, false);
});

test('Professional 399k monthly / 3.990k yearly matches exact VND savings table', () => {
  const s = computePeriodSavings(399_000, 3_990_000);
  assert.equal(s.twelveMonthRetailVnd, 4_788_000);
  assert.equal(s.monthlyEquivalentRoundedVnd, 332_500);
  assert.equal(s.yearlySavingsVnd, 798_000);
  assert.equal(s.monthlySavingsRoundedVnd, 66_500);
  assert.equal(s.savingsPercentRounded, 16.67);
  assert.equal(s.hasSavings, true);
  assert.equal(s.payTenMonths, true);
  assert.equal(s.warnNoSavings, false);
});

test('yearly price >= 12 * monthly warns admin and hides savings percent', () => {
  const eq = computePeriodSavings(200_000, 2_400_000);
  assert.equal(eq.hasSavings, false);
  assert.equal(eq.warnNoSavings, true);
  assert.equal(eq.savingsPercentRounded, null);

  const over = computePeriodSavings(200_000, 2_500_000);
  assert.equal(over.hasSavings, false);
  assert.equal(over.warnNoSavings, true);
  assert.equal(over.savingsPercentRounded, null);
});

test('Free 0 / 0 reports no savings and no warning', () => {
  const s = computePeriodSavings(0, 0);
  assert.equal(s.hasSavings, false);
  assert.equal(s.warnNoSavings, false);
  assert.equal(s.savingsPercentRounded, null);
});

test('parseFixedDraft enforces Free zero price and active paid positive price', () => {
  const base: FixedPlanDraft = {
    tierRank: '1',
    monthlyPriceVnd: '199000',
    monthlyStatus: 'ACTIVE',
    yearlyPriceVnd: '1990000',
    yearlyStatus: 'ACTIVE',
    scanOn: true,
    aiVisionWindowLimit: '200',
    botOn: true,
    aiAgentWindowLimit: '50',
    aiWindowHours: '5',
    fcrReport: true,
    lotProfit: true,
    prioritySupport: false,
  };
  assert.deepEqual(parseFixedDraft(base, false).errors, {});
  assert.equal(
    parseFixedDraft({ ...base, monthlyPriceVnd: '0' }, false).errors.monthlyPriceVnd,
    'active_must_be_positive',
  );
  assert.equal(parseFixedDraft(base, true).errors.monthlyPriceVnd, 'free_must_be_zero');
  assert.equal(
    parseFixedDraft({ ...base, aiWindowHours: '0' }, false).errors.aiWindowHours,
    'invalid',
  );
});
