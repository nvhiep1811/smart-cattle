/**
 * The one place the web reads phone numbers — the same rules as the server (common.phone.PhoneNumbers, V249).
 * People type numbers as they write them ("0912 345 678", "+84 912 345 678", "84912345678"); separators are
 * dropped, then:
 *  - a Vietnamese mobile is 0 + 3/5/7/8/9 + 8 digits, kept as 0912345678 (a field worker's phone and login);
 *  - a Vietnamese landline is 0 + 2 + 9 digits (area code 02x), kept as 02633123456;
 *  - a contact number of any country is E.164: + country code + subscriber, 7–15 digits in all; a +84 one must
 *    still be a Vietnamese mobile or landline.
 */

const SEPARATORS = /[\s.()-]/g;
const VN_MOBILE = /^(?:\+84|84|0)([35789]\d{8})$/;
const VN_LANDLINE = /^(?:\+84|84|0)(2\d{9})$/;
const E164 = /^\+[1-9]\d{6,14}$/;

/** What was typed without separators; '' for blank. */
export const stripPhone = (raw: string) => raw.trim().replace(SEPARATORS, '');

/** A Vietnamese mobile in national form, or null. */
export const vnMobile = (raw: string): string | null => {
  const m = VN_MOBILE.exec(stripPhone(raw));
  return m ? `0${m[1]}` : null;
};

/** A Vietnamese mobile or landline in national form, or null. */
export const vnPhone = (raw: string): string | null => {
  const mobile = vnMobile(raw);
  if (mobile) return mobile;
  const m = VN_LANDLINE.exec(stripPhone(raw));
  return m ? `0${m[1]}` : null;
};

/** E.164 of what was typed: a number without "+" is read as Vietnamese when assumeVietnam; null when invalid. */
export const toE164Phone = (raw: string, assumeVietnam: boolean): string | null => {
  const s = stripPhone(raw);
  if (!s) return null;
  if (s.startsWith('+84') || (assumeVietnam && !s.startsWith('+'))) {
    const national = vnPhone(s);
    return national ? `+84${national.slice(1)}` : null;
  }
  return E164.test(s) ? s : null;
};

/** For reading: 0912 345 678, 0263 3123 456; anything else as stored. */
export const formatVnPhone = (stored: string | null | undefined): string => {
  if (!stored) return '';
  if (/^0[35789]\d{8}$/.test(stored))
    return `${stored.slice(0, 4)} ${stored.slice(4, 7)} ${stored.slice(7)}`;
  if (/^02\d{9}$/.test(stored))
    return `${stored.slice(0, 4)} ${stored.slice(4, 8)} ${stored.slice(8)}`;
  return stored;
};
