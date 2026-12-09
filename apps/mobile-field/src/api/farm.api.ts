import { api } from './client';
import type { CowIsolation, CowPending, WaitingReadings } from './cattle.api';

/** Farm-local times as the backend sends them, e.g. "06:00:00". */
export interface FarmWorkBreak {
  startsAt: string;
  endsAt: string;
}

export interface FarmWorkSchedule {
  startsAt: string;
  endsAt: string;
  breaks: FarmWorkBreak[];
  updatedBy: string;
  updatedAt: string;
}

/** The farm's working day (UC03 1.2); null until the owner sets one. */
export const getWorkSchedule = (farmId: string) =>
  api<FarmWorkSchedule | null>(`/farms/${farmId}/work-schedule`, { farmId });

export interface Farm {
  id: string;
  name: string;
  address?: string | null;
  provinceCode?: string | null;
  countryCode?: string | null;
}

/** The selected farm; any active member may read it. */
export const getFarm = (farmId: string) => api<Farm>(`/farms/${farmId}`, { farmId });

export interface Barn {
  id: string;
  name: string;
  capacity: number;
  occupancy: number;
  status: string;
  layout?: { purpose?: string | null } | null;
  /** The running lot holding the barn (#22); null when none; absent from servers before #22. */
  lotId?: string | null;
  /** An intake is waiting for this barn (#22). */
  intakePending?: boolean;
}

/** The farm's barns (any member, up to 50). */
export const listBarns = async (farmId: string) =>
  (await api<{ items: Barn[] }>('/barns', { farmId, query: { page: 0, size: 50 } })).items;

export type HealthSeverity = 'MILD' | 'MODERATE' | 'SEVERE';

/** One of the five groups of the cow's health index; points is null when the farm has no data for it. */
export interface HealthFactor {
  kind: 'TEMPERATURE' | 'DAILY_GAIN' | 'HEALTH_CASES' | 'VACCINATION' | 'SKIN_SCAN';
  points: number | null;
  maxPoints: number;
}

export interface HealthIndex {
  score: number | null;
  factors: HealthFactor[];
}

/** A cow standing in the barn: latest weigh-in (else intake weight) and its most recent health record. */
export interface SlotCow {
  id: string;
  code: string;
  breed: string | null;
  sex: 'MALE' | 'FEMALE' | null;
  slotNo: number | null;
  latestWeightKg: number | null;
  lastWeighedAt: string | null;
  latestHealth: {
    id: string;
    severity: HealthSeverity;
    observedAt: string;
    symptoms: string;
    temperature: number | null;
  } | null;
  healthIndex: HealthIndex | null;
  isolation?: CowIsolation;
  pending?: CowPending[];
  waiting?: WaitingReadings;
}

export interface BarnSlots {
  id: string;
  name: string;
  status: string;
  capacity: number;
  occupancy: number;
  layout?: { purpose?: string | null } | null;
  cattle: SlotCow[];
  /** How many of its cattle are kept apart; a barn not for isolation then shows "Đang cách ly". */
  isolated?: number;
}

/** A barn and its active cattle (any member of the farm). */
export const getBarnSlots = (farmId: string, barnId: string) =>
  api<BarnSlots>(`/barns/${barnId}/slots`, { farmId });
