import { api } from './client';
import type { HealthIndex, HealthSeverity } from './farm.api';

export type CattleHealthStatus = 'HEALTHY' | 'MONITORING' | 'TREATING';

export interface CattleSummary {
  id: string;
  code: string;
  name?: string | null;
  breed?: string | null;
  barnId?: string | null;
  barnName?: string | null;
  gender?: 'MALE' | 'FEMALE' | string;
  weightKg?: number | null;
  healthStatus?: CattleHealthStatus | string | null;
  birthDate?: string | null;
}

export type Cow = {
  id: string;
  code: string;
  breed: string | null;
  status: 'ACTIVE' | string;
  barnId: string | null;
};

export type CattlePage<T> = { items: T[]; page: { totalElements: number } };

/** Backend pages are at most 50 rows (PageResponse.validate); a herd can be larger, so read every page. */
const CATTLE_PAGE_SIZE = 50;

export async function fetchCattleList(farmId: string): Promise<CattleSummary[]> {
  const all: CattleSummary[] = [];
  for (let page = 0; ; page++) {
    const res = await api<{ items: CattleSummary[]; page: { totalPages: number } }>('/cattle', {
      farmId,
      query: { page, size: CATTLE_PAGE_SIZE },
    });
    all.push(...(res.items ?? []));
    if (page + 1 >= (res.page?.totalPages ?? 0)) return all;
  }
}

export async function listCattle(farmId: string, search?: string): Promise<Cow[]> {
  const res = await api<CattlePage<Cow>>('/cattle', {
    farmId,
    query: { status: 'ACTIVE', size: 50, search: search?.trim() || undefined },
  });
  return res.items;
}

/** GET /cattle/{id}/twin, the fields the field app shows. Times without offset are farm-local. */
export interface CattleTwin {
  id: string;
  code: string;
  breed: string | null;
  sex: 'MALE' | 'FEMALE' | null;
  ageMonths: number | null;
  status: string;
  barn: { id: string; name: string; purpose: string | null } | null;
  intake: { entryDate: string; weightKg: number | null; source: string | null } | null;
  daysOnFarm: number | null;
  healthIndex: HealthIndex | null;
  /** Latest first, at most four. */
  temperatures: { celsius: number; observedAt: string }[];
  /** Intake weight first, then every weigh-in, oldest first. */
  weights: { measuredAt: string; weightKg: number }[];
  cases: {
    id: string;
    observedAt: string;
    symptoms: string;
    severity: HealthSeverity;
    temperature: number | null;
    recordedBy: string | null;
  }[];
  vaccinations: {
    given: { vaccineName: string; vaccinatedAt: string }[];
    due: { vaccineName: string; scheduledDate: string }[];
  };
}

export const getCattleTwin = (farmId: string, id: string) =>
  api<CattleTwin>(`/cattle/${id}/twin`, { farmId });

export interface WeighIn {
  /** Farm-local date-time, e.g. 2026-11-07T07:12:00. */
  measuredAt: string;
  weightKg: number;
  note?: string | null;
}

/** A weigh-in; field workers may record one. */
export const addWeighIn = (farmId: string, cattleId: string, body: WeighIn, key: string) =>
  api<{ id: string }>(`/cattle/${cattleId}/growth-records`, {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });
