import assert from 'node:assert/strict';
import test from 'node:test';
import {
  decideFarmForbiddenAction,
  FARM_REAUTHENTICATION_REQUIRED,
} from '../features/auth/utils/remoteSignOut.ts';

test('FARM_REAUTHENTICATION_REQUIRED triggers immediate remote sign-out without waiting for getMe', () => {
  assert.equal(
    decideFarmForbiddenAction({
      activeFarmId: 'farm-1',
      forbiddenFarmId: 'farm-1',
      errorCode: FARM_REAUTHENTICATION_REQUIRED,
    }),
    'signOutNow',
  );
  assert.equal(
    decideFarmForbiddenAction({
      activeFarmId: 'farm-1',
      forbiddenFarmId: '',
      errorCode: FARM_REAUTHENTICATION_REQUIRED,
    }),
    'signOutNow',
  );
});

test('generic 403 FORBIDDEN on active farm checks membership status via getMe', () => {
  assert.equal(
    decideFarmForbiddenAction({
      activeFarmId: 'farm-1',
      forbiddenFarmId: 'farm-1',
      errorCode: 'FORBIDDEN',
    }),
    'checkMembership',
  );
});

test('403 for another farm or when signed out is ignored', () => {
  assert.equal(
    decideFarmForbiddenAction({
      activeFarmId: 'farm-1',
      forbiddenFarmId: 'farm-2',
      errorCode: FARM_REAUTHENTICATION_REQUIRED,
    }),
    'ignore',
  );
  assert.equal(
    decideFarmForbiddenAction({
      activeFarmId: null,
      forbiddenFarmId: 'farm-1',
      errorCode: FARM_REAUTHENTICATION_REQUIRED,
    }),
    'ignore',
  );
});
