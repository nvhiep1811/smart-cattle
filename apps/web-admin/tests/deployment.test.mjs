import assert from 'node:assert/strict';
import test from 'node:test';
import { recoverPreload } from '../src/config/preloadRecovery.ts';

test('a lost Vite chunk triggers at most one reload in the recovery window', () => {
  const items = new Map();
  const storage = {
    getItem: (key) => items.get(key) ?? null,
    setItem: (key, value) => items.set(key, value),
  };
  assert.equal(recoverPreload(storage, '/app/assistant', 100_000), true);
  assert.equal(recoverPreload(storage, '/app/assistant', 103_000), false);
  assert.equal(recoverPreload(storage, '/app/assistant', 170_000), true);
  assert.equal(
    recoverPreload(
      {
        getItem: () => {
          throw Error('storage blocked');
        },
      },
      '/',
      100_000,
    ),
    false,
  );
});
