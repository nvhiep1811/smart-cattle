import test from 'node:test';
import assert from 'node:assert/strict';
import { quotePlan, type PlanFormula } from '../planFormulaModel.ts';

const base = {
  freeCows: 0,
  staffBase: 3,
  staffPerStep: 1,
  farms: 3,
  scanOn: true,
  scanBase: 0,
  scanPerCow: 1.5,
  botOn: true,
  botBase: 0,
  botPerCow: 1,
  fcrReport: true,
  lotProfit: true,
  stepCows: 50,
} as const;
const basic: PlanFormula = {
  ...base,
  baseFeeVnd: 0,
  perCowVnd: 10000,
  freeCows: 50,
  staffBase: 2,
  farms: 1,
  scanPerCow: 1,
  botPerCow: 0.4,
  fcrReport: false,
  lotProfit: false,
};
const standard: PlanFormula = { ...base, baseFeeVnd: 490000, perCowVnd: 15000 };
const pro: PlanFormula = {
  ...base,
  baseFeeVnd: 990000,
  perCowVnd: 25000,
  staffBase: 2,
  staffPerStep: 2,
  farms: 10,
  scanPerCow: 4,
  botPerCow: 2.5,
};

test('standard for 200 cows', () => {
  const q = quotePlan(standard, 200);
  assert.deepEqual(
    [q.priceVnd, q.staffSeats, q.aiVisionMonthly, q.aiAgentMonthly, q.farms],
    [3_490_000, 7, 300, 200, 3],
  );
});
test('standard for 250 cows', () => {
  const q = quotePlan(standard, 250);
  assert.deepEqual(
    [q.priceVnd, q.staffSeats, q.aiVisionMonthly, q.aiAgentMonthly],
    [4_240_000, 8, 375, 250],
  );
});
test('basic charges only above the free fifty', () => {
  assert.equal(quotePlan(basic, 200).priceVnd, 1_500_000);
  assert.equal(quotePlan(basic, 50).priceVnd, 0);
  const q = quotePlan(basic, 50);
  assert.deepEqual([q.staffSeats, q.aiVisionMonthly, q.aiAgentMonthly], [3, 50, 20]);
  assert.deepEqual(
    [quotePlan(basic, 200).staffSeats, quotePlan(basic, 200).aiAgentMonthly],
    [6, 80],
  );
});
test('pro for 200 cows', () => {
  const q = quotePlan(pro, 200);
  assert.deepEqual(
    [q.priceVnd, q.staffSeats, q.aiVisionMonthly, q.aiAgentMonthly],
    [5_990_000, 10, 800, 500],
  );
});
test('AI switched off means null', () => {
  const q = quotePlan({ ...standard, scanOn: false, botOn: false }, 200);
  assert.equal(q.aiVisionMonthly, null);
  assert.equal(q.aiAgentMonthly, null);
});
test('rounds half up', () => {
  assert.equal(quotePlan({ ...standard, stepCows: 25, botPerCow: 0.4 }, 125).aiAgentMonthly, 50);
  assert.equal(quotePlan({ ...standard, stepCows: 25, botPerCow: 0.01 }, 150).aiAgentMonthly, 2); // 1.5 → 2
});
test('rejects zero cows and cows off the step', () => {
  assert.throws(() => quotePlan(standard, 0));
  assert.throws(() => quotePlan(standard, 120));
  assert.throws(() => quotePlan(basic, 75));
});
