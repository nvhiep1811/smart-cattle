import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback } from 'react';
import { getSharedCaps, listAdminPlans } from '@/api/admin/servicePlans';

export const adminPlanKeys = {
  all: ['admin', 'service-plans'] as const,
  sharedCaps: ['admin', 'subscription-shared-caps'] as const,
};

/** Every plan in the catalogue: on sale, drafts and stopped ones. */
export const useAdminPlans = () =>
  useQuery({ queryKey: adminPlanKeys.all, queryFn: listAdminPlans });

/** Reloads the catalogue after a write, so versions and revisions stay current. */
export const useRefreshAdminPlans = () => {
  const client = useQueryClient();
  return useCallback(() => client.invalidateQueries({ queryKey: adminPlanKeys.all }), [client]);
};

/** Global operational caps shared across every owner subscription plan. */
export const useSharedCaps = () =>
  useQuery({ queryKey: adminPlanKeys.sharedCaps, queryFn: getSharedCaps });

export const useRefreshSharedCaps = () => {
  const client = useQueryClient();
  return useCallback(
    () => client.invalidateQueries({ queryKey: adminPlanKeys.sharedCaps }),
    [client],
  );
};
