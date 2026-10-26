import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  invariant,
  assertNever,
  assertNonEmptyString,
  assertWithinRange,
  InvariantViolationError,
} from '../lib/invariants.ts';

test('invariant passes on truthy conditions and throws InvariantViolationError on falsy', () => {
  assert.doesNotThrow(() => {
    invariant(true, 'should not throw');
    invariant('hello', 'non-empty string is truthy');
    invariant(123, 'numbers are truthy');
  });

  assert.throws(
    () => invariant(false, 'Expected condition to hold'),
    (err: unknown) =>
      err instanceof InvariantViolationError && err.message.includes('Expected condition to hold'),
  );

  assert.throws(
    () => invariant(null, 'Null is invalid'),
    (err: unknown) =>
      err instanceof InvariantViolationError && err.message.includes('Null is invalid'),
  );
});

test('assertNonEmptyString validates trimmed non-empty strings', () => {
  assert.doesNotThrow(() => {
    assertNonEmptyString('valid_token', 'Token');
    assertNonEmptyString('  ABC-123  ', 'Code');
  });

  assert.throws(
    () => assertNonEmptyString('', 'Token'),
    (err: unknown) =>
      err instanceof InvariantViolationError &&
      err.message.includes('Token must be a non-empty string'),
  );

  assert.throws(
    () => assertNonEmptyString('   ', 'Code'),
    (err: unknown) =>
      err instanceof InvariantViolationError &&
      err.message.includes('Code must be a non-empty string'),
  );

  assert.throws(
    () => assertNonEmptyString(undefined, 'UserId'),
    (err: unknown) =>
      err instanceof InvariantViolationError &&
      err.message.includes('UserId must be a non-empty string'),
  );
});

test('assertWithinRange checks inclusive numerical bounds', () => {
  assert.doesNotThrow(() => {
    assertWithinRange(0.5, 0, 1, 'Confidence');
    assertWithinRange(0, 0, 100, 'Percentage');
    assertWithinRange(100, 0, 100, 'Percentage');
  });

  assert.throws(
    () => assertWithinRange(-0.01, 0, 1, 'Confidence'),
    (err: unknown) =>
      err instanceof InvariantViolationError && err.message.includes('out of allowed range [0, 1]'),
  );

  assert.throws(
    () => assertWithinRange(1.05, 0, 1, 'Confidence'),
    (err: unknown) =>
      err instanceof InvariantViolationError && err.message.includes('out of allowed range [0, 1]'),
  );

  assert.throws(
    () => assertWithinRange(NaN, 0, 10, 'Rating'),
    (err: unknown) => err instanceof InvariantViolationError,
  );
});

test('assertNever throws on unreachable branches', () => {
  assert.throws(
    () => assertNever('UNEXPECTED' as never, 'Unknown status branch'),
    (err: unknown) =>
      err instanceof InvariantViolationError && err.message.includes('Unknown status branch'),
  );
});
