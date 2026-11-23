import { test } from 'node:test';
import assert from 'node:assert/strict';
import { retryDelay } from '../lib/retryAfter.ts';

test('retryDelay waits the seconds the server names', () => {
  assert.equal(retryDelay('13', 0), 13_000);
  assert.equal(retryDelay(' 1 ', 2), 1_000);
});

test('retryDelay never waits past the server window, nor less than a second', () => {
  assert.equal(retryDelay('600', 0), 60_000);
  assert.equal(retryDelay('0', 0), 1_000);
});

test('retryDelay backs off a little more each time when the server names no wait', () => {
  assert.equal(retryDelay(null, 0), 1_000);
  assert.equal(retryDelay(null, 2), 3_000);
  assert.equal(retryDelay('soon', 1), 2_000);
});
