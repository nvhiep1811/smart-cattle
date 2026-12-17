import assert from 'node:assert/strict';
import test from 'node:test';
import {
  evaluateNewPassword,
  evaluatePasswordChange,
  evaluatePasswordStrength,
  PASSWORD_MAX_UTF8_BYTES,
  utf8ByteLength,
} from '../features/auth/utils/passwordRules.ts';

test('utf8ByteLength matches Buffer.byteLength across ASCII, Vietnamese, and emoji', () => {
  const samples = [
    '',
    'abcd1234',
    'Mật khẩu bò sữa',
    'ắ'.repeat(24),
    'ắ'.repeat(25),
    '🐄'.repeat(18),
    '🐄'.repeat(19),
    'Trại bò 01 · Đàn A 🐮',
  ];
  for (const s of samples) {
    assert.equal(utf8ByteLength(s), Buffer.byteLength(s, 'utf8'));
  }
});

test('evaluateNewPassword mirrors backend PasswordServiceTest boundaries', () => {
  assert.equal(evaluateNewPassword('', '').valid, false);
  assert.equal(evaluateNewPassword('short7!', 'short7!').longEnough, false);
  assert.equal(evaluateNewPassword('        ', '        ').longEnough, false);

  assert.equal(evaluateNewPassword('a'.repeat(8), 'a'.repeat(8)).valid, true);
  assert.equal(evaluateNewPassword('a'.repeat(72), 'a'.repeat(72)).valid, true);
  assert.equal(evaluateNewPassword('a'.repeat(73), 'a'.repeat(73)).withinByteLimit, false);
  assert.equal(evaluateNewPassword('a'.repeat(73), 'a'.repeat(73)).valid, false);

  const exact72 = 'ắ'.repeat(24);
  const over72 = 'ắ'.repeat(25);
  assert.equal(utf8ByteLength(exact72), PASSWORD_MAX_UTF8_BYTES);
  assert.equal(evaluateNewPassword(exact72, exact72).valid, true);
  assert.equal(evaluateNewPassword(over72, over72).withinByteLimit, false);
  assert.equal(evaluateNewPassword(over72, over72).valid, false);

  const emojiExact = '🐄'.repeat(18);
  const emojiOver = '🐄'.repeat(19);
  assert.equal(evaluateNewPassword(emojiExact, emojiExact).valid, true);
  assert.equal(evaluateNewPassword(emojiOver, emojiOver).withinByteLimit, false);
});

test('evaluatePasswordChange enforces @NotBlank current, difference, and confirm match', () => {
  assert.equal(evaluatePasswordChange('   ', 'NewPass123', 'NewPass123').hasCurrent, false);
  assert.equal(
    evaluatePasswordChange('SamePass1', 'SamePass1', 'SamePass1').differsFromCurrent,
    false,
  );
  assert.equal(evaluatePasswordChange('OldPass12', 'NewPass12', 'OtherPass').matchesConfirm, false);
  assert.equal(evaluatePasswordChange('OldPass12', 'NewPass12', 'NewPass12').valid, true);
});

test('evaluatePasswordStrength classifies weak, fair, good, and strong gently', () => {
  assert.equal(evaluatePasswordStrength('short').level, 'weak');
  assert.equal(evaluatePasswordStrength('12345678').hint, 'common');
  assert.equal(evaluatePasswordStrength('aaaaaaaa').hint, 'common');
  assert.equal(
    evaluatePasswordStrength('0912345678a', { username: '0912345678' }).hint,
    'contains_account',
  );
  assert.equal(evaluatePasswordStrength('trangtrai').level, 'fair');
  assert.equal(evaluatePasswordStrength('trangtrai99').level, 'good');
  assert.equal(evaluatePasswordStrength('con bo sua an sang').level, 'strong');
  assert.equal(evaluatePasswordStrength('TrangTraiBo2026').level, 'strong');
});
