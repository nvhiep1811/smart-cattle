import { test } from 'node:test';
import assert from 'node:assert/strict';
import { toProfile, NoFarmError } from '../features/auth/hooks/profile.ts';
import { invitationCode } from '../features/auth/utils/invitation.ts';
import type { AuthUser } from '../api/auth.api.ts';

const accepted = { membershipId: 'returning', farmId: 'second' };
const user: AuthUser = {
  id: 'worker',
  username: 'worker',
  email: null,
  displayName: null,
  memberships: ['first', 'second'].map((farmId, i) => ({
    id: i ? 'returning' : 'existing',
    farmId,
    farmName: farmId,
    role: 'FIELD_WORKER',
    status: 'ACTIVE',
    farmStatus: 'ACTIVE',
  })),
};

test('ordinary login keeps its default while consent selects only the accepted membership', () => {
  assert.equal(toProfile(user).farmId, 'first');
  assert.equal(toProfile(user, accepted).farmId, 'second');
  assert.throws(() => toProfile(user, { ...accepted, farmId: 'first' }), NoFarmError);
  for (const change of [{ status: 'DISABLED' }, { role: 'FARM_OWNER' as const }]) {
    const memberships = user.memberships.map((m) =>
      m.id === 'returning' ? { ...m, ...change } : m,
    );
    assert.throws(() => toProfile({ ...user, memberships }, accepted), NoFarmError);
  }
});

test('accepts handed-over codes, not broken codes or activation links', () => {
  assert.equal(invitationCode(' abcd-EFGH '), 'ABCDEFGH');
  assert.equal(invitationCode('ABCD EFGH'), 'ABCDEFGH');
  for (const code of ['', 'ABCD', '123456789', 'http://example.test', 'ABCD#EFG'])
    assert.equal(invitationCode(code), null);
});
