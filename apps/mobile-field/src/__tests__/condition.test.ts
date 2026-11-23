import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  addExtra,
  canTickWell,
  conditionHealthy,
  removeExtra,
  settle,
  toggleSign,
  toggleWell,
  UNASSESSED,
} from '../features/health/utils/condition.ts';

describe('Tình trạng: Khoẻ never goes with signs', () => {
  it('starts not assessed: neither Khoẻ nor a sign, and sends no healthy', () => {
    assert.deepEqual(UNASSESSED, { well: false, signs: [], extra: [] });
    assert.equal(conditionHealthy(UNASSESSED), null);
  });

  it('ticks Khoẻ and takes it off again', () => {
    const well = toggleWell(UNASSESSED);
    assert.deepEqual(well, { well: true, signs: [], extra: [] });
    assert.equal(conditionHealthy(well), true);
    assert.deepEqual(toggleWell(well), UNASSESSED);
  });

  it('a sign ticked on a Khoẻ cow takes Khoẻ off', () => {
    const c = toggleSign(toggleWell(UNASSESSED), 'DULL');
    assert.deepEqual(c, { well: false, signs: ['DULL'], extra: [] });
    assert.equal(conditionHealthy(c), null);
  });

  it('while a sign is ticked Khoẻ cannot be pressed, and pressing it changes nothing', () => {
    const sick = toggleSign(UNASSESSED, 'DULL');
    assert.equal(canTickWell(sick), false);
    assert.equal(toggleWell(sick), sick);
    const typed = addExtra(UNASSESSED, 'Ho khan', 10);
    assert.equal(canTickWell(typed), false);
    assert.equal(toggleWell(typed), typed);
  });

  it('once every sign is taken off, Khoẻ can be pressed again', () => {
    const c = removeExtra(
      toggleSign(toggleSign(addExtra(UNASSESSED, 'Ho khan', 10), 'DULL'), 'DULL'),
      'Ho khan',
    );
    assert.deepEqual(c, UNASSESSED);
    assert.equal(canTickWell(c), true);
  });

  it('a typed sign is trimmed, kept once whatever its case, and capped', () => {
    let c = addExtra(UNASSESSED, '  Sưng mí mắt ', 2);
    c = addExtra(c, 'sưng mí mắt', 2);
    c = addExtra(c, '   ', 2);
    c = addExtra(c, 'Ho khan', 2);
    c = addExtra(c, 'Chảy dãi', 2);
    assert.deepEqual(c.extra, ['Sưng mí mắt', 'Ho khan']);
    assert.equal(addExtra(toggleWell(UNASSESSED), 'Ho khan', 2).well, false);
  });

  it('a sign of illness the server sees takes Khoẻ off; without one, nothing changes', () => {
    const well = toggleWell(UNASSESSED);
    assert.deepEqual(settle(well, true), UNASSESSED);
    assert.equal(settle(well, false), well);
    const sick = toggleSign(UNASSESSED, 'DULL');
    assert.equal(settle(sick, true), sick);
  });
});
