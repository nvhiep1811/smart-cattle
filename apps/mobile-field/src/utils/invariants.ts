/**
 * Invariant Guards & Type-Narrowing Assertions
 *
 * Enforces runtime guarantees and makes illegal states unrepresentable.
 * Follows the "crash early, fail visibly in dev, handle gracefully in prod" philosophy.
 */

export class InvariantViolationError extends Error {
  constructor(message: string) {
    super(`[Invariant Violation] ${message}`);
    this.name = 'InvariantViolationError';
  }
}

/**
 * Asserts that a condition is truthy, narrowing the type in TypeScript.
 */
export function invariant(condition: unknown, message: string): asserts condition {
  if (!condition) {
    throw new InvariantViolationError(message);
  }
}

/**
 * Enforces exhaustiveness check in TypeScript switch-case / discriminated union branches.
 */
export function assertNever(value: never, message?: string): never {
  throw new InvariantViolationError(
    message ?? `Unhandled union variant encountered: ${JSON.stringify(value)}`,
  );
}

/**
 * Validates that a string is defined, non-null, and non-empty after trimming.
 */
export function assertNonEmptyString(val: unknown, field = 'Value'): asserts val is string {
  if (typeof val !== 'string' || val.trim().length === 0) {
    throw new InvariantViolationError(`${field} must be a non-empty string.`);
  }
}

/**
 * Validates that a number is finite and within the specified inclusive range [min, max].
 */
export function assertWithinRange(val: number, min: number, max: number, field = 'Value'): void {
  if (!Number.isFinite(val) || val < min || val > max) {
    throw new InvariantViolationError(
      `${field} (${val}) is out of allowed range [${min}, ${max}].`,
    );
  }
}

