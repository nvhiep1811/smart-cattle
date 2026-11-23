import type { ActivationPreview } from '@/api/auth.api';

/**
 * The checked code travels from activation to set-password in memory, never in the route URL,
 * so it stays out of navigation history and logs. Lost on restart, which just means scanning again.
 */
let pending: (ActivationPreview & { code: string }) | null = null;

export const setPendingActivation = (value: typeof pending) => {
  pending = value;
};

export const getPendingActivation = () => pending;
