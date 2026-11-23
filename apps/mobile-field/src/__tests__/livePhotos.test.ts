import assert from 'node:assert/strict';
import test from 'node:test';
import { libraryAllowed } from '../features/health/utils/livePhotos.ts';

test('photos of a cow are taken live: the library only on the web test build', () => {
  assert.equal(libraryAllowed('ios', '1'), false);
  assert.equal(libraryAllowed('android', '1'), false);
  assert.equal(libraryAllowed('web', undefined), false);
  assert.equal(libraryAllowed('web', '0'), false);
  assert.equal(libraryAllowed('web', '1'), true);
});
