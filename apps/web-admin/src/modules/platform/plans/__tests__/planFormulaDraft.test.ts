import test from 'node:test';
import assert from 'node:assert/strict';
import {
  draftOfFormula,
  formulaFromDraft,
  parseDecimal,
  sameFormula,
  EMPTY_FORMULA,
} from '../planFormulaDraft.ts';

const f = {
  ...EMPTY_FORMULA,
  baseFeeVnd: 490000,
  perCowVnd: 15000,
  staffBase: 3,
  staffPerStep: 1,
  farms: 3,
  scanOn: true,
  scanPerCow: 1.5,
  botOn: true,
  botPerCow: 1,
};

test('parseDecimal takes comma or dot and rejects junk', () => {
  assert.equal(parseDecimal('1,5'), 1.5);
  assert.equal(parseDecimal('1.5'), 1.5);
  assert.equal(parseDecimal('0'), 0);
  assert.equal(parseDecimal(''), null);
  assert.equal(parseDecimal('1,5,2'), null);
  assert.equal(parseDecimal('abc'), null);
});
test('a formula survives the round trip through its draft', () => {
  const r = formulaFromDraft(draftOfFormula(f));
  assert.deepEqual(r.errors, {});
  assert.deepEqual(r.formula, f);
  assert.ok(sameFormula(r.formula!, f));
});
test('decimals show with a comma', () => {
  assert.equal(draftOfFormula(f).scanPerCow, '1,5');
});
test('errors name the field', () => {
  const d = { ...draftOfFormula(f), perCowVnd: '', farms: '0', stepCows: '0', botPerCow: '-1' };
  const r = formulaFromDraft(d);
  assert.equal(r.formula, null);
  assert.deepEqual(Object.keys(r.errors).sort(), ['botPerCow', 'farms', 'perCowVnd', 'stepCows']);
});
test('a switched-off AI group does not block saving on its blank numbers', () => {
  const d = { ...draftOfFormula(f), scanOn: false, scanBase: '', scanPerCow: '' };
  const r = formulaFromDraft(d);
  assert.deepEqual(r.errors, {});
  assert.equal(r.formula?.scanBase, 0);
});
