import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  ensureRegistered,
  revokeInstallation,
  withPush,
  type Saved,
} from '../lib/pushInstallation.ts';
import { pushRoute } from '../features/notifications/utils/notice.ts';

const device = {
  projectId: 'p',
  environment: 'development',
  platform: 'IOS',
  locale: 'vi',
  pushToken: 'ExponentPushToken[x]',
} as const;
const fail = (status: number) => Object.assign(new Error(`HTTP ${status}`), { status });

/** A phone's stored installation and the server, as plain values the test can look at. */
function world(
  saved: Saved | null,
  server: { register: (id: string, gen: number, secret?: string) => unknown },
) {
  const state = { saved, calls: [] as string[] };
  let n = 0;
  return {
    state,
    deps: {
      load: async () => state.saved,
      save: async (s: Saved) => {
        state.saved = s;
      },
      newId: () => `new-${++n}`,
      register: async (
        id: string,
        body: { expectedGeneration: number; installationSecret?: string },
      ) => {
        state.calls.push(
          `PUT ${id} g${body.expectedGeneration}${body.installationSecret ? ' s' : ''}`,
        );
        return server.register(id, body.expectedGeneration, body.installationSecret) as never;
      },
      read: async (id: string) => {
        state.calls.push(`GET ${id}`);
        return { generation: 3 } as never;
      },
      rotate: async (id: string, generation: number) => {
        state.calls.push(`ROTATE ${id} g${generation}`);
        return { id, generation: generation + 1, installationSecret: 'rotated' } as never;
      },
      revoke: async (id: string, body: { expectedGeneration: number }) => {
        state.calls.push(`DELETE ${id} g${body.expectedGeneration}`);
        return { generation: body.expectedGeneration + 1 } as never;
      },
    },
  };
}

test('a phone registers once from generation 0 and keeps the rotated secret', async () => {
  const w = world(null, {
    register: (id, gen) => ({ id, generation: gen + 1, installationSecret: 'one' }),
  });
  await ensureRegistered(device, w.deps);
  assert.deepEqual(w.state.calls, ['PUT new-1 g0']);
  assert.deepEqual(w.state.saved, { id: 'new-1', generation: 1, secret: 'one' });
  // Signed in again: the same installation, with its generation and secret.
  await ensureRegistered(device, w.deps);
  assert.deepEqual(w.state.calls.slice(1), ['PUT new-1 g1 s']);
  assert.equal(w.state.saved?.generation, 2);
});

test('a lost response is recovered by rotating the secret, then registering with it', async () => {
  let refused = true;
  const w = world(
    { id: 'a', generation: 1, secret: 'old' },
    {
      register: (id, gen, secret) => {
        if (refused && secret === 'old') {
          refused = false;
          throw fail(409);
        }
        return { id, generation: gen + 1, installationSecret: 'after' };
      },
    },
  );
  await ensureRegistered(device, w.deps);
  assert.deepEqual(w.state.calls, ['PUT a g1 s', 'GET a', 'ROTATE a g3', 'PUT a g4 s']);
  assert.deepEqual(w.state.saved, { id: 'a', generation: 5, secret: 'after' });
});

test('an installation that cannot be recovered is replaced by a new one', async () => {
  const w = world(
    { id: 'a', generation: 2, secret: 'gone' },
    {
      register: (id, gen) => {
        if (id === 'a') throw fail(409);
        return { id, generation: gen + 1, installationSecret: 'fresh' };
      },
    },
  );
  w.deps.read = async () => {
    throw fail(404);
  };
  await ensureRegistered(device, w.deps);
  assert.deepEqual(w.state.saved, { id: 'new-1', generation: 1, secret: 'fresh' });
});

test('push turned off on the server leaves the phone as it was', async () => {
  const w = world(
    { id: 'a', generation: 1, secret: 's' },
    {
      register: () => {
        throw fail(503);
      },
    },
  );
  await assert.rejects(ensureRegistered(device, w.deps));
  assert.deepEqual(w.state.saved, { id: 'a', generation: 1, secret: 's' });
});

test('signing out revokes the current generation and keeps the secret for the next sign-in', async () => {
  const w = world({ id: 'a', generation: 2, secret: 's' }, { register: () => ({}) });
  await revokeInstallation(w.deps);
  assert.deepEqual(w.state.calls, ['DELETE a g2']);
  assert.deepEqual(w.state.saved, { id: 'a', generation: 3, secret: 's' });
  // Never registered: nothing to revoke.
  const none = world(null, { register: () => ({}) });
  await revokeInstallation(none.deps);
  assert.deepEqual(none.state.calls, []);
});

test('pushRoute opens the task, the ticket or the requests, and the bell for anything else', () => {
  const at = (destination: string, farmId = 'f') => ({
    eventId: 'e',
    farmId,
    destination,
    resourceId: 'r',
  });
  assert.deepEqual(pushRoute(at('WORK_TASK'), 'f'), {
    pathname: '/task/[id]',
    params: { id: 'r' },
  });
  assert.deepEqual(pushRoute(at('SUPPORT_TICKET'), 'f'), {
    pathname: '/support/[id]',
    params: { id: 'r' },
  });
  assert.deepEqual(pushRoute(at('FIELD_REQUEST'), 'f'), {
    pathname: '/bell',
    params: { tab: 'requests' },
  });
  assert.deepEqual(pushRoute(at('HEALTH_RECORD'), 'f'), { pathname: '/bell', params: {} });
  // Another farm's event: the bell, never another farm's task.
  assert.deepEqual(pushRoute(at('WORK_TASK', 'other'), 'f'), { pathname: '/bell', params: {} });
});

test('withPush adds the push channel once and keeps every other choice', () => {
  const prefs = {
    enabledTypes: ['WORK'],
    channels: ['IN_APP'],
    quietHoursEnabled: true,
    quietHoursStart: '22:00:00',
    quietHoursEnd: '05:00:00',
    timeZone: 'Asia/Ho_Chi_Minh',
  };
  assert.deepEqual(withPush(prefs), { ...prefs, channels: ['IN_APP', 'PUSH'] });
  assert.equal(withPush({ ...prefs, channels: ['IN_APP', 'PUSH'] }), null);
});
