import assert from 'node:assert/strict';
import test from 'node:test';
import {
  evaluateNewPassword,
  evaluatePasswordChange,
  evaluatePasswordStrength,
  PASSWORD_MAX_UTF8_BYTES,
  utf8ByteLength,
} from '../passwordRules.ts';

test('accepts a valid password change within 8 chars and 72 UTF-8 bytes', () => {
  const res = evaluatePasswordChange('OldPass123!', 'NewPass456!', 'NewPass456!');
  assert.equal(res.valid, true);
  assert.equal(res.hasCurrent, true);
  assert.equal(res.longEnough, true);
  assert.equal(res.withinByteLimit, true);
  assert.equal(res.differsFromCurrent, true);
  assert.equal(res.matchesConfirm, true);
});

test('rejects short or whitespace-only new password', () => {
  assert.equal(evaluatePasswordChange('OldPass123!', 'short7', 'short7').longEnough, false);
  assert.equal(evaluatePasswordChange('OldPass123!', '        ', '        ').longEnough, false);
  assert.equal(evaluatePasswordChange('OldPass123!', 'short7', 'short7').valid, false);
});

test('enforces BCrypt 72 UTF-8 byte ceiling for Vietnamese multi-byte characters', () => {
  // U+1EC7 (Vietnamese ệ) takes 3 UTF-8 bytes: 24 * 3 = 72 bytes (valid), 25 * 3 = 75 bytes (invalid despite length 25 <= 72)
  const threeByteChar = String.fromCodePoint(0x1ec7);
  const exact72 = threeByteChar.repeat(24);
  const over72 = threeByteChar.repeat(25);
  assert.equal(utf8ByteLength(exact72), PASSWORD_MAX_UTF8_BYTES);
  assert.equal(evaluatePasswordChange('OldPass123!', exact72, exact72).withinByteLimit, true);
  assert.equal(evaluatePasswordChange('OldPass123!', exact72, exact72).valid, true);
  assert.equal(evaluatePasswordChange('OldPass123!', over72, over72).withinByteLimit, false);
  assert.equal(evaluatePasswordChange('OldPass123!', over72, over72).valid, false);
});

test('rejects new password identical to current password', () => {
  const res = evaluatePasswordChange('SamePass123!', 'SamePass123!', 'SamePass123!');
  assert.equal(res.differsFromCurrent, false);
  assert.equal(res.valid, false);
});

test('rejects confirmation mismatch or missing current password', () => {
  assert.equal(
    evaluatePasswordChange('OldPass123!', 'NewPass456!', 'Different789!').matchesConfirm,
    false,
  );
  assert.equal(evaluatePasswordChange('', 'NewPass456!', 'NewPass456!').hasCurrent, false);
});

test('evaluateNewPassword rejects whitespace-only passwords and enforces byte ceiling', () => {
  assert.equal(evaluateNewPassword('        ', '        ').valid, false);
  assert.equal(evaluateNewPassword('NewPass123', 'NewPass123').valid, true);
  const over72 = String.fromCodePoint(0x1ec7).repeat(25);
  assert.equal(evaluateNewPassword(over72, over72).withinByteLimit, false);
  assert.equal(evaluateNewPassword(over72, over72).valid, false);
});

test('evaluatePasswordStrength classifies weak, fair, good, and strong gently', () => {
  assert.equal(evaluatePasswordStrength('12345678').hint, 'common');
  assert.equal(
    evaluatePasswordStrength('farmer1234', { username: 'farmer' }).hint,
    'contains_account',
  );
  assert.equal(evaluatePasswordStrength('trangtrai').level, 'fair');
  assert.equal(evaluatePasswordStrength('trangtrai99').level, 'good');
  assert.equal(evaluatePasswordStrength('con bo sua an sang').level, 'strong');
});
