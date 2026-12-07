export const PASSWORD_MIN_LENGTH = 8;
/** Matches core-service PasswordService: BCrypt caps raw input at 72 UTF-8 bytes. */
export const PASSWORD_MAX_UTF8_BYTES = 72;

/**
 * Pure UTF-8 byte length counter (no TextEncoder dependency so Hermes, Web and Node
 * match Java's String.getBytes(StandardCharsets.UTF_8) byte-for-byte).
 */
export function utf8ByteLength(value: string): number {
  let bytes = 0;
  for (let i = 0; i < value.length; i += 1) {
    const code = value.charCodeAt(i);
    if (code <= 0x7f) {
      bytes += 1;
    } else if (code <= 0x7ff) {
      bytes += 2;
    } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < value.length) {
      const next = value.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        bytes += 4;
        i += 1;
      } else {
        bytes += 3;
      }
    } else {
      bytes += 3;
    }
  }
  return bytes;
}

export interface NewPasswordChecks {
  longEnough: boolean;
  withinByteLimit: boolean;
  matchesConfirm: boolean;
  valid: boolean;
}

export function evaluateNewPassword(
  newPassword: string,
  confirmPassword: string,
): NewPasswordChecks {
  const longEnough = newPassword.length >= PASSWORD_MIN_LENGTH && newPassword.trim().length > 0;
  const withinByteLimit = utf8ByteLength(newPassword) <= PASSWORD_MAX_UTF8_BYTES;
  const matchesConfirm = newPassword.length > 0 && newPassword === confirmPassword;
  return {
    longEnough,
    withinByteLimit,
    matchesConfirm,
    valid: longEnough && withinByteLimit && matchesConfirm,
  };
}

export interface PasswordChangeChecks extends NewPasswordChecks {
  hasCurrent: boolean;
  differsFromCurrent: boolean;
}

export function evaluatePasswordChange(
  currentPassword: string,
  newPassword: string,
  confirmPassword: string,
): PasswordChangeChecks {
  const hasCurrent = currentPassword.trim().length > 0;
  const base = evaluateNewPassword(newPassword, confirmPassword);
  const differsFromCurrent = newPassword.length > 0 && newPassword !== currentPassword;
  return {
    ...base,
    hasCurrent,
    differsFromCurrent,
    valid: hasCurrent && base.valid && differsFromCurrent,
  };
}

export type PasswordStrengthLevel = 'weak' | 'fair' | 'good' | 'strong';
export type PasswordStrengthHint =
  | 'short'
  | 'contains_account'
  | 'common'
  | 'simple'
  | 'good'
  | 'strong';

export interface PasswordStrength {
  level: PasswordStrengthLevel;
  score: 1 | 2 | 3 | 4;
  hint: PasswordStrengthHint;
}

const COMMON_PASSWORDS = new Set([
  '12345678',
  '123456789',
  '1234567890',
  '87654321',
  '00000000',
  '11111111',
  'password',
  'password1',
  'password123',
  'qwertyui',
  'qwerty123',
  'abc12345',
  'matkhau1',
  'matkhau123',
  'smartcattle',
]);

function isSingleRepeatedChar(value: string): boolean {
  if (value.length === 0) return false;
  const first = value[0];
  for (let i = 1; i < value.length; i += 1) {
    if (value[i] !== first) return false;
  }
  return true;
}

function isSequentialDigits(value: string): boolean {
  if (!/^\d{8,}$/.test(value)) return false;
  let asc = true;
  let desc = true;
  for (let i = 1; i < value.length; i += 1) {
    const prev = value.charCodeAt(i - 1);
    const curr = value.charCodeAt(i);
    if (curr !== prev + 1) asc = false;
    if (curr !== prev - 1) desc = false;
  }
  return asc || desc;
}

/**
 * Non-blocking password strength indicator aligned with NIST SP 800-63B.
 * Guides users gently without blocking valid >= 8 char passwords accepted by core-service.
 */
export function evaluatePasswordStrength(
  password: string,
  context?: { username?: string | null },
): PasswordStrength {
  const trimmed = password.trim();
  if (password.length < PASSWORD_MIN_LENGTH || trimmed.length === 0) {
    return { level: 'weak', score: 1, hint: 'short' };
  }

  const lower = password.toLowerCase();
  const account = context?.username?.trim().toLowerCase() ?? '';
  if (account.length >= 4 && lower.includes(account)) {
    return { level: 'weak', score: 1, hint: 'contains_account' };
  }

  if (
    COMMON_PASSWORDS.has(lower) ||
    isSingleRepeatedChar(trimmed) ||
    isSequentialDigits(trimmed)
  ) {
    return { level: 'weak', score: 1, hint: 'common' };
  }

  let classes = 0;
  if (/[a-z\u00e0-\u1ef9]/i.test(password)) classes += 1;
  if (/[A-Z]/.test(password) && /[a-z]/.test(password)) classes += 1;
  if (/\d/.test(password)) classes += 1;
  if (/[^A-Za-z0-9\s\u00c0-\u1ef9]/.test(password)) classes += 1;

  if (password.length >= 16 || (password.length >= 12 && classes >= 2)) {
    return { level: 'strong', score: 4, hint: 'strong' };
  }
  if (password.length >= 12 || classes >= 2) {
    return { level: 'good', score: 3, hint: 'good' };
  }
  return { level: 'fair', score: 2, hint: 'simple' };
}
