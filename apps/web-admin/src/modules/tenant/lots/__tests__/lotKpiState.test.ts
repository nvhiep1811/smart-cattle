import assert from 'node:assert/strict';
import test from 'node:test';
import { countOverdueLots, resolveLotKpiStates } from '../lotKpiState.ts';

test('countOverdueLots counts only active lots whose planned end date has passed', () => {
  assert.equal(
    countOverdueLots([
      { done: false, left: -3 },
      { done: false, left: 0 },
      { done: false, left: 12 },
      { done: false, left: null },
      { done: true, left: -10 },
    ]),
    1,
  );
  assert.equal(countOverdueLots([]), 0);
});

test('resolveLotKpiStates returns green ok states when lots are healthy, on target, funded, and profitable', () => {
  const states = resolveLotKpiStates({
    activeLots: 2,
    overdueLots: 0,
    adg: 0.95,
    spent: 120_000_000,
    finished: 45_000_000,
  });

  assert.deepEqual(states, {
    active: { state: 'ok', icon: 'active' },
    adg: { state: 'ok', icon: 'up' },
    spent: { state: 'ok', icon: 'active' },
    finished: { state: 'ok', icon: 'profit' },
  });
});

test('resolveLotKpiStates reacts to empty, loading, and break-even states', () => {
  const states = resolveLotKpiStates({
    activeLots: 0,
    overdueLots: 0,
    adg: null,
    spent: null,
    finished: null,
  });

  assert.deepEqual(states, {
    active: { state: 'muted', icon: 'empty' },
    adg: { state: 'muted', icon: 'none' },
    spent: { state: 'loading', icon: 'loading' },
    finished: { state: 'muted', icon: 'none' },
  });

  const breakEven = resolveLotKpiStates({
    activeLots: 0,
    overdueLots: 0,
    adg: 0.8,
    spent: 0,
    finished: 0,
  });
  assert.deepEqual(breakEven.adg, { state: 'ok', icon: 'up' });
  assert.deepEqual(breakEven.spent, { state: 'muted', icon: 'empty' });
  assert.deepEqual(breakEven.finished, { state: 'muted', icon: 'even' });
});

test('resolveLotKpiStates flags overdue lots, slow/negative gain, unrecorded active spending, and finished losses', () => {
  const warnStates = resolveLotKpiStates({
    activeLots: 3,
    overdueLots: 1,
    adg: 0.79,
    spent: 0,
    finished: -5_000_000,
  });

  assert.deepEqual(warnStates, {
    active: { state: 'warn', icon: 'overdue' },
    adg: { state: 'warn', icon: 'slow' },
    spent: { state: 'warn', icon: 'empty' },
    finished: { state: 'danger', icon: 'loss' },
  });

  const zeroGain = resolveLotKpiStates({
    activeLots: 1,
    overdueLots: 0,
    adg: 0,
    spent: 10_000,
    finished: 1,
  });
  assert.deepEqual(zeroGain.adg, { state: 'danger', icon: 'down' });

  const negativeGain = resolveLotKpiStates({
    activeLots: 1,
    overdueLots: 0,
    adg: -0.12,
    spent: 10_000,
    finished: 1,
  });
  assert.deepEqual(negativeGain.adg, { state: 'danger', icon: 'down' });
});
