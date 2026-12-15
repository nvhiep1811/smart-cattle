import assert from 'node:assert/strict';
import test from 'node:test';
import { computePeriodSavings, quoteYearlyPrice } from '../fixedPlanModel.ts';

test('a percentage is applied to twelve monthly payments and follows price edits', () => {
  const target = { percent: '20' };
  assert.equal(quoteYearlyPrice('10.000', target).priceVnd, 96_000);
  assert.equal(quoteYearlyPrice('199000', target).priceVnd, 1_910_400);
  assert.equal(quoteYearlyPrice('10000', { percent: '0' }).priceVnd, 120_000);
});

test('custom percentages use decimal commas or dots, rounding only the final VND price', () => {
  for (const percent of ['12,50', '12.5']) {
    assert.equal(quoteYearlyPrice('101', { percent }).priceVnd, 1_061);
  }
  assert.equal(quoteYearlyPrice('10000', { percent: '99.99' }).priceVnd, 12);
});

test('two free months means exactly ten payments, not a rounded 16.67% discount', () => {
  const price = quoteYearlyPrice('199000', { freeMonths: '2' }).priceVnd;
  assert.equal(price, 1_990_000);
  assert.equal(computePeriodSavings(199_000, price).payTenMonths, true);
  assert.equal(quoteYearlyPrice('199000', { percent: '16,67' }).priceVnd, 1_989_920);
});

test('rejects invalid or excessive percentages and missing monthly prices', () => {
  for (const percent of ['', '-1', '100', '12.345', '10,2.3', '1e1', 'abc']) {
    assert.equal(quoteYearlyPrice('10000', { percent }).error, 'percent');
  }
  for (const monthly of ['', '0', '-1', 'abc', '1000000000000']) {
    assert.equal(quoteYearlyPrice(monthly, { percent: '15' }).error, 'monthly');
  }
});

test('never offers a zero or out-of-range annual amount for a paid plan', () => {
  assert.equal(quoteYearlyPrice('1', { percent: '99.99' }).error, 'yearly');
  assert.equal(quoteYearlyPrice('999999999999', { freeMonths: '2' }).error, 'yearly');
  assert.equal(quoteYearlyPrice('999999999999', { percent: '95' }).priceVnd, 599_999_999_999);
});

test('free months are deducted from the same twelve-month term at the current monthly rate', () => {
  for (let n = 0; n <= 11; n++) {
    const target = { freeMonths: String(n) };
    assert.equal(quoteYearlyPrice('10000', target).priceVnd, (12 - n) * 10_000);
    assert.equal(quoteYearlyPrice('199000', target).priceVnd, (12 - n) * 199_000);
  }
});

test('free months reject fractional, negative and full-year discounts', () => {
  for (const freeMonths of ['', '3,5', '2.5', 'abc', '-1', '12', '13', '1e1']) {
    assert.equal(quoteYearlyPrice('10000', { freeMonths }).error, 'months');
  }
});
