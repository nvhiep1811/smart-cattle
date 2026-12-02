import { api } from '@/api/client';
import { appVersion, getInstallationId, platform } from '@/lib/device';

export type EntityType =
  | 'CATTLE'
  | 'BARN'
  | 'PRODUCTION_BATCH'
  | 'GROWTH_RECORD'
  | 'FEED_TYPE'
  | 'FEEDING_SCHEDULE'
  | 'DAILY_FEED_LOG'
  | 'CARE_SCHEDULE'
  | 'CARE_RECORD'
  | 'VACCINATION_SCHEDULE'
  | 'VACCINATION_TARGET'
  | 'VACCINATION_RECORD'
  | 'WORK_TASK';

export type SyncEventKind =
  | 'INITIAL_SYNC'
  | 'APP_OPEN'
  | 'ONLINE_RECOVERY'
  | 'OUTBOX_FLUSH'
  | 'MANUAL_REFRESH';

export type SnapshotItem = {
  entityType: EntityType;
  entityId: string;
  data: Record<string, unknown>;
};

export type SnapshotPage = {
  items: SnapshotItem[];
  totalItems: number;
  hasMore: boolean;
  nextPageCursor: string | null;
  changesCursor: string | null;
};

export type SyncChangeItem = {
  sequence: number;
  entityType: EntityType;
  entityId: string;
  operation: 'UPSERT' | 'DELETE';
  data: Record<string, unknown> | null;
};

export type ChangesPage = {
  items: SyncChangeItem[];
  nextCursor: string;
  hasMore: boolean;
};

export type AckResponse = {
  acknowledgedSequence: number;
  lastSyncAt: string;
};

export type SyncDevice = { id: string; status: 'ACTIVE' | 'REVOKED' };

/** Same installation and membership always returns the same server device id. */
export async function registerDevice(farmId: string): Promise<SyncDevice> {
  return api<SyncDevice>('/sync/devices', {
    method: 'POST',
    farmId,
    body: { installationId: await getInstallationId(), platform, appVersion },
  });
}

export const startSnapshot = (farmId: string, deviceId: string) =>
  api<{ snapshotCursor: string; expiresAt: string }>('/sync/bootstrap', {
    method: 'POST',
    farmId,
    body: { deviceId },
  });

export const readSnapshotPage = (farmId: string, deviceId: string, cursor: string) =>
  api<SnapshotPage>('/sync/bootstrap', { farmId, query: { deviceId, cursor, limit: 200 } });

export const readChangesPage = (
  farmId: string,
  deviceId: string,
  cursor: string,
  limit = 200,
) => api<ChangesPage>('/sync/changes', { farmId, query: { deviceId, cursor, limit } });

export const acknowledgeSync = (
  farmId: string,
  deviceId: string,
  cursor: string,
  trigger: SyncEventKind,
  itemsSent = 0,
) =>
  api<AckResponse>('/sync/ack', {
    method: 'POST',
    farmId,
    body: {
      deviceId,
      cursor,
      trigger,
      ...(trigger === 'OUTBOX_FLUSH' ? { itemsSent: Math.max(0, Math.min(500, itemsSent)) } : {}),
    },
  });
