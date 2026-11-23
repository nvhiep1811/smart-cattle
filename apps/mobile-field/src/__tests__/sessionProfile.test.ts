import { test } from 'node:test';
import assert from 'node:assert/strict';
import { toProfile, NoFarmError } from '../features/auth/hooks/profile.ts';
import type { AuthUser } from '../api/auth.api.ts';

test('toProfile selects FIELD_WORKER membership when multiple active memberships exist', () => {
  const user: AuthUser = {
    id: 'usr_001',
    username: 'worker_john',
    displayName: 'John Doe',
    email: 'john@smartcattle.com',
    memberships: [
      {
        id: 'mem_1',
        farmId: 'farm_owner',
        farmName: 'Owner Ranch',
        farmStatus: 'ACTIVE',
        role: 'FARM_OWNER',
        status: 'ACTIVE',
      },
      {
        id: 'mem_2',
        farmId: 'farm_field',
        farmName: 'Green Pastures',
        farmStatus: 'ACTIVE',
        role: 'FIELD_WORKER',
        status: 'ACTIVE',
      },
    ],
  };

  const profile = toProfile(user);
  assert.equal(profile.userId, 'usr_001');
  assert.equal(profile.username, 'worker_john');
  assert.equal(profile.displayName, 'John Doe');
  assert.equal(profile.membershipId, 'mem_2');
  assert.equal(profile.farmId, 'farm_field');
  assert.equal(profile.farmName, 'Green Pastures');
});

test('toProfile falls back to first active membership if FIELD_WORKER role is not present', () => {
  const user: AuthUser = {
    id: 'usr_002',
    username: 'owner_jane',
    displayName: 'Jane Owner',
    email: 'jane@smartcattle.com',
    memberships: [
      {
        id: 'mem_3',
        farmId: 'farm_owner',
        farmName: 'Dairy Haven',
        farmStatus: 'ACTIVE',
        role: 'FARM_OWNER',
        status: 'ACTIVE',
      },
    ],
  };

  const profile = toProfile(user);
  assert.equal(profile.farmId, 'farm_owner');
  assert.equal(profile.farmName, 'Dairy Haven');
});

test('toProfile throws NoFarmError when user has no active memberships', () => {
  const user: AuthUser = {
    id: 'usr_003',
    username: 'inactive_user',
    displayName: '',
    email: null,
    memberships: [
      {
        id: 'mem_4',
        farmId: 'farm_old',
        farmName: 'Old Farm',
        farmStatus: 'ACTIVE',
        role: 'FIELD_WORKER',
        status: 'INACTIVE',
      },
    ],
  };

  assert.throws(() => toProfile(user), NoFarmError);
});

test('toProfile falls back to username when displayName is empty or absent', () => {
  const user: AuthUser = {
    id: 'usr_004',
    username: 'cowboy_bob',
    displayName: '',
    email: 'bob@smartcattle.com',
    memberships: [
      {
        id: 'mem_5',
        farmId: 'farm_bob',
        farmName: 'Bob Farm',
        farmStatus: 'ACTIVE',
        role: 'FIELD_WORKER',
        status: 'ACTIVE',
      },
    ],
  };

  const profile = toProfile(user);
  assert.equal(profile.displayName, 'cowboy_bob');
});
