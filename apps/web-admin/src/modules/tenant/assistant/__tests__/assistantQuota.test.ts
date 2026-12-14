import test from 'node:test';
import assert from 'node:assert/strict';
import { agentResetAt, hasAgentUpgrade } from '../assistantQuota.ts';

const month = '2027-01-01T00:00:00Z';
const reset = '2026-12-15T09:12:00Z';

test('the current AI window wins over the monthly ledger, including an idle window', () => {
  assert.equal(agentResetAt({ windowHours: 5, windowResetsAt: reset }, month), reset);
  assert.equal(agentResetAt({ windowHours: 5 }, month), null);
  assert.equal(agentResetAt({ windowResetsAt: reset }, month), reset);
  assert.equal(agentResetAt({}, month), month);
  assert.equal(agentResetAt(undefined, month), null);
});

test('only offer a higher published tier that increases the assistant quota', () => {
  const standard = {
    id: 's',
    tierRank: 1,
    purchasable: true,
    fixedPolicy: { botOn: true, aiAgentWindowLimit: 50 },
  };
  const pro = {
    ...standard,
    id: 'p',
    tierRank: 2,
    fixedPolicy: { botOn: true, aiAgentWindowLimit: 200 },
  };
  const plans = [standard, pro];
  assert.equal(hasAgentUpgrade(plans, 's', 50), true);
  assert.equal(hasAgentUpgrade(plans, 'p', 200), false);
  assert.equal(hasAgentUpgrade(plans, 's', 200), false);
  assert.equal(hasAgentUpgrade(plans, 'unknown', 50), false);
  assert.equal(hasAgentUpgrade([standard, { ...pro, purchasable: false }], 's', 50), false);
});
