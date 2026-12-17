import { invariant } from '../../lib/invariants.ts';
import type { KeyValueStorage } from '../storage/types';
import type { EntityType, SnapshotItem, SyncChangeItem } from './api';

const STORAGE_KEY_PREFIX = 'smartcattle_sync_store_';

export type EntityMap = Map<string, Record<string, unknown>>;
export type StoreData = Map<EntityType, EntityMap>;

const memoryFallbackStorage: KeyValueStorage = (() => {
  const map = new Map<string, string>();
  return {
    getItem: (key) => map.get(key) ?? null,
    setItem: (key, val) => {
      map.set(key, val);
    },
    removeItem: (key) => {
      map.delete(key);
    },
  };
})();

/**
 * Local Offline Storage Engine for SmartCattle Mobile
 *
 * Implements Staging -> Atomic Swap to guarantee transactional integrity:
 * - When bootstrap sync starts, new data writes into a dedicated Staging session.
 * - If network drops mid-stream, the previously active store remains intact.
 * - On full snapshot completion, staging atomically swaps to active and saves.
 */
export class LocalStore {
  private activeStore: StoreData = new Map();
  private isLoaded = false;
  private currentFarmId: string | null = null;
  private storage: KeyValueStorage;

  constructor(storage?: KeyValueStorage) {
    this.storage = storage ?? memoryFallbackStorage;
  }

  /**
   * Configures an external storage adapter (e.g. SecureStore or AsyncStorage).
   */
  setStorageAdapter(adapter: KeyValueStorage): void {
    this.storage = adapter;
  }

  /**
   * Loads the active local database for the given farm from storage.
   */
  async init(farmId: string): Promise<void> {
    if (this.isLoaded && this.currentFarmId === farmId) return;

    this.currentFarmId = farmId;
    this.activeStore.clear();

    try {
      const raw = await this.storage.getItem(`${STORAGE_KEY_PREFIX}${farmId}`);
      if (raw) {
        const parsed = JSON.parse(raw) as Record<string, Record<string, Record<string, unknown>>>;
        for (const [typeKey, entities] of Object.entries(parsed)) {
          const map: EntityMap = new Map();
          for (const [id, data] of Object.entries(entities)) {
            map.set(id, data);
          }
          this.activeStore.set(typeKey as EntityType, map);
        }
      }
    } catch (err) {
      console.warn('[LocalStore] Could not load offline cache; starting fresh.', err);
    } finally {
      this.isLoaded = true;
    }
  }

  /**
   * Creates a dedicated Staging session for incoming sync pages.
   */
  createStagingSession(): StagingSession {
    invariant(this.currentFarmId, 'LocalStore must be initialized with a farmId before syncing.');
    return new StagingSession(this.currentFarmId, this.storage, (swappedData) => {
      this.activeStore = swappedData;
      this.isLoaded = true;
    });
  }

  /**
   * Retrieves all cached entities of a given type.
   */
  getEntities<T = Record<string, unknown>>(entityType: EntityType): T[] {
    const map = this.activeStore.get(entityType);
    if (!map) return [];
    return Array.from(map.values()) as T[];
  }

  /**
   * Retrieves a single cached entity by type and ID.
   */
  getEntity<T = Record<string, unknown>>(entityType: EntityType, entityId: string): T | null {
    const map = this.activeStore.get(entityType);
    if (!map) return null;
    const item = map.get(entityId);
    return (item as T) ?? null;
  }

  /**
   * Cached helper: list cattle with optional ear-tag search.
   */
  listCattle(
    search?: string,
  ): { id: string; code: string; breed: string | null; status: string; barnId: string | null }[] {
    const cattle = this.getEntities<{
      id: string;
      code: string;
      breed?: string;
      status: string;
      barnId?: string;
    }>('CATTLE');
    if (!search || !search.trim()) return cattle as any;

    const query = search.trim().toLowerCase();
    return cattle.filter((c) => c.code?.toLowerCase().includes(query)) as any;
  }

  /**
   * Cached helper: list tasks scheduled for today.
   */
  listTasksToday(dayString?: string): Record<string, unknown>[] {
    const day = dayString ?? new Date().toISOString().slice(0, 10);
    const tasks = this.getEntities<Record<string, unknown>>('WORK_TASK');
    return tasks.filter((t) => {
      if (t.status === 'CANCELLED') return false;
      const when = [t.scheduledAt, t.dueAt].find((v): v is string => typeof v === 'string');
      return when?.slice(0, 10) === day;
    });
  }

  /**
   * Applies committed change-feed items (UPSERT/DELETE) and persists atomically before ACK.
   * Per openapi-sync-changes-v1: deleting CATTLE discards its offline GROWTH_RECORD cache too.
   */
  async applyChanges(items: readonly SyncChangeItem[]): Promise<number> {
    if (items.length === 0) return 0;
    invariant(
      this.currentFarmId,
      'LocalStore must be initialized with a farmId before applying changes.',
    );
    for (const item of items) {
      if (item.operation === 'UPSERT' && item.data) {
        let map = this.activeStore.get(item.entityType);
        if (!map) {
          map = new Map();
          this.activeStore.set(item.entityType, map);
        }
        map.set(item.entityId, item.data);
      } else if (item.operation === 'DELETE') {
        this.activeStore.get(item.entityType)?.delete(item.entityId);
        if (item.entityType === 'CATTLE') {
          const growth = this.activeStore.get('GROWTH_RECORD');
          if (growth) {
            for (const [id, rec] of growth.entries()) {
              if (rec.cattleId === item.entityId) growth.delete(id);
            }
          }
        }
      }
    }
    const serializable: Record<string, Record<string, Record<string, unknown>>> = {};
    for (const [typeKey, entities] of this.activeStore.entries()) {
      serializable[typeKey] = Object.fromEntries(entities.entries());
    }
    await this.storage.setItem(
      `${STORAGE_KEY_PREFIX}${this.currentFarmId}`,
      JSON.stringify(serializable),
    );
    return items.length;
  }

  /**
   * Clears the active cache for the current farm.
   */
  async clear(): Promise<void> {
    if (this.currentFarmId) {
      await this.storage.removeItem(`${STORAGE_KEY_PREFIX}${this.currentFarmId}`);
    }
    this.activeStore.clear();
    this.isLoaded = false;
  }
}

/**
 * Isolated staging store used during background download.
 */
export class StagingSession {
  private stagingData: StoreData = new Map();
  private farmId: string;
  private storage: KeyValueStorage;
  private onCommit: (data: StoreData) => void;

  constructor(farmId: string, storage: KeyValueStorage, onCommit: (data: StoreData) => void) {
    this.farmId = farmId;
    this.storage = storage;
    this.onCommit = onCommit;
  }

  /**
   * Buffers a batch of snapshot items into staging memory.
   */
  putBatch(items: SnapshotItem[]): void {
    for (const item of items) {
      let map = this.stagingData.get(item.entityType);
      if (!map) {
        map = new Map();
        this.stagingData.set(item.entityType, map);
      }
      map.set(item.entityId, item.data);
    }
  }

  /**
   * Atomically commits staged items to permanent storage and swaps active memory.
   */
  async commit(): Promise<void> {
    const serializable: Record<string, Record<string, Record<string, unknown>>> = {};
    for (const [typeKey, entities] of this.stagingData.entries()) {
      serializable[typeKey] = Object.fromEntries(entities.entries());
    }

    await this.storage.setItem(`${STORAGE_KEY_PREFIX}${this.farmId}`, JSON.stringify(serializable));
    this.onCommit(this.stagingData);
  }
}

export const localStore = new LocalStore();
