import assert from 'node:assert/strict';
import test from 'node:test';
import { resolveBarnKpiStates } from '../barnKpiState.ts';

test('resolveBarnKpiStates returns green ok states when farm occupancy is balanced, healthy, on target, and all cattle assigned', () => {
  const states = resolveBarnKpiStates({
    occupancy: 24,
    capacity: 40,
    attentionSevere: 0,
    attentionModerate: 0,
    dailyGainKg: 0.85,
    unassignedCount: 0,
  });

  assert.deepEqual(states, {
    occupancy: { state: 'ok', icon: 'warehouse' },
    attention: { state: 'ok', icon: 'healthy' },
    gain: { state: 'ok', icon: 'up' },
    unassigned: { state: 'ok', icon: 'clear' },
  });
});

test('resolveBarnKpiStates reacts to empty barns, missing weigh-ins, near-full capacity, and moderate alerts', () => {
  const empty = resolveBarnKpiStates({
    occupancy: 0,
    capacity: 40,
    attentionSevere: 0,
    attentionModerate: 0,
    dailyGainKg: null,
    unassignedCount: 0,
  });
  assert.deepEqual(empty.occupancy, { state: 'muted', icon: 'warehouse' });
  assert.deepEqual(empty.gain, { state: 'muted', icon: 'none' });

  const warn = resolveBarnKpiStates({
    occupancy: 38,
    capacity: 40, // 95%
    attentionSevere: 0,
    attentionModerate: 2,
    dailyGainKg: 0.65,
    unassignedCount: 3,
  });
  assert.deepEqual(warn, {
    occupancy: { state: 'warn', icon: 'warehouse' },
    attention: { state: 'warn', icon: 'alert' },
    gain: { state: 'warn', icon: 'slow' },
    unassigned: { state: 'warn', icon: 'pending' },
  });
});

test('resolveBarnKpiStates escalates severe attention and non-positive gain to danger', () => {
  const severe = resolveBarnKpiStates({
    occupancy: 40,
    capacity: 40,
    attentionSevere: 1,
    attentionModerate: 4,
    dailyGainKg: -0.05,
    unassignedCount: 0,
  });

  assert.deepEqual(severe.attention, { state: 'danger', icon: 'alert' });
  assert.deepEqual(severe.gain, { state: 'danger', icon: 'down' });
});
