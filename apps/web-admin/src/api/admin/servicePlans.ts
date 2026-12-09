import { apiRequest } from '@/api/http';
import type { components } from '@/api/generated/service-plan-admin';
import type { components as Core } from '@/api/generated/core';

/*
 * Service plan catalogue for the Super Admin (UC38). Every plan, drafts and stopped ones included. Every plan is priced
 * by its formula (yearly, by herd size).
 *
 *   GET   /admin/service-plans                 → AdminPlan[]
 *   POST  /admin/service-plans                 → a new formula draft (DISABLED) from `{code, name}`
 *   PATCH /admin/service-plans/{id}/status     → publish (ACTIVE: needs a valid formula, priced at its smallest herd) or stop
 *   PATCH /admin/service-plans/{id}/name       → the display name only, on any plan (sold and default ones too)
 *   PUT   /admin/service-plans/{id}/formula    → the plan's pricing formula; every save bumps `formulaRevision` (409 when stale)
 *   POST  /admin/service-plans/formula/preview → the quote for N cows, nothing saved
 *
 * Every write takes the plan's current `version` (or `formulaRevision`) and answers 409 when someone else changed it first.
 */

type S = components['schemas'];

export type AdminPlan = S['AdminPlanWithFormula'];
export type PlanFormula = S['PlanFormula'];
export type PlanQuote = Core['schemas']['PlanQuote'];
export type PlanStatus = AdminPlan['status'];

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

export const updatePlanFormula = (id: string, expectedRevision: number, formula: PlanFormula) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}/formula`, {
    method: 'PUT',
    body: { expectedRevision, formula },
  });

export const previewPlanFormula = (formula: PlanFormula, cows: number) =>
  apiRequest<PlanQuote>('/admin/service-plans/formula/preview', {
    method: 'POST',
    body: { formula, cows },
  });
