import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  clearSyncedRegistrationState,
  createPushTokenTracker,
  ensureRegistered,
  revokeInstallation,
  revokeSyncedRegistration,
  serializeDevicePushToken,
  syncPushRegistration,
  withPush,
  type Preferences,
  type Saved,
  type SyncDeps,
  type SyncState,
} from '../lib/pushInstallation.ts';
import {
  openTappedPush,
  pushRoute,
  pushTargetQueryKey,
  shouldMarkPushRead,
} from '../features/notifications/utils/notice.ts';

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

test('shouldMarkPushRead picks companion inbox ID only for actionable same-farm targets', () => {
  const base = (destination: string, farmId = 'f', inboxNotificationId: string | null = 'n-1') => ({
    eventId: 'e',
    farmId,
    destination,
    resourceId: 'r',
    inboxNotificationId,
  });
  assert.equal(shouldMarkPushRead(base('WORK_TASK'), 'f'), 'n-1');
  assert.equal(shouldMarkPushRead(base('SUPPORT_TICKET'), 'f'), 'n-1');
  assert.equal(shouldMarkPushRead(base('FIELD_REQUEST'), 'f'), 'n-1');
  assert.equal(shouldMarkPushRead(base('HEALTH_RECORD'), 'f'), null);
  assert.equal(shouldMarkPushRead(base('WORK_TASK', 'other'), 'f'), null);
  assert.equal(shouldMarkPushRead(base('WORK_TASK', 'f', null), 'f'), null);
});

test('openTappedPush navigates immediately, marks companion notice read before invalidating, and stays resilient', async () => {
  const events: string[] = [];
  await openTappedPush('e-1', 'f-1', {
    resolveDestination: async () => ({
      eventId: 'e-1',
      farmId: 'f-1',
      destination: 'WORK_TASK',
      resourceId: 'task-9',
      inboxNotificationId: 'notice-42',
    }),
    navigate: (route) =>
      events.push(`nav:${route.pathname}:${'id' in route.params ? route.params.id : ''}`),
    markRead: async (farm, id) => {
      events.push(`read:${farm}:${id}`);
    },
    invalidateNotices: (farm) => {
      events.push(`invalidate:${farm}`);
    },
  });
  assert.deepEqual(events, ['nav:/task/[id]:task-9', 'read:f-1:notice-42', 'invalidate:f-1']);

  // Transient markRead failure does not revert navigation and still refreshes notices.
  const resilientEvents: string[] = [];
  await openTappedPush('e-2', 'f-1', {
    resolveDestination: async () => ({
      eventId: 'e-2',
      farmId: 'f-1',
      destination: 'SUPPORT_TICKET',
      resourceId: 'ticket-3',
      inboxNotificationId: 'notice-77',
    }),
    navigate: (route) =>
      resilientEvents.push(`nav:${route.pathname}:${'id' in route.params ? route.params.id : ''}`),
    markRead: async () => {
      resilientEvents.push('read:fail');
      throw fail(503);
    },
    invalidateNotices: (farm) => {
      resilientEvents.push(`invalidate:${farm}`);
    },
  });
  assert.deepEqual(resilientEvents, ['nav:/support/[id]:ticket-3', 'read:fail', 'invalidate:f-1']);

  // Push-only notice (null inboxNotificationId) skips markRead.
  const pushOnlyEvents: string[] = [];
  await openTappedPush('e-3', 'f-1', {
    resolveDestination: async () => ({
      eventId: 'e-3',
      farmId: 'f-1',
      destination: 'WORK_TASK',
      resourceId: 'task-10',
      inboxNotificationId: null,
    }),
    navigate: (route) => pushOnlyEvents.push(`nav:${route.pathname}`),
    markRead: async () => {
      pushOnlyEvents.push('read:unexpected');
    },
    invalidateNotices: (farm) => {
      pushOnlyEvents.push(`invalidate:${farm}`);
    },
  });
  assert.deepEqual(pushOnlyEvents, ['nav:/task/[id]', 'invalidate:f-1']);

  // Unresolvable destination falls back to /bell without attempting markRead.
  const failedEvents: string[] = [];
  await openTappedPush('e-4', 'f-1', {
    resolveDestination: async () => {
      throw fail(404);
    },
    navigate: (route) => failedEvents.push(`nav:${route.pathname}`),
    markRead: async () => {
      failedEvents.push('read:unexpected');
    },
    invalidateNotices: (farm) => {
      failedEvents.push(`invalidate:${farm}`);
    },
  });
  assert.deepEqual(failedEvents, ['nav:/bell', 'invalidate:f-1']);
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

test('concurrent ensureRegistered calls on the same deps serialize without a 409 race', async () => {
  let serverGeneration = 0;
  const w = world(null, {
    register: async (id, expectedGeneration) => {
      await new Promise((resolve) => setTimeout(resolve, 10));
      if (expectedGeneration !== serverGeneration) throw fail(409);
      serverGeneration += 1;
      return {
        id,
        generation: serverGeneration,
        installationSecret: `secret-${serverGeneration}`,
      };
    },
  });

  await Promise.all([ensureRegistered(device, w.deps), ensureRegistered(device, w.deps)]);
  assert.deepEqual(w.state.calls, ['PUT new-1 g0', 'PUT new-1 g1 s']);
  assert.deepEqual(w.state.saved, { id: 'new-1', generation: 2, secret: 'secret-2' });
});

interface FarmPrefs extends Preferences {
  enabledTypes: string[];
}

function createSyncHarness(initialPrefs: Record<string, FarmPrefs> = {}) {
  let saved: Saved | null = null;
  let syncState: SyncState | null = null;
  let serverGen = 0;
  let idCounter = 0;
  const calls: string[] = [];
  const prefsByFarm = new Map<string, FarmPrefs>(Object.entries(initialPrefs));

  const syncDeps: SyncDeps<FarmPrefs> = {
    installation: {
      load: async () => saved,
      save: async (next) => {
        saved = next;
      },
      newId: () => `new-${++idCounter}`,
      register: async (id, body) => {
        calls.push(`PUT ${id} g${body.expectedGeneration}${body.installationSecret ? ' s' : ''}`);
        await new Promise((resolve) => setTimeout(resolve, 5));
        if (body.expectedGeneration !== serverGen) throw fail(409);
        serverGen += 1;
        return {
          id,
          generation: serverGen,
          installationSecret: `s-${serverGen}`,
        };
      },
      read: async (id) => {
        calls.push(`GET ${id}`);
        return { id, generation: serverGen, state: 'ACTIVE' };
      },
      rotate: async (id, expectedGeneration) => {
        calls.push(`ROTATE ${id} g${expectedGeneration}`);
        serverGen += 1;
        return { id, generation: serverGen, installationSecret: `s-${serverGen}` };
      },
      revoke: async (id, body) => {
        calls.push(`DELETE ${id} g${body.expectedGeneration}`);
        serverGen += 1;
        return { generation: serverGen };
      },
    },
    loadSyncState: async () => syncState,
    saveSyncState: async (next) => {
      syncState = next;
    },
    getPreferences: async (farmId) => {
      calls.push(`PREFS GET ${farmId}`);
      return prefsByFarm.get(farmId) ?? { enabledTypes: ['WORK'], channels: ['IN_APP'] };
    },
    savePreferences: async (farmId, prefs) => {
      calls.push(`PREFS PUT ${farmId}`);
      prefsByFarm.set(farmId, prefs);
      return prefs;
    },
  };

  return {
    calls,
    get saved() {
      return saved;
    },
    get syncState() {
      return syncState;
    },
    deps: syncDeps,
  };
}

test('syncPushRegistration skips unchanged state across restarts/concurrency and handles changes or sign-out', async () => {
  const h = createSyncHarness({
    f1: { enabledTypes: ['WORK'], channels: ['IN_APP'] },
    f2: { enabledTypes: ['WORK'], channels: ['IN_APP'] },
  });

  // First sync: registers installation and turns PUSH on for f1.
  await syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps);
  assert.deepEqual(h.calls, ['PUT new-1 g0', 'PREFS GET f1', 'PREFS PUT f1']);

  // Repeating sequentially or concurrently with unchanged inputs sends zero network requests.
  await Promise.all([
    syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps),
    syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps),
  ]);
  assert.equal(h.calls.length, 3);

  // Switching active farm checks that farm's preferences once without re-PUTting the installation.
  await syncPushRegistration({ userId: 'u1', farmId: 'f2', device }, h.deps);
  assert.deepEqual(h.calls.slice(3), ['PREFS GET f2', 'PREFS PUT f2']);

  await syncPushRegistration({ userId: 'u1', farmId: 'f2', device }, h.deps);
  assert.equal(h.calls.length, 5);

  // Changing locale or userId triggers one clean installation update.
  await syncPushRegistration(
    { userId: 'u1', farmId: 'f1', device: { ...device, locale: 'en' } },
    h.deps,
  );
  assert.deepEqual(h.calls.slice(5), ['PUT new-1 g1 s', 'PREFS GET f1']);

  await syncPushRegistration(
    { userId: 'u2', farmId: 'f1', device: { ...device, locale: 'en' } },
    h.deps,
  );
  assert.deepEqual(h.calls.slice(7), ['PUT new-1 g2 s', 'PREFS GET f1']);

  // Signing out revokes the installation and clears sync state so next sign-in rebinds cleanly.
  await revokeSyncedRegistration(h.deps);
  assert.deepEqual(h.calls.slice(9), ['DELETE new-1 g3']);
  assert.equal(h.syncState, null);

  await syncPushRegistration(
    { userId: 'u2', farmId: 'f1', device: { ...device, locale: 'en' } },
    h.deps,
  );
  assert.deepEqual(h.calls.slice(10), ['PUT new-1 g4 s', 'PREFS GET f1']);
});

test('syncPushRegistration persists installation signature before preference errors so retries avoid duplicate PUTs', async () => {
  const h = createSyncHarness();
  let failPrefs = true;
  const origGetPrefs = h.deps.getPreferences;
  h.deps.getPreferences = async (farmId) => {
    if (failPrefs) {
      failPrefs = false;
      throw fail(503);
    }
    return origGetPrefs(farmId);
  };

  await assert.rejects(syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps));
  assert.deepEqual(h.calls, ['PUT new-1 g0']);

  await syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps);
  assert.deepEqual(h.calls, ['PUT new-1 g0', 'PREFS GET f1', 'PREFS PUT f1']);
});

test('push token tracker handles a repeated token again after its refresh failed', () => {
  const tracker = createPushTokenTracker();
  const rotated = { type: 'android', data: 'fcm-token-2' };
  assert.equal(tracker.shouldHandleListenerToken(rotated), true);
  tracker.releaseListenerToken(rotated);
  assert.equal(tracker.shouldHandleListenerToken(rotated), true);
  assert.equal(tracker.shouldHandleListenerToken(rotated), false);
});

test('push token tracker ignores initial getDevicePushTokenAsync echoes and duplicates while accepting true rotations', () => {
  const tracker = createPushTokenTracker();
  const initial = { type: 'android', data: 'fcm-token-1' };
  const rotated = { type: 'android', data: 'fcm-token-2' };

  // Listener echo arriving while getDevicePushTokenAsync() is still awaiting is ignored.
  tracker.beginInitialFetch();
  assert.equal(tracker.shouldHandleListenerToken(initial), false);

  // Delayed native event matching the initial token is also ignored.
  tracker.markInitialToken(initial);
  assert.equal(tracker.shouldHandleListenerToken(initial), false);

  // Genuine OS token rotation passes once; duplicates afterwards are ignored.
  assert.equal(tracker.shouldHandleListenerToken(rotated), true);
  assert.equal(tracker.shouldHandleListenerToken(rotated), false);

  // Returning to an earlier token counts as a rotation; aborted fetch resets in-flight state.
  assert.equal(tracker.shouldHandleListenerToken(initial), true);
  tracker.beginInitialFetch();
  tracker.endInitialFetch();
  assert.equal(tracker.shouldHandleListenerToken(rotated), true);

  assert.equal(
    serializeDevicePushToken({ type: 'web', data: { endpoint: 'https://push.test/1' } }),
    'web:{"endpoint":"https://push.test/1"}',
  );
});

test('pushTargetQueryKey maps actionable same-farm destinations and ignores fallback or cross-farm', () => {
  const row = (destination: string, farmId = 'f-1') => ({
    eventId: 'e',
    farmId,
    destination,
    resourceId: 'r',
  });
  assert.deepEqual(pushTargetQueryKey(row('WORK_TASK'), 'f-1'), ['work-tasks', 'f-1']);
  assert.deepEqual(pushTargetQueryKey(row('SUPPORT_TICKET'), 'f-1'), ['support', 'f-1']);
  assert.deepEqual(pushTargetQueryKey(row('FIELD_REQUEST'), 'f-1'), ['field-requests', 'f-1']);
  assert.equal(pushTargetQueryKey(row('HEALTH_RECORD'), 'f-1'), null);
  assert.equal(pushTargetQueryKey(row('WORK_TASK', 'other'), 'f-1'), null);
});

test('openTappedPush invalidates the destination resource cache before reading notices', async () => {
  const trace: string[] = [];
  await openTappedPush('e-req', 'f-1', {
    resolveDestination: async () => ({
      eventId: 'e-req',
      farmId: 'f-1',
      destination: 'FIELD_REQUEST',
      resourceId: 'req-7',
      inboxNotificationId: 'notice-req-7',
    }),
    navigate: (route) =>
      trace.push(`nav:${route.pathname}:${'tab' in route.params ? (route.params.tab ?? '') : ''}`),
    invalidateTarget: (key) => {
      trace.push(`target:${key.join(':')}`);
    },
    markRead: async (farm, id) => {
      trace.push(`read:${farm}:${id}`);
    },
    invalidateNotices: (farm) => {
      trace.push(`notices:${farm}`);
    },
  });
  assert.deepEqual(trace, [
    'nav:/bell:requests',
    'target:field-requests:f-1',
    'read:f-1:notice-req-7',
    'notices:f-1',
  ]);
});

test('clearSyncedRegistrationState forces rebind for the same user after remote session revocation', async () => {
  const h = createSyncHarness({
    f1: { enabledTypes: ['WORK'], channels: ['IN_APP', 'PUSH'] },
  });

  await syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps);
  assert.deepEqual(h.calls, ['PUT new-1 g0', 'PREFS GET f1']);

  // Without clearing sync state, repeat runs are skipped cleanly.
  await syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps);
  assert.equal(h.calls.length, 2);

  // Remote session end clears sync state without losing stored installation secret, so re-login rebinds.
  await clearSyncedRegistrationState(h.deps);
  assert.equal(h.syncState, null);
  await syncPushRegistration({ userId: 'u1', farmId: 'f1', device }, h.deps);
  assert.deepEqual(h.calls.slice(2), ['PUT new-1 g1 s', 'PREFS GET f1']);
  assert.equal(h.saved?.generation, 2);
});
