import { api } from './client';
import type { MeterUsage } from '../utils/aiQuota';

export async function getAiMeters(farmId: string) {
  const result = await api<{ aiUsage?: { meters: MeterUsage[] } | null }>(
    `/farms/${farmId}/subscription/entitlements`,
    { farmId },
  );
  return result.aiUsage?.meters ?? [];
}
