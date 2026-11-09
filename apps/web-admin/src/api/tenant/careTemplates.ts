import type { components } from '@/api/generated/care-templates';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-care-templates-v1.yaml. Owners write; owners and workers read. A lot keeps a copy of
// the template it was applied from.
export type CareTemplate = components['schemas']['Template'];
export type CareTemplateInput = components['schemas']['TemplateRequest'];
export type CareProtocol = components['schemas']['Protocol'];
/** LOT: lot methods; CATTLE: treatment protocols for one sick cow. */
export type CareScope = 'LOT' | 'CATTLE';
export type CareTask = components['schemas']['Task'];
export type CarePhase = components['schemas']['Phase'];
export type CareTaskKind = components['schemas']['TaskKind'];
export type CarePlan = components['schemas']['Plan'];
export type SupplyCheck = components['schemas']['SupplyCheck'];
export type SupplyLine = components['schemas']['SupplyLine'];

export const listCareTemplates = (farmId: string, scope: CareScope = 'LOT') =>
  apiRequest<CareTemplate[]>('/care-templates', { farmId, query: { scope } });

export const createCareTemplate = (
  farmId: string,
  body: CareTemplateInput,
  idempotencyKey: string,
) => apiRequest<CareTemplate>('/care-templates', { method: 'POST', farmId, body, idempotencyKey });

export const replaceCareTemplate = (farmId: string, id: string, body: CareTemplateInput) =>
  apiRequest<CareTemplate>(`/care-templates/${id}`, { method: 'PUT', farmId, body });

export const deleteCareTemplate = (farmId: string, id: string) =>
  apiRequest<null>(`/care-templates/${id}`, { method: 'DELETE', farmId });

/** Every lot's plan (owners and workers). */
export const listCarePlans = (farmId: string) => apiRequest<CarePlan[]>('/care-plans', { farmId });

/** Owner only: put a copy of the template on the lot, day 1 on startDate (replaces any plan it had). */
export const applyCarePlan = (
  farmId: string,
  lotId: string,
  body: { templateId: string; startDate: string },
) =>
  apiRequest<CarePlan>(`/production-batches/${lotId}/care-plan`, { method: 'PUT', farmId, body });

/**
 * Owner only, nothing saved: what the template would take from the stock for the lot from startDate, how many days
 * the stock covers, what to buy, and whether it is short on the first day (then applying is refused).
 */
export const checkCarePlanSupplies = (
  farmId: string,
  lotId: string,
  body: { templateId: string; startDate: string },
) =>
  apiRequest<SupplyCheck>(`/production-batches/${lotId}/care-plan/check`, {
    method: 'POST',
    farmId,
    body,
  });

/** Owner only: change this lot's copy (length and phases); the template stays as it is. */
export const patchCarePlan = (
  farmId: string,
  lotId: string,
  body: { lengthDays: number; phases: CarePhase[] },
) =>
  apiRequest<CarePlan>(`/production-batches/${lotId}/care-plan`, {
    method: 'PATCH',
    farmId,
    body,
  });

/** Owner only: take the plan off the lot. */
export const removeCarePlan = (farmId: string, lotId: string) =>
  apiRequest<null>(`/production-batches/${lotId}/care-plan`, { method: 'DELETE', farmId });
