export const PASSWORD_MIN_LENGTH = 8;
/** BCrypt truncates at 72 UTF-8 bytes; Vietnamese letters take 2–3 bytes each. */
export const PASSWORD_MAX_UTF8_BYTES = 72;

export const utf8ByteLength = (value: string): number => new TextEncoder().encode(value).length;

export interface PasswordChangeChecks {
  hasCurrent: boolean;
  longEnough: boolean;
  withinByteLimit: boolean;
  differsFromCurrent: boolean;
  matchesConfirm: boolean;
  valid: boolean;
}

export const evaluatePasswordChange = (
  currentPassword: string,
  newPassword: string,
  confirmPassword: string,
): PasswordChangeChecks => {
  const hasCurrent = currentPassword.trim().length > 0;
  const longEnough = newPassword.length >= PASSWORD_MIN_LENGTH && newPassword.trim().length > 0;
  const withinByteLimit = utf8ByteLength(newPassword) <= PASSWORD_MAX_UTF8_BYTES;
  const differsFromCurrent = newPassword !== '' && newPassword !== currentPassword;
  const matchesConfirm = newPassword !== '' && newPassword === confirmPassword;
  return {
    hasCurrent,
    longEnough,
    withinByteLimit,
    differsFromCurrent,
    matchesConfirm,
    valid: hasCurrent && longEnough && withinByteLimit && differsFromCurrent && matchesConfirm,
  };
};
