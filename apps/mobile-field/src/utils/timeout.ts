import { withTimeout as withDeadline } from '../lib/timeout.ts';

/** Compatibility for label-first callers. New callers use lib/timeout directly. */
export function withTimeout<T>(
  label: string,
  work: Promise<T>,
  fallback: T,
  ms = 1800,
): Promise<T> {
  return withDeadline(work, ms, fallback, label);
}
