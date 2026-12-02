import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  computePhotoResize,
  EVIDENCE_PHOTO_PRESET,
  needsEvidenceCompression,
  SCAN_PHOTO_PRESET,
} from '../utils/photoCompression.ts';

test('presets keep evidence photos compact at 1280px and AI scan sharper at 1600px', () => {
  assert.equal(EVIDENCE_PHOTO_PRESET.maxEdge, 1280);
  assert.ok(EVIDENCE_PHOTO_PRESET.compress > 0.7 && EVIDENCE_PHOTO_PRESET.compress <= 0.82);
  assert.equal(SCAN_PHOTO_PRESET.maxEdge, 1600);
});

test('computePhotoResize shrinks landscape images by width and portrait by height', () => {
  assert.deepEqual(computePhotoResize(4032, 3024, 1280), { width: 1280 });
  assert.deepEqual(computePhotoResize(3024, 4032, 1280), { height: 1280 });
  assert.deepEqual(computePhotoResize(2000, 2000, 1280), { width: 1280 });
});

test('computePhotoResize returns null when image is already within maxEdge or invalid', () => {
  assert.equal(computePhotoResize(1280, 960, 1280), null);
  assert.equal(computePhotoResize(800, 600, 1280), null);
  assert.equal(computePhotoResize(0, 0, 1280), null);
});

test('needsEvidenceCompression skips double-encoding already-compressed evidence JPEGs', () => {
  assert.equal(
    needsEvidenceCompression(
      { uri: 'file:///docs/evidence/task-1/0-170000.jpg', width: 1280, height: 960 },
      1280,
    ),
    false,
  );
  assert.equal(
    needsEvidenceCompression(
      { uri: 'file:///docs/evidence/task-1/0-170000.jpg', width: 4032, height: 3024 },
      1280,
    ),
    true,
  );
  assert.equal(
    needsEvidenceCompression(
      { uri: 'file:///cache/picked.heic', width: 1000, height: 800 },
      1280,
    ),
    true,
  );
  assert.equal(
    needsEvidenceCompression(
      { uri: 'file:///cache/picked.jpg', width: 0, height: 0 },
      1280,
    ),
    true,
  );
});
