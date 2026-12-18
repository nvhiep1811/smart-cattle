import assert from 'node:assert/strict';
import test from 'node:test';
import { scopedHerd, turnReference, adviceUnavailable } from '../agentResult.ts';

test('a single row is scoped only when the farm totals are absent', () => {
  const row = {
    id: '0982c31c-7add-4a96-9347-b0d559814263',
    name: 'Brahman · 09/12',
    cattleCount: 1,
  };
  assert.equal(scopedHerd({ byProductionBatch: [row] })?.name, row.name);
  assert.equal(scopedHerd({ byBarn: [{ ...row, cattleCount: 0 }] })?.count, 0);
  assert.equal(scopedHerd({ byProductionBatch: [row], activeCattleCount: 2 }), null);
  assert.equal(scopedHerd({ byBarn: [row], byProductionBatch: [row] }), null);
});

test('fallback is not a generated answer even on HTTP success', () => {
  assert.equal(adviceUnavailable({ generation: 'FALLBACK' }), true);
  assert.equal(adviceUnavailable({ generation: 'GENERATED' }), false);
});

test('reference never exposes the key and matches the Core SHA-256 prefix', async () => {
  assert.equal(await turnReference('abc'), 'ba7816bf8f01');
});
