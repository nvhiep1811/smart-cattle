import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  cleanCode,
  formatCode,
  codeFromScan,
  CODE_LENGTH,
} from '../features/auth/utils/activationCode.ts';

test('CODE_LENGTH is 8 characters', () => {
  assert.equal(CODE_LENGTH, 8);
});

test('cleanCode strips ambiguous characters (0, O, 1, I) and keeps valid base32 alphabet', () => {
  // 0, O, 1, I must be stripped
  assert.equal(cleanCode('O01I-ABCD'), 'ABCD');
  assert.equal(cleanCode('k7qm-4xpa'), 'K7QM4XPA');
  assert.equal(cleanCode('   K7QM 4XPA   '), 'K7QM4XPA');
});

test('cleanCode truncates to CODE_LENGTH (8 chars)', () => {
  assert.equal(cleanCode('K7QM4XPA99999'), 'K7QM4XPA');
});

test('formatCode splits code with hyphen for human readability', () => {
  assert.equal(formatCode('K7QM4XPA'), 'K7QM-4XPA');
  assert.equal(formatCode('K7Q'), 'K7Q');
  assert.equal(formatCode(''), '');
});

test('codeFromScan extracts code from deep link URLs or raw scans', () => {
  const qrUrl1 = 'https://smartcattle.vn/worker-invitation#code=K7QM4XPA';
  assert.equal(codeFromScan(qrUrl1), 'K7QM4XPA');

  const qrUrl2 = 'https://smartcattle.vn/auth/activate?code=K7QM-4XPA&other=1';
  assert.equal(codeFromScan(qrUrl2), 'K7QM4XPA');

  const rawCode = 'K7QM4XPA';
  assert.equal(codeFromScan(rawCode), 'K7QM4XPA');

  const invalidScan = 'https://google.com';
  assert.equal(codeFromScan(invalidScan), null);
});
