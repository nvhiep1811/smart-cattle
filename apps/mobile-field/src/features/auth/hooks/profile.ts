import { translate } from '@smartcattle/i18n';
import type { AuthUser } from '@/api/auth.api';

/** What the field app needs about the signed-in worker; kept small enough for SecureStore. */
export type Profile = {
  userId: string;
  username: string;
  displayName: string;
  membershipId?: string;
  farmId: string;
  farmName: string;
  /** The account's language, if the person picked one on any device. */
  locale?: 'vi' | 'en';
};

export class NoFarmError extends Error {}

export function normalizeDisplayName(value: string): string | null {
  const name = value.trim();
  if (!name || name.length > 150) return null;
  for (let i = 0; i < name.length; i++) {
    const unit = name.charCodeAt(i);
    if (unit <= 31 || (unit >= 127 && unit <= 159)) return null;
  }
  return name;
}

export function accountDisplayName(
  userId: string,
  user: Pick<AuthUser, 'id' | 'displayName' | 'username'>,
): string {
  if (user.id !== userId) throw new Error('Profile response did not match the signed-in account');
  return user.displayName || user.username;
}

/** The farm the app works in: the active field-worker membership, else any active one. */
export function toProfile(
  user: AuthUser,
  accepted?: { membershipId: string; farmId: string },
): Profile {
  const active = user.memberships.filter((m) => m.status === 'ACTIVE');
  const membership = accepted
    ? active.find(
        (m) =>
          m.role === 'FIELD_WORKER' &&
          m.id === accepted.membershipId &&
          m.farmId === accepted.farmId,
      )
    : (active.find((m) => m.role === 'FIELD_WORKER') ?? active[0]);
  if (!membership)
    throw new NoFarmError(
      translate(
        /*i18n*/ {
          id: 'field.profile.noFarm',
          message: 'Tài khoản chưa thuộc trang trại nào đang hoạt động.',
        },
      ),
    );
  return {
    userId: user.id,
    username: user.username,
    displayName: user.displayName || user.username,
    membershipId: membership.id,
    farmId: membership.farmId,
    farmName: membership.farmName,
    locale: user.locale,
  };
}
