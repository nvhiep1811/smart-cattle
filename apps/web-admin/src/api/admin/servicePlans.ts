import { apiRequest } from '@/api/http';
import type { components } from '@/api/generated/service-plan-admin';

/*
 * Service plan catalogue for the Super Admin (UC38). Every plan, drafts and stopped ones included.
 *
 *   GET   /admin/service-plans                 → AdminPlan[]
 *   POST  /admin/service-plans                 → a new plan, always a draft (DISABLED)
 *   PUT   /admin/service-plans/{id}            → edit a draft (never sold, not default); the code cannot change
 *   PATCH /admin/service-plans/{id}/status     → publish (ACTIVE: needs a price, a period and a policy) or stop
 *   PATCH /admin/service-plans/{id}/name       → the display name only, on any plan (sold and default ones too)
 *   PATCH /admin/service-plans/{id}/price      → the VND price, on any non-default plan (active, stopped or sold)
 *   PUT   /admin/service-plans/{id}/policy     → the plan's limits; every save is a new policy revision. Farms that
 *                                                paid keep the revision they bought; the default plan applies at once.
 *
 * Every write takes the plan's current `version` and answers 409 when someone else changed it first.
 */

type S = components['schemas'];

export type AdminPlan = S['AdminPlan'];
export type PlanPolicy = S['EntitlementPolicy'];
export type PlanPolicyView = S['PlanPolicyView'];
export type PlanStatus = AdminPlan['status'];

export interface PlanConfiguration {
  code: string;
  name: string;
  price: number;
  billingPeriodMonths: number;
}

const body = (c: PlanConfiguration): S['CreatePlan'] => ({
  ...c,
  currency: 'VND',
  // Limits live in the policy; the legacy free-form fields stay empty.
  features: [],
  limits: {},
});

export const listAdminPlans = () => apiRequest<AdminPlan[]>('/admin/service-plans');

export const createPlanDraft = (configuration: PlanConfiguration) =>
  apiRequest<AdminPlan>('/admin/service-plans', { method: 'POST', body: body(configuration) });

export const updatePlanDraft = (
  id: string,
  expectedVersion: number,
  configuration: PlanConfiguration,
) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}`, {
    method: 'PUT',
    body: { expectedVersion, configuration: body(configuration) },
  });

export const changePlanStatus = (id: string, expectedVersion: number, status: PlanStatus) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}/status`, {
    method: 'PATCH',
    body: { expectedVersion, status },
  });

export const updatePlanPolicy = (id: string, expectedVersion: number, policy: PlanPolicy) =>
  apiRequest<PlanPolicyView>(`/admin/service-plans/${id}/policy`, {
    method: 'PUT',
    body: { expectedVersion, policy },
  });

export const renamePlan = (id: string, expectedVersion: number, name: string) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}/name`, {
    method: 'PATCH',
    body: { expectedVersion, name },
  });

export const updatePlanPrice = (id: string, expectedVersion: number, price: number) =>
  apiRequest<AdminPlan>(`/admin/service-plans/${id}/price`, {
    method: 'PATCH',
    body: { expectedVersion, price },
  });
