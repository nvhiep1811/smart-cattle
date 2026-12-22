import type { KeyValueStorage } from '../storage/types.ts';
import type {
  AckResponse,
  ChangesPage,
  EntityType,
  SnapshotPage,
  SyncChangeItem,
  SyncDevice,
  SyncEventKind,
} from './api.ts';
import type { LocalStore } from './localStore.ts';

const STATE_KEY_PREFIX = 'smartcattle_sync_state:';
const APP_OPEN_COOLDOWN_MS = 60_000;
const RATE_LIMIT_BACKOFF_MS = 120_000;
const RESET_CURSOR_CODES = new Set([
  'SYNC_BOOTSTRAP_REQUIRED',
  'SYNC_CURSOR_INVALID',
  'SYNC_SCOPE_CHANGED',
]);

export type SyncCounts = Partial<Record<EntityType, number>> & { todayTasks?: number };
export type SyncProgress = { loaded: number; total: number | null; counts: SyncCounts };

export interface SyncStatusSnapshot {
  syncing: boolean;
  lastSyncAt: string | null;
}

export interface SyncResult {
  status: 'synced' | 'partial' | 'skipped' | 'revoked' | 'offline' | 'error';
  appliedChanges: number;
  lastSyncAt?: string;
  counts?: SyncCounts;
  error?: unknown;
}

interface StoredSyncState {
  deviceId: string;
  cursor: string;
  lastSyncAt: string | null;
  revoked?: boolean;
}

export interface SyncEngineDeps {
  kv: KeyValueStorage;
  local: LocalStore;
  now?: () => number;
  ensureFreshSession: () => Promise<void>;
  rotateInstallationId?: () => Promise<string>;
  registerDevice: (farmId: string) => Promise<SyncDevice>;
  startSnapshot: (
    farmId: string,
    deviceId: string,
  ) => Promise<{ snapshotCursor: string; expiresAt: string }>;
  readSnapshotPage: (farmId: string, deviceId: string, cursor: string) => Promise<SnapshotPage>;
  readChangesPage: (
    farmId: string,
    deviceId: string,
    cursor: string,
    limit?: number,
  ) => Promise<ChangesPage>;
  acknowledgeSync: (
    farmId: string,
    deviceId: string,
    cursor: string,
    trigger: SyncEventKind,
    itemsSent: number,
  ) => Promise<AckResponse>;
}

function todayLocal(): string {
  const d = new Date();
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

function isTodayTask(data: Record<string, unknown>, day: string): boolean {
  if (data.status === 'CANCELLED') return false;
  const when = [data.scheduledAt, data.dueAt].find((v): v is string => typeof v === 'string');
  return when?.slice(0, 10) === day;
}

function errorCodeOf(err: unknown): string | undefined {
  return typeof err === 'object' && err !== null && 'code' in err && typeof err.code === 'string'
    ? err.code
    : undefined;
}

function errorStatusOf(err: unknown): number | undefined {
  return typeof err === 'object' &&
    err !== null &&
    'status' in err &&
    typeof err.status === 'number'
    ? err.status
    : undefined;
}

/**
 * Pure offline sync state machine with dependency injection for Node tests and Expo runtime.
 * Guarantees persist-before-ACK, per-owner isolation, mutex serialization, cooldown & recovery.
 */
export function createSyncEngine(deps: SyncEngineDeps) {
  const now = deps.now ?? (() => Date.now());
  const inFlight = new Map<string, Promise<SyncResult>>();
  const lastSyncMs = new Map<string, number>();
  const backoffUntilMs = new Map<string, number>();
  const revokedOwners = new Set<string>();
  const listeners = new Set<() => void>();
  let snapshot: SyncStatusSnapshot = { syncing: false, lastSyncAt: null };

  const emit = (next: SyncStatusSnapshot) => {
    if (snapshot.syncing === next.syncing && snapshot.lastSyncAt === next.lastSyncAt) return;
    snapshot = next;
    for (const l of listeners) l();
  };

  const stateKey = (owner: string) => `${STATE_KEY_PREFIX}${owner}`;

  const readState = async (owner: string): Promise<StoredSyncState | null> => {
    try {
      const raw = await deps.kv.getItem(stateKey(owner));
      if (!raw) return null;
      const parsed = JSON.parse(raw) as Partial<StoredSyncState>;
      if (typeof parsed.deviceId === 'string' && typeof parsed.cursor === 'string') {
        return {
          deviceId: parsed.deviceId,
          cursor: parsed.cursor,
          lastSyncAt: typeof parsed.lastSyncAt === 'string' ? parsed.lastSyncAt : null,
          revoked: parsed.revoked === true,
        };
      }
      return null;
    } catch {
      return null;
    }
  };

  const writeState = async (owner: string, state: StoredSyncState): Promise<void> => {
    await deps.kv.setItem(stateKey(owner), JSON.stringify(state));
  };

  const clearSyncState = async (owner: string): Promise<void> => {
    lastSyncMs.delete(owner);
    backoffUntilMs.delete(owner);
    revokedOwners.delete(owner);
    await Promise.resolve(deps.kv.removeItem(stateKey(owner))).catch(() => undefined);
    emit({ syncing: false, lastSyncAt: null });
  };

  const runBootstrapCore = async (params: {
    owner: string;
    farmId: string;
    trigger: SyncEventKind;
    itemsSent?: number;
    onPage?: (p: SyncProgress) => void;
  }): Promise<SyncResult> => {
    const { owner, farmId, trigger, itemsSent = 0, onPage } = params;
    await deps.ensureFreshSession();
    await deps.local.init(farmId);
    let device: SyncDevice;
    try {
      device = await deps.registerDevice(farmId);
    } catch (err) {
      // A remotely signed-out installation is permanently REVOKED on the server (HTTP 409 CONFLICT).
      // After a fresh credential sign-in, mint one fresh installation binding and re-register cleanly.
      if (errorStatusOf(err) === 409 && deps.rotateInstallationId) {
        await deps.rotateInstallationId();
        device = await deps.registerDevice(farmId);
      } else {
        throw err;
      }
    }
    if (device.status === 'REVOKED') {
      revokedOwners.add(owner);
      return { status: 'revoked', appliedChanges: 0 };
    }

    const staging = deps.local.createStagingSession();
    let pageCursor: string | null = (await deps.startSnapshot(farmId, device.id)).snapshotCursor;
    let changesCursor: string | null = null;
    const counts: SyncCounts = {};
    const day = todayLocal();
    let loaded = 0;

    while (pageCursor) {
      const page = await deps.readSnapshotPage(farmId, device.id, pageCursor);
      staging.putBatch(page.items);
      for (const item of page.items) {
        counts[item.entityType] = (counts[item.entityType] ?? 0) + 1;
        if (item.entityType === 'WORK_TASK' && isTodayTask(item.data, day)) {
          counts.todayTasks = (counts.todayTasks ?? 0) + 1;
        }
      }
      loaded += page.items.length;
      onPage?.({ loaded, total: page.totalItems, counts: { ...counts } });
      if (page.hasMore) {
        pageCursor = page.nextPageCursor;
      } else {
        changesCursor = page.changesCursor;
        pageCursor = null;
      }
    }

    // Persist local cache atomically BEFORE acknowledging to server.
    await staging.commit();

    if (!changesCursor) {
      return { status: 'synced', appliedChanges: loaded, counts };
    }

    const ack = await deps.acknowledgeSync(farmId, device.id, changesCursor, trigger, itemsSent);
    await writeState(owner, {
      deviceId: device.id,
      cursor: changesCursor,
      lastSyncAt: ack.lastSyncAt,
    });
    lastSyncMs.set(owner, now());
    emit({ syncing: false, lastSyncAt: ack.lastSyncAt });
    return { status: 'synced', appliedChanges: loaded, lastSyncAt: ack.lastSyncAt, counts };
  };

  const runDeltaCore = async (
    params: { owner: string; farmId: string; trigger: SyncEventKind; itemsSent?: number },
    retriedBootstrap = false,
  ): Promise<SyncResult> => {
    const { owner, farmId, trigger, itemsSent = 0 } = params;
    const stored = await readState(owner);
    if (stored?.revoked || revokedOwners.has(owner)) {
      return { status: 'revoked', appliedChanges: 0 };
    }
    if (!stored) {
      return runBootstrapCore({ ...params, trigger: 'INITIAL_SYNC' });
    }

    await deps.ensureFreshSession();
    await deps.local.init(farmId);

    try {
      let cursor = stored.cursor;
      let hasMore = true;
      const collected: SyncChangeItem[] = [];
      let pages = 0;
      while (hasMore && pages < 50) {
        const page = await deps.readChangesPage(farmId, stored.deviceId, cursor, 200);
        collected.push(...page.items);
        cursor = page.nextCursor;
        hasMore = page.hasMore;
        pages += 1;
      }

      // Persist changes locally BEFORE sending ACK.
      const applied = await deps.local.applyChanges(collected);
      const ack = await deps.acknowledgeSync(farmId, stored.deviceId, cursor, trigger, itemsSent);
      // A checkpoint is durable, but it is not a completed refresh.
      if (hasMore) {
        await writeState(owner, { ...stored, cursor });
        lastSyncMs.delete(owner);
        return { status: 'partial', appliedChanges: applied };
      }
      await writeState(owner, {
        deviceId: stored.deviceId,
        cursor,
        lastSyncAt: ack.lastSyncAt,
      });
      lastSyncMs.set(owner, now());
      emit({ syncing: false, lastSyncAt: ack.lastSyncAt });
      return { status: 'synced', appliedChanges: applied, lastSyncAt: ack.lastSyncAt };
    } catch (err) {
      const code = errorCodeOf(err);
      const status = errorStatusOf(err);
      if (status === 403) {
        revokedOwners.add(owner);
        return { status: 'revoked', appliedChanges: 0 };
      }
      if (status === 429) {
        backoffUntilMs.set(owner, now() + RATE_LIMIT_BACKOFF_MS);
        return { status: 'error', appliedChanges: 0, error: err };
      }
      if (
        !retriedBootstrap &&
        (status === 409 || status === 410 || (code && RESET_CURSOR_CODES.has(code)))
      ) {
        await Promise.resolve(deps.kv.removeItem(stateKey(owner))).catch(() => undefined);
        return runBootstrapCore(params);
      }
      throw err;
    }
  };

  const withMutex = async (owner: string, work: () => Promise<SyncResult>): Promise<SyncResult> => {
    const existing = inFlight.get(owner);
    if (existing) return existing;
    emit({ ...snapshot, syncing: true });
    const run = work()
      .catch((err): SyncResult => {
        const status = errorStatusOf(err);
        if (status === 429) backoffUntilMs.set(owner, now() + RATE_LIMIT_BACKOFF_MS);
        return { status: 'error', appliedChanges: 0, error: err };
      })
      .finally(() => {
        inFlight.delete(owner);
        emit({ ...snapshot, syncing: false });
      });
    inFlight.set(owner, run);
    return run;
  };

  const runBootstrapSync = (params: {
    owner: string;
    farmId: string;
    trigger?: SyncEventKind;
    itemsSent?: number;
    onPage?: (p: SyncProgress) => void;
  }): Promise<SyncResult> => {
    revokedOwners.delete(params.owner);
    return withMutex(params.owner, () =>
      runBootstrapCore({ ...params, trigger: params.trigger ?? 'INITIAL_SYNC' }),
    );
  };

  const syncFarmNow = async (params: {
    owner: string;
    farmId: string;
    trigger: SyncEventKind;
    itemsSent?: number;
    force?: boolean;
  }): Promise<SyncResult> => {
    const { owner, trigger, force = false } = params;
    if (revokedOwners.has(owner)) return { status: 'revoked', appliedChanges: 0 };

    const t = now();
    const backoff = backoffUntilMs.get(owner) ?? 0;
    if (!force && t < backoff) {
      return { status: 'skipped', appliedChanges: 0 };
    }
    if (!force && trigger === 'APP_OPEN') {
      const prev = lastSyncMs.get(owner) ?? 0;
      if (prev > 0 && t - prev < APP_OPEN_COOLDOWN_MS) {
        return { status: 'skipped', appliedChanges: 0 };
      }
    }

    // If a sync is already running and a high-priority trigger arrives (OUTBOX_FLUSH / MANUAL_REFRESH),
    // wait for the current cycle and run one clean follow-up so the event is recorded accurately.
    const existing = inFlight.get(owner);
    if (existing && (trigger === 'OUTBOX_FLUSH' || trigger === 'MANUAL_REFRESH')) {
      await existing;
    }

    return withMutex(owner, () => runDeltaCore(params));
  };

  const hydrateLastSyncAt = async (owner: string): Promise<void> => {
    const stored = await readState(owner);
    if (stored?.lastSyncAt) {
      emit({ ...snapshot, lastSyncAt: stored.lastSyncAt });
    }
  };

  const subscribeStatus = (listener: () => void): (() => void) => {
    listeners.add(listener);
    return () => {
      listeners.delete(listener);
    };
  };

  const getStatus = (): SyncStatusSnapshot => snapshot;

  return {
    runBootstrapSync,
    syncFarmNow,
    clearSyncState,
    hydrateLastSyncAt,
    subscribeStatus,
    getStatus,
  };
}
