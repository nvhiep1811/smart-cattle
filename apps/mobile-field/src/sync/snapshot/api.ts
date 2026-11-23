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

type Device = { id: string; status: 'ACTIVE' | 'REVOKED' };

/** Same installation and membership always returns the same server device id. */
export async function registerDevice(farmId: string): Promise<Device> {
  return api<Device>('/sync/devices', {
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
