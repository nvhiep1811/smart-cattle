import { api } from './client';

// Contract: docs/api/openapi-health-cases-v1.yaml (signs, cow states) and openapi-health-v1.json (POST /health-records).

export interface HealthSign {
  code: string;
  label: string;
  points: number;
  contagious: boolean;
  urgent: boolean;
}

export type CaseStatus = 'SUSPECTED' | 'MONITORING' | 'TREATING' | 'REVIEW' | 'CLOSED';

/** A cow's open case, or a closed one still keeping it from sale (withdrawalUntil). */
export interface CowState {
  cattleId: string;
  caseId: string;
  status: CaseStatus;
  severity: 'MILD' | 'MODERATE' | 'SEVERE' | null;
  contagious: boolean;
  isolated: boolean;
  separatedInPlace: boolean;
  withdrawalUntil: string | null;
  /** The barn of the cow's lot; on a CLOSED isolated row, where the recovered cow goes back to. */
  homeBarnName: string | null;
  /** How a CLOSED row's case ended; null for one closed before the book. */
  outcome: 'RECOVERED' | 'NOT_SICK' | 'DIED' | 'CULLED' | null;
}

export interface Separation {
  mode: 'MOVED' | 'IN_PLACE';
  toBarnId?: string | null;
}

export interface HealthReport {
  cattleId: string;
  /** Local business date-time, e.g. 2026-11-06T07:12:00. */
  observedAt: string;
  symptoms: string;
  signs: string[];
  temperature: number | null;
  followUp?: string | null;
  note?: string | null;
  separation?: Separation | null;
  /** Only when nothing is picked and no temperature is taken (typed signs only): the server has nothing to triage. */
  severity?: 'MILD' | null;
}

export const getHealthSigns = (farmId: string) => api<HealthSign[]>('/health-signs', { farmId });

export const getCowStates = (farmId: string) => api<CowState[]>('/health-cases/states', { farmId });

/** The server triages the signs, opens or joins the cow's case and, when asked, separates it at once. */
export const reportHealth = (farmId: string, body: HealthReport, key: string) =>
  api<{ id: string }>('/health-records', {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

export interface ReportPhoto {
  id: string;
  fileName: string;
  mediaType: string | null;
  sizeBytes: number;
  downloadPath: string;
}

/** Binds scanned photos (up to 5 per call) to the worker's own report, within a day of sending it. */
export const bindReportPhotos = (
  farmId: string,
  recordId: string,
  attachmentIds: string[],
  late = false,
) =>
  api<ReportPhoto[]>(`/${late ? 'late-health-reports' : 'health-records'}/${recordId}/photos`, {
    method: 'POST',
    farmId,
    body: { attachmentIds },
  });
