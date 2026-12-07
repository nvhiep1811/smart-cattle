import assert from 'node:assert/strict';
import test from 'node:test';
import { formatVnPhone, toE164Phone, vnMobile, vnPhone } from '../phone.ts';

test('a Vietnamese mobile is read however it is written and kept nationally', () => {
  for (const typed of [
    '0912345678',
    '0912 345 678',
    '0912.345.678',
    '(091) 234-5678',
    '+84912345678',
    '+84 912 345 678',
    '84912345678',
    ' 0912345678 ',
  ])
    assert.equal(vnMobile(typed), '0912345678', typed);
  for (const prefix of ['03', '05', '07', '08', '09']) assert.ok(vnMobile(`${prefix}12345678`));
});

test('not a Vietnamese mobile', () => {
  for (const typed of [
    '123456789',
    '999999999999999',
    '0112345678',
    '0412345678',
    '0612345678',
    '091234567',
    '09123456789',
    '+8491234567',
    '02633123456',
    '091234567a',
    '',
    '   ',
  ])
    assert.equal(vnMobile(typed), null, typed);
});

test("a relative's phone may also be a landline", () => {
  assert.equal(vnPhone('0263 3123 456'), '02633123456');
  assert.equal(vnPhone('+84 263 3123 456'), '02633123456');
  assert.equal(vnPhone('0263312345'), null);
});

test('a registration contact is E.164 and a +84 one must be Vietnamese', () => {
  assert.equal(toE164Phone('0912 345 678', true), '+84912345678');
  assert.equal(toE164Phone('+1 202 555 0123', false), '+12025550123');
  assert.equal(toE164Phone('+84123456789', false), null);
  assert.equal(toE164Phone('0912345678', false), null);
  assert.equal(toE164Phone('+683 4002', false), '+6834002');
  assert.equal(toE164Phone('+123456', false), null);
});

test('numbers read in groups', () => {
  assert.equal(formatVnPhone('0912345678'), '0912 345 678');
  assert.equal(formatVnPhone('02633123456'), '0263 3123 456');
  assert.equal(formatVnPhone('+12025550123'), '+12025550123');
  assert.equal(formatVnPhone(null), '');
});
