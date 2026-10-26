import type { AuthUser } from './api';

/** What the field app needs about the signed-in worker; kept small enough for SecureStore. */
export type Profile = {
  userId: string;
  username: string;
  displayName: string;
  farmId: string;
  farmName: string;
};

export class NoFarmError extends Error {}

/** The farm the app works in: the active field-worker membership, else any active one. */
export function toProfile(user: AuthUser): Profile {
  const active = user.memberships.filter((m) => m.status === 'ACTIVE');
  const membership = active.find((m) => m.role === 'FIELD_WORKER') ?? active[0];
  if (!membership) throw new NoFarmError('Tài khoản chưa thuộc trang trại nào đang hoạt động.');
  return {
    userId: user.id,
    username: user.username,
    displayName: user.displayName || user.username,
    farmId: membership.farmId,
    farmName: membership.farmName,
  };
}
