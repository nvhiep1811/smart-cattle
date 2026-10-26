import { test } from 'node:test';
import assert from 'node:assert/strict';
import { type } from '../theme/typography.ts';

test('type calculates scaled fontSize, lineHeight and letterSpacing', () => {
  const identityScale = (n: number) => n;
  const style = type(identityScale, 16, 24, 0.02);

  assert.equal(style.fontSize, 16);
  assert.equal(style.lineHeight, 24);
  assert.equal(style.letterSpacing, 0.32);
});

test('type enforces minimum 1.16x line-height ratio for Vietnamese tone diacritics', () => {
  const identityScale = (n: number) => n;
  // If requested lineHeight is unrealistically tight (e.g. 17 for a 16px font):
  const tightStyle = type(identityScale, 16, 17);
  // Must enforce at least Math.round(16 * 1.16) = 19
  assert.equal(tightStyle.fontSize, 16);
  assert.ok(
    (tightStyle.lineHeight ?? 0) >= Math.round(16 * 1.16),
    `LineHeight (${tightStyle.lineHeight}) must be >= ${Math.round(16 * 1.16)}`,
  );
});

test('type scales gracefully with custom factor', () => {
  const halfScale = (n: number) => Math.round(n * 0.5 * 2) / 2;
  const style = type(halfScale, 20);

  assert.equal(style.fontSize, 10);
  assert.ok((style.lineHeight ?? 0) >= 12);
});
