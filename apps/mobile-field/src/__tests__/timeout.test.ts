import { test } from 'node:test';
import assert from 'node:assert/strict';
import { withTimeout } from '../lib/timeout.ts';

test('withTimeout resolves with work value when work settles before ms', async () => {
  const fastPromise = new Promise<string>((resolve) =>
    setTimeout(() => resolve('fast_result'), 20),
  );
  const res = await withTimeout(fastPromise, 200, 'fallback', 'Test Fast Promise');
  assert.equal(res, 'fast_result');
});

test('withTimeout resolves with fallback when work exceeds ms', async () => {
  const slowPromise = new Promise<string>((resolve) =>
    setTimeout(() => resolve('slow_result'), 300),
  );
  const res = await withTimeout(slowPromise, 30, 'fallback_value', 'Test Slow Promise');
  assert.equal(res, 'fallback_value');
});

test('withTimeout propagates rejection if work rejects before timeout', async () => {
  const failingPromise = new Promise<string>((_, reject) =>
    setTimeout(() => reject(new Error('Network error')), 10),
  );
  await assert.rejects(() => withTimeout(failingPromise, 200, 'fallback', 'Test Failing Promise'), {
    message: 'Network error',
  });
});
