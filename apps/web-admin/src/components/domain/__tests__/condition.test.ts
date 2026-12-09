/* eslint-disable lingui/no-unlocalized-strings */
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  UNASSESSED,
  addExtra,
  canTickWell,
  conditionHealthy,
  removeExtra,
  settle,
  toggleSign,
  toggleWell,
} from '../condition.ts';

test('toggleSign clears well and locks Khoẻ', () => {
  const well = toggleWell(UNASSESSED);
  assert.equal(well.well, true);
  assert.equal(conditionHealthy(well), true);

  const sick = toggleSign(well, 'COUGH');
  assert.equal(sick.well, false);
  assert.deepEqual(sick.signs, ['COUGH']);
  assert.equal(canTickWell(sick), false);
  assert.equal(conditionHealthy(sick), null);
});

test('toggleWell changes nothing while a sign is ticked', () => {
  const sick = toggleSign(UNASSESSED, 'DULL');
  const tried = toggleWell(sick);
  assert.deepEqual(tried, sick);
});

test('extra signs and settle clear well', () => {
  const withExtra = addExtra(toggleWell(UNASSESSED), ' Bỏ ăn nhẹ ', 5);
  assert.equal(withExtra.well, false);
  assert.deepEqual(withExtra.extra, ['Bỏ ăn nhẹ']);
  assert.equal(canTickWell(withExtra), false);

  const cleared = removeExtra(withExtra, 'Bỏ ăn nhẹ');
  assert.equal(canTickWell(cleared), true);

  const settled = settle(toggleWell(UNASSESSED), true);
  assert.equal(settled.well, false);
});
