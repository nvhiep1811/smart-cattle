import assert from 'node:assert/strict';
import test from 'node:test';
import { LocalStore } from '../sync/snapshot/localStore.ts';
import { createSyncEngine } from '../sync/snapshot/syncEngine.ts';
import type { KeyValueStorage } from '../sync/storage/types.ts';
import type {
  AckResponse,
  ChangesPage,
  SnapshotPage,
  SyncEventKind,
} from '../sync/snapshot/api.ts';

function memoryKv(): KeyValueStorage {
  const store = new Map<string, string>();
  return {
    getItem: (k) => store.get(k) ?? null,
    setItem: (k, v) => {
      store.set(k, v);
    },
    removeItem: (k) => {
      store.delete(k);
    },
  };
}

class FakeApiError extends Error {
  readonly status: number;
  readonly code: string;
  constructor(status: number, code: string) {
    super(code);
    this.status = status;
    this.code = code;
  }
}

test('bootstrap commits localStore before calling ACK and persists cursor', async () => {
  const kv = memoryKv();
  const local = new LocalStore(kv);
  const order: string[] = [];
  let ackCall: {
    deviceId: string;
    cursor: string;
    trigger: SyncEventKind;
    itemsSent: number;
  } | null = null;

  const engine = createSyncEngine({
    kv,
    local,
    ensureFreshSession: async () => {
      order.push('refresh');
    },
    registerDevice: async () => {
      order.push('register');
      return { id: 'dev-1', status: 'ACTIVE' as const };
    },
    startSnapshot: async () => {
      order.push('start');
      return { snapshotCursor: 'snap-1', expiresAt: '2026-12-02T00:00:00Z' };
    },
    readSnapshotPage: async (): Promise<SnapshotPage> => {
      order.push('page');
      return {
        items: [{ entityType: 'CATTLE', entityId: 'cow-1', data: { id: 'cow-1', code: 'SC-01' } }],
        totalItems: 1,
        hasMore: false,
        nextPageCursor: null,
        changesCursor: 'cursor-after-bootstrap-43-chars-00000000001',
      };
    },
    readChangesPage: async () => {
      throw new Error('should not call changes during initial bootstrap');
    },
    acknowledgeSync: async (
      _farmId,
      deviceId,
      cursor,
      trigger,
      itemsSent,
    ): Promise<AckResponse> => {
      // Must already be committed in LocalStore before ACK is sent!
      assert.equal(local.getEntity('CATTLE', 'cow-1')?.code, 'SC-01');
      order.push('ack');
      ackCall = { deviceId, cursor, trigger, itemsSent };
      return { acknowledgedSequence: 1, lastSyncAt: '2026-12-01T12:00:00Z' };
    },
  });

  const res = await engine.runBootstrapSync({
    owner: 'u1:f1',
    farmId: 'f1',
    trigger: 'INITIAL_SYNC',
  });

  assert.equal(res.status, 'synced');
  assert.deepEqual(order, ['refresh', 'register', 'start', 'page', 'ack']);
  assert.deepEqual(ackCall, {
    deviceId: 'dev-1',
    cursor: 'cursor-after-bootstrap-43-chars-00000000001',
    trigger: 'INITIAL_SYNC',
    itemsSent: 0,
  });
  assert.equal(engine.getStatus().lastSyncAt, '2026-12-01T12:00:00Z');
});

test('delta sync applies UPSERT/DELETE (cascading growth records) then ACKs, and respects APP_OPEN 60s cooldown', async () => {
  const kv = memoryKv();
  const local = new LocalStore(kv);
  let now = 1_000_000;
  const acks: { trigger: SyncEventKind; itemsSent: number; cursor: string }[] = [];

  await kv.setItem(
    'smartcattle_sync_state:u1:f1',
    JSON.stringify({
      deviceId: 'dev-1',
      cursor: 'cursor-1',
      lastSyncAt: '2026-12-01T11:00:00Z',
    }),
  );
  await local.init('f1');
  const s = local.createStagingSession();
  s.putBatch([
    { entityType: 'CATTLE', entityId: 'cow-1', data: { id: 'cow-1', code: 'SC-01' } },
    {
      entityType: 'GROWTH_RECORD',
      entityId: 'gr-1',
      data: { id: 'gr-1', cattleId: 'cow-1', weight: 300 },
    },
  ]);
  await s.commit();

  const engine = createSyncEngine({
    kv,
    local,
    now: () => now,
    ensureFreshSession: async () => undefined,
    registerDevice: async () => ({ id: 'dev-1', status: 'ACTIVE' as const }),
    startSnapshot: async () => ({ snapshotCursor: 'snap', expiresAt: '2026-12-02T00:00:00Z' }),
    readSnapshotPage: async () => ({
      items: [],
      totalItems: 0,
      hasMore: false,
      nextPageCursor: null,
      changesCursor: 'cursor-new',
    }),
    readChangesPage: async (): Promise<ChangesPage> => ({
      items: [
        {
          sequence: 2,
          entityType: 'CATTLE',
          entityId: 'cow-2',
          operation: 'UPSERT',
          data: { id: 'cow-2', code: 'SC-02' },
        },
        { sequence: 3, entityType: 'CATTLE', entityId: 'cow-1', operation: 'DELETE', data: null },
      ],
      nextCursor: 'cursor-2',
      hasMore: false,
    }),
    acknowledgeSync: async (_f, _d, cursor, trigger, itemsSent) => {
      acks.push({ trigger, itemsSent, cursor });
      return { acknowledgedSequence: 3, lastSyncAt: '2026-12-01T12:05:00Z' };
    },
  });

  const first = await engine.syncFarmNow({ owner: 'u1:f1', farmId: 'f1', trigger: 'APP_OPEN' });
  assert.equal(first.status, 'synced');
  assert.equal(first.appliedChanges, 2);
  assert.equal(local.getEntity('CATTLE', 'cow-2')?.code, 'SC-02');
  assert.equal(local.getEntity('CATTLE', 'cow-1'), null);
  assert.equal(local.getEntity('GROWTH_RECORD', 'gr-1'), null);

  // Within 60s, duplicate APP_OPEN is skipped
  now += 20_000;
  const skipped = await engine.syncFarmNow({ owner: 'u1:f1', farmId: 'f1', trigger: 'APP_OPEN' });
  assert.equal(skipped.status, 'skipped');
  assert.equal(acks.length, 1);

  // OUTBOX_FLUSH bypasses cooldown and passes itemsSent
  const flushed = await engine.syncFarmNow({
    owner: 'u1:f1',
    farmId: 'f1',
    trigger: 'OUTBOX_FLUSH',
    itemsSent: 4,
  });
  assert.equal(flushed.status, 'synced');
  assert.equal(acks.length, 2);
  assert.deepEqual(acks[1], { trigger: 'OUTBOX_FLUSH', itemsSent: 4, cursor: 'cursor-2' });
});

test('a capped delta resumes without cooldown and a lost ACK does not advance the cursor', async () => {
  const kv = memoryKv();
  const local = new LocalStore(kv);
  const key = 'smartcattle_sync_state:u1:f1';
  await kv.setItem(key, JSON.stringify({ deviceId: 'dev', cursor: '0', lastSyncAt: null }));
  const cursor = async () => JSON.parse((await kv.getItem(key))!).cursor;
  let loseAck = true;
  const engine = createSyncEngine({
    kv,
    local,
    ensureFreshSession: async () => undefined,
    registerDevice: async () => assert.fail('unexpected registration'),
    startSnapshot: async () => assert.fail('unexpected bootstrap'),
    readSnapshotPage: async () => assert.fail('unexpected snapshot'),
    readChangesPage: async (_farm, _device, from): Promise<ChangesPage> => {
      const sequence = Number(from) + 1;
      return {
        items: [
          {
            sequence,
            entityType: 'CATTLE',
            entityId: 'cow',
            operation: sequence === 51 ? 'DELETE' : 'UPSERT',
            data: sequence === 51 ? null : { id: 'cow', code: String(sequence) },
          },
        ],
        nextCursor: String(sequence),
        hasMore: sequence < 51,
      };
    },
    acknowledgeSync: async (_farm, _device, next) => {
      if (next === '51' && loseAck) {
        loseAck = false;
        throw new Error('lost ACK');
      }
      return { acknowledgedSequence: Number(next), lastSyncAt: '2026-12-21T10:00:00Z' };
    },
  });
  const pull = () => engine.syncFarmNow({ owner: 'u1:f1', farmId: 'f1', trigger: 'APP_OPEN' });
  assert.equal((await pull()).status, 'partial');
  assert.equal(await cursor(), '50');
  assert.equal(engine.getStatus().lastSyncAt, null);
  assert.equal(local.getEntity('CATTLE', 'cow')?.code, '50');
  assert.equal((await pull()).status, 'error');
  assert.equal(local.getEntity('CATTLE', 'cow'), null);
  assert.equal(await cursor(), '50');
  assert.equal((await pull()).status, 'synced');
  assert.equal(await cursor(), '51');
  assert.equal(local.getEntity('CATTLE', 'cow'), null);
});

test('falls back to bootstrap once when server returns SYNC_BOOTSTRAP_REQUIRED', async () => {
  const kv = memoryKv();
  const local = new LocalStore(kv);
  await kv.setItem(
    'smartcattle_sync_state:u1:f1',
    JSON.stringify({
      deviceId: 'dev-1',
      cursor: 'expired-cursor',
      lastSyncAt: '2026-10-01T00:00:00Z',
    }),
  );
  let bootstraps = 0;
  let ackCursor = '';

  const engine = createSyncEngine({
    kv,
    local,
    ensureFreshSession: async () => undefined,
    registerDevice: async () => ({ id: 'dev-1', status: 'ACTIVE' as const }),
    startSnapshot: async () => {
      bootstraps += 1;
      return { snapshotCursor: 'snap-fresh', expiresAt: '2026-12-02T00:00:00Z' };
    },
    readSnapshotPage: async () => ({
      items: [],
      totalItems: 0,
      hasMore: false,
      nextPageCursor: null,
      changesCursor: 'cursor-fresh',
    }),
    readChangesPage: async () => {
      throw new FakeApiError(410, 'SYNC_BOOTSTRAP_REQUIRED');
    },
    acknowledgeSync: async (_f, _d, cursor) => {
      ackCursor = cursor;
      return { acknowledgedSequence: 5, lastSyncAt: '2026-12-01T12:10:00Z' };
    },
  });

  const res = await engine.syncFarmNow({ owner: 'u1:f1', farmId: 'f1', trigger: 'MANUAL_REFRESH' });
  assert.equal(res.status, 'synced');
  assert.equal(bootstraps, 1);
  assert.equal(ackCursor, 'cursor-fresh');
});

test('stops cleanly when device is REVOKED', async () => {
  const kv = memoryKv();
  const local = new LocalStore(kv);
  let acked = false;

  const engine = createSyncEngine({
    kv,
    local,
    ensureFreshSession: async () => undefined,
    registerDevice: async () => ({ id: 'dev-revoked', status: 'REVOKED' as const }),
    startSnapshot: async () => {
      throw new Error('must not bootstrap revoked device');
    },
    readSnapshotPage: async () => {
      throw new Error('must not paginate revoked device');
    },
    readChangesPage: async () => {
      throw new Error('must not read changes for revoked device');
    },
    acknowledgeSync: async () => {
      acked = true;
      return { acknowledgedSequence: 0, lastSyncAt: '2026-12-01T12:00:00Z' };
    },
  });

  const res = await engine.syncFarmNow({ owner: 'u1:f1', farmId: 'f1', trigger: 'APP_OPEN' });
  assert.equal(res.status, 'revoked');
  assert.equal(acked, false);
});

test('fresh login with revoked installationId rotates installation once, bootstraps, and records INITIAL_SYNC', async () => {
  const kv = memoryKv();
  const local = new LocalStore(kv);
  let registerAttempts = 0;
  let rotated = 0;
  let ackTrigger: SyncEventKind | null = null;

  const engine = createSyncEngine({
    kv,
    local,
    ensureFreshSession: async () => undefined,
    rotateInstallationId: async () => {
      rotated += 1;
      return 'fresh-install-uuid';
    },
    registerDevice: async () => {
      registerAttempts += 1;
      if (registerAttempts === 1) {
        throw new FakeApiError(409, 'CONFLICT');
      }
      return { id: 'dev-fresh', status: 'ACTIVE' as const };
    },
    startSnapshot: async () => ({ snapshotCursor: 'snap-1', expiresAt: '2026-12-02T00:00:00Z' }),
    readSnapshotPage: async () => ({
      items: [],
      totalItems: 0,
      hasMore: false,
      nextPageCursor: null,
      changesCursor: 'cursor-after-relogin-0000000000000000000001',
    }),
    readChangesPage: async () => {
      throw new Error('should bootstrap when no stored sync state');
    },
    acknowledgeSync: async (_f, _d, _c, trigger) => {
      ackTrigger = trigger;
      return { acknowledgedSequence: 1, lastSyncAt: '2026-12-01T13:30:00Z' };
    },
  });

  const res = await engine.syncFarmNow({ owner: 'u1:f1', farmId: 'f1', trigger: 'APP_OPEN' });
  assert.equal(res.status, 'synced');
  assert.equal(rotated, 1);
  assert.equal(registerAttempts, 2);
  assert.equal(ackTrigger, 'INITIAL_SYNC');
});
