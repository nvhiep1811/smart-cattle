import type { components } from '@/api/generated/core';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (subscription read + public plan catalog).
export type ActiveSubscription = components['schemas']['ActiveSubscription'];
export type ServicePlan = components['schemas']['ServicePlan'];

export const getActiveSubscription = (farmId: string) =>
  apiRequest<ActiveSubscription>(`/farms/${farmId}/subscription/active`, { farmId });

export const listServicePlans = () =>
  apiRequest<ServicePlan[]>('/service-plans', { anonymous: true });
