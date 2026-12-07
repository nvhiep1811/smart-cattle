export const FARM_REAUTHENTICATION_REQUIRED = 'FARM_REAUTHENTICATION_REQUIRED';

export type FarmForbiddenDecision = 'signOutNow' | 'checkMembership' | 'ignore';

/**
 * Decides how the mobile app reacts to an HTTP 403 from a farm-scoped request.
 *
 * When the owner triggers remote sign-out (`POST /farms/{farmId}/workers/{id}/sign-out`),
 * the backend keeps the worker's membership ACTIVE so they can log in again with fresh credentials,
 * and rejects old token origins with `403 FARM_REAUTHENTICATION_REQUIRED`. Calling `GET /auth/me`
 * would still return `status === 'ACTIVE'`, so this error code must sign the device out immediately.
 */
export function decideFarmForbiddenAction(params: {
  activeFarmId: string | null;
  forbiddenFarmId: string;
  errorCode?: string;
}): FarmForbiddenDecision {
  const { activeFarmId, forbiddenFarmId, errorCode } = params;
  if (!activeFarmId) return 'ignore';
  if (forbiddenFarmId && forbiddenFarmId !== activeFarmId) return 'ignore';
  if (errorCode === FARM_REAUTHENTICATION_REQUIRED) return 'signOutNow';
  return 'checkMembership';
}
