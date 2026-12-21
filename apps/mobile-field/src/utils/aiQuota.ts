import { ApiError } from '../api/errors.ts';

export type AiMeter = 'VISION' | 'AGENT';
export type MeterUsage = {
  meter: AiMeter;
  limit: number | null;
  used: number;
  reserved?: number;
  remaining: number | null;
  windowHours?: number | null;
  windowResetsAt?: string | null;
  addonBalance?: number | null;
};

export const isQuotaError = (error: unknown) =>
  error instanceof ApiError && error.code === 'AI_USAGE_LIMIT_EXCEEDED';

export function minutesUntilReset(reset: string | null | undefined, now: number) {
  const ms = reset ? Date.parse(reset) - now : NaN;
  return Number.isFinite(ms) && ms > 0 ? Math.ceil(ms / 60_000) : null;
}

// A clock reaching zero is not proof of availability. Only Core can confirm remaining capacity.
export function quotaState(meters: MeterUsage[] | undefined, meter: AiMeter, now: number) {
  const usage = meters?.find((item) => item.meter === meter);
  const ready = (usage?.remaining ?? 0) > 0 || (usage?.addonBalance ?? 0) > 0;
  const reset = !ready && usage?.windowHours ? usage.windowResetsAt : null;
  return {
    ready,
    used: usage?.used,
    reserved: usage?.reserved ?? 0,
    limit: usage?.limit,
    hours: usage?.windowHours,
    reset,
    minutes: minutesUntilReset(reset, now),
  };
}
