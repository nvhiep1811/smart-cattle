import type { components } from '@/api/generated/health-cases';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-health-cases-v1.yaml. Sổ bệnh: one open case per cow; owners read it and decide.
export type CaseSummary = components['schemas']['CaseSummary'];
export type CaseDetail = components['schemas']['CaseDetail'];
export type CaseEntry = components['schemas']['Entry'];
export type CaseStatus = components['schemas']['CaseStatus'];
export type DecisionRequest = components['schemas']['DecisionRequest'];
export type CaseAction = DecisionRequest['action'];
export type CaseView = 'OPEN' | 'CLOSED';
export type SimilarCase = components['schemas']['Similar'];
export type SimilarCases = components['schemas']['SimilarCases'];
export type HealthSign = components['schemas']['Sign'];
export type PlanItem = components['schemas']['PlanItem'];
export type TreatmentWork = components['schemas']['WorkItem'];

/** Owner: apply a treatment protocol from a start date; the case is then treated. */
export const applyTreatmentPlan = (
  farmId: string,
  id: string,
  body: { templateId: string; startDate: string; expectedVersion: number },
  idempotencyKey: string,
) =>
  apiRequest<CaseDetail>(`/health-cases/${id}/plan`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** Owner: the case's plan tasks on a date, with what was handed out. */
export const getTreatmentDay = (farmId: string, id: string, date: string) =>
  apiRequest<PlanItem[]>(`/health-cases/${id}/day`, { farmId, query: { date } });

/** Owner: hand one of the day's plan tasks to a worker. */
export const assignTreatmentTask = (
  farmId: string,
  id: string,
  body: { date: string; slot: string; membershipId: string },
  idempotencyKey: string,
) =>
  apiRequest<PlanItem>(`/health-cases/${id}/assign`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** Owner: hand out walking a recovered cow back from isolation; it moves once that task is handed in. */
export const giveCaseReturn = (
  farmId: string,
  id: string,
  body: { toBarnId: string; at: string; membershipId: string },
  idempotencyKey: string,
) =>
  apiRequest<CaseDetail>(`/health-cases/${id}/return`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/**
 * Owner: hand out culling the cow of a case closed as culled (strict: the vet's record and photos). The cow leaves the
 * farm only when the owner accepts the handed-in work.
 */
export const giveCaseCull = (
  farmId: string,
  id: string,
  body: { at: string; membershipId: string },
  idempotencyKey: string,
) =>
  apiRequest<CaseDetail>(`/health-cases/${id}/cull`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** The signs a report picks (and a treatment protocol fits), in display order. */
/** Every treated cow's plan tasks on a date, for Việc hôm nay (owner). */
export const listTreatmentWork = (farmId: string, date: string) =>
  apiRequest<TreatmentWork[]>('/health-cases/work', { farmId, query: { date } });

export const listHealthSigns = (farmId: string) =>
  apiRequest<HealthSign[]>('/health-signs', { farmId });

/** Owner: a sign put on the farm's list; with an intake, its cows that showed the typed sign take the listed one. */
export const addHealthSign = (
  farmId: string,
  body: { label: string; contagious: boolean; intakeTaskId?: string | null },
) => apiRequest<HealthSign>('/health-signs', { method: 'POST', farmId, body });

/** Open cases (waiting for a decision first) or the latest 100 closed ones. */
export const listHealthCases = (farmId: string, view: CaseView) =>
  apiRequest<CaseSummary[]>('/health-cases', { farmId, query: { view } });

export const getHealthCase = (farmId: string, id: string) =>
  apiRequest<CaseDetail>(`/health-cases/${id}`, { farmId });

/** Up to 3 older cases that looked like this one, best first; a reference, never a diagnosis. */
export const getSimilarCases = (farmId: string, id: string) =>
  apiRequest<SimilarCases>(`/health-cases/${id}/similar`, { farmId });

/** The key is made once per decision, so a retried press decides once. */
export const decideHealthCase = (
  farmId: string,
  id: string,
  body: DecisionRequest,
  idempotencyKey: string,
) =>
  apiRequest<CaseDetail>(`/health-cases/${id}/decision`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** A photo the reporter bound to a health report (the attachment module's FileSummary). */
export type ReportPhoto = {
  id: string;
  fileName: string;
  mediaType: 'image/png' | 'image/jpeg' | 'application/pdf';
  sizeBytes: number;
  downloadPath: string;
};

/** Photos of a report: its writer and the owners read them. */
export const listReportPhotos = (farmId: string, recordId: string) =>
  apiRequest<ReportPhoto[]>(`/health-records/${recordId}/photos`, { farmId });
