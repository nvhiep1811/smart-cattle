import type { ApiUser } from '../types/api';

/**
 * The farm portal is the owner's. A field worker works in the field app, so an account with no active
 * owner membership is not let in here (the server still checks each call's role on its own).
 */
export const ownsAFarm = (me: ApiUser) =>
  (me.memberships ?? []).some((m) => m.status === 'ACTIVE' && m.role === 'FARM_OWNER');

/** Thrown by sign-in when the account owns no farm; its session is already revoked. */
export class NotOwnerError extends Error {
  constructor() {
    super('This account owns no farm; workers use the field app.');
    this.name = 'NotOwnerError';
  }
}
