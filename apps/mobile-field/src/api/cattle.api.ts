import { API_URL } from '@/config';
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

/** Every active cow in the farm across pages (50 per page), for ear-tag lookup in the field assistant. */
export async function listActiveCattle(farmId: string): Promise<Cow[]> {
  const all: Cow[] = [];
  for (let page = 0; ; page++) {
    const res = await api<{ items: Cow[]; page: { totalPages: number } }>('/cattle', {
      farmId,
      query: { status: 'ACTIVE', page, size: CATTLE_PAGE_SIZE },
    });
    all.push(...(res.items ?? []));
    if (page + 1 >= (res.page?.totalPages ?? 0)) return all;
  }
}

/** GET /cattle/{id}/twin, the fields the field app shows. Times without offset are farm-local. */
export type CowIsolation = 'MOVED' | 'IN_PLACE' | 'BARN' | null;
export type CowPending = 'TEMPERATURE' | 'WEIGHT' | 'SKIN' | 'SIGNS';

/** Undecided readings saying the cow is not well: what they saw is its state until the owner decides. */
export type WaitingReadings = {
  taskId: string;
  measuredAt: string;
  temperature: number | null;
  weightKg: number | null;
  /** The signs seen, in words. */
  signs: string | null;
  scanId: string | null;
  scanLabel: 'LSD' | 'HEALTHY' | null;
  scanConfidence: number | null;
} | null;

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
  /** AI skin scans in the record (accepted), latest first. */
  scans: {
    id: string;
    label: 'LSD' | 'HEALTHY';
    diseaseName: string;
    confidence: number;
    analyzedAt: string;
    note: string | null;
    recordedBy: string | null;
  }[];
  /** "Việc khác" done for the cow on a worker's own and accepted, latest first. */
  works?: {
    taskId: string;
    title: string;
    note: string | null;
    doneAt: string;
    doneBy: string | null;
  }[];
  /** Kept apart: in the barn it was taken to (MOVED), where it stood (IN_PLACE), or in an isolation barn (BARN). */
  isolation?: CowIsolation;
  /** What its urgent readings sent at once changed while the owner has not decided: these readouts blink. */
  pending?: CowPending[];
  waiting?: WaitingReadings;
}

export const getCattleTwin = (farmId: string, id: string) =>
  api<CattleTwin>(`/cattle/${id}/twin`, { farmId });

/** A skin scan's photo, read with the person's token (useImageHeaders). */
/** A scan's photo, whole or as a thumbnail of a long edge (160 for small squares, 480 for a first look). */
export const scanImageUrl = (scanId: string, edge?: 160 | 480) =>
  `${API_URL}/diagnoses/${scanId}/image${edge ? `?w=${edge}` : ''}`;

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
