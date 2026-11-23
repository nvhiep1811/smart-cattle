import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { barnChoices, filterCattle, withBarns } from '../features/cattle/utils/cattleHelpers.ts';

// GET /cattle gives each cow its barnId only; the names come from GET /barns.
const BARNS = [
  { id: 'b1', name: 'Chuồng A - Vỗ béo' },
  { id: 'b2', name: 'Chuồng B - Bò tơ' },
  { id: 'iso', name: 'Chuồng cách ly' },
];
const COWS = [
  { id: '1', code: 'SC-27001', barnId: 'b1' },
  { id: '2', code: 'SC-27020', barnId: 'b2' },
  { id: '3', code: 'SC-27030', barnId: null },
];

describe('herd by barn', () => {
  it('names each cow its barn from the farm barns', () => {
    const named = withBarns(COWS, BARNS);
    assert.deepEqual(
      named.map((c) => c.barnName),
      ['Chuồng A - Vỗ béo', 'Chuồng B - Bò tơ', null],
    );
  });

  it('offers only the barns that hold cows, in the farm order', () => {
    assert.deepEqual(barnChoices(COWS, BARNS), [
      { id: 'b1', name: 'Chuồng A - Vỗ béo' },
      { id: 'b2', name: 'Chuồng B - Bò tơ' },
    ]);
  });

  it('filters by the barn picked and by the ear tag typed', () => {
    assert.deepEqual(
      filterCattle(COWS, '', 'b2').map((c) => c.code),
      ['SC-27020'],
    );
    assert.deepEqual(
      filterCattle(COWS, '270', null).map((c) => c.code),
      ['SC-27001', 'SC-27020', 'SC-27030'],
    );
    assert.deepEqual(filterCattle(COWS, '27030', 'b1'), []);
  });
});
