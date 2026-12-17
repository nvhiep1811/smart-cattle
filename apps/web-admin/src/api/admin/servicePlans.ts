import { apiRequest } from '@/api/http';
import type { components } from '@/api/generated/service-plan-admin';
import type { components as Core } from '@/api/generated/core';

/** Fixed-period pricing and shared limits for the Super Admin. Existing plans can carry legacy formula data. */

type S = components['schemas'];

export type AdminPlan = S['AdminPlanWithFormula'];
export type PlanStatus = AdminPlan['status'];
export type FixedPlanConfig = Core['schemas']['FixedPlanConfig'];
export type FixedPlanPolicy = Core['schemas']['FixedPlanPolicy'];
export type PeriodPrice = Core['schemas']['PeriodPrice'];
export type PeriodSavings = Core['schemas']['PeriodSavings'];
export type UpdateFixedPricingRequest = Core['schemas']['UpdateFixedPricingRequest'];
export type SharedCaps = Core['schemas']['SharedCaps'];
export type UpdateSharedCapsRequest = Core['schemas']['UpdateSharedCapsRequest'];

export const listAdminPlans = () => apiRequest<AdminPlan[]>('/admin/service-plans');

export const createPlanDraft = (draft: { code: string; name: string }) =>
  apiRequest<AdminPlan>('/admin/service-plans', {
    method: 'POST',
    body: { ...draft, currency: 'VND', features: [], limits: {} } satisfies S['CreateFormulaDraft'],
  });

export const changePlanStatus = (id: string, expectedVersion: number, status: PlanStatus) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}/status`, {
    method: 'PATCH',
    body: { expectedVersion, status },
  });

export const renamePlan = (id: string, expectedVersion: number, name: string) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}/name`, {
    method: 'PATCH',
    body: { expectedVersion, name },
  });

export const updateFixedPricing = (id: string, body: UpdateFixedPricingRequest) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}/fixed-pricing`, {
    method: 'PUT',
    body,
  });

export const getSharedCaps = () => apiRequest<SharedCaps>('/admin/subscription-shared-caps');

export const updateSharedCaps = (body: UpdateSharedCapsRequest) =>
  apiRequest<SharedCaps>('/admin/subscription-shared-caps', {
    method: 'PUT',
    body,
  });
