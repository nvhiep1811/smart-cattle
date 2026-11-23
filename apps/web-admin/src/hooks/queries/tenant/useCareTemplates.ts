import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  applyCarePlan,
  checkCarePlanSupplies,
  editCarePlan,
  createCareTemplate,
  deleteCareTemplate,
  listCarePlans,
  listCareTemplates,
  patchCarePlan,
  removeCarePlan,
  replaceCareTemplate,
  type CarePhase,
  type CarePlanEdit,
  type CareScope,
  type CareTemplateInput,
} from '@/api/tenant/careTemplates';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCommandKey } from './useBarns';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const careTemplateKeys = {
  all: (farmId: string) => ['tenant', 'care-templates', farmId] as const,
  plans: (farmId: string) => ['tenant', 'care-plans', farmId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** Owner only: the stock check of a method for a lot from a start day, refreshed with the stock. */
export const useSupplyCheck = (
  lotId: string | undefined,
  templateId: string | undefined,
  start: string,
) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: ['tenant', 'inventory', farmId, 'check', lotId, templateId, start] as const,
    queryFn: () =>
      checkCarePlanSupplies(farmId, lotId!, { templateId: templateId!, startDate: start }),
    enabled: !!farmId && !!lotId && !!templateId && !!start,
  });
};

/** The farm's ways of raising (phương pháp chăm sóc) or, with CATTLE, its treatment protocols; last edited first. */
export const useCareTemplates = (scope: CareScope = 'LOT') => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: [...careTemplateKeys.all(farmId), scope] as const,
    queryFn: () => listCareTemplates(farmId, scope),
    enabled: !!farmId,
  });
};

/** Owner only: create (no id) or replace a template, then refresh the list. */
export const useSaveCareTemplate = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: CareTemplateInput }) =>
      id ? replaceCareTemplate(farmId, id, body) : createCareTemplate(farmId, body, keyFor(body)),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: careTemplateKeys.all(farmId) }),
  });
};

/** Owner only: delete a template; lots already applied keep their copy. */
export const useDeleteCareTemplate = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => deleteCareTemplate(farmId, id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: careTemplateKeys.all(farmId) }),
  });
};

/** Every lot's plan, by lot id. */
export const useCarePlans = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: careTemplateKeys.plans(farmId),
    queryFn: async () =>
      new Map((await listCarePlans(farmId)).map((p) => [p.productionBatchId, p])),
    enabled: !!farmId,
  });
};

/**
 * Owner only: apply, change or remove a lot's plan; the plans, the templates' lot counts and the stock (what the
 * plans need and what to buy) refresh.
 */
export const useCarePlanMutations = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  // A plan change also calls off and hands out its work again (the day's work and the people's load follow).
  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: careTemplateKeys.plans(farmId) }),
      queryClient.invalidateQueries({ queryKey: careTemplateKeys.all(farmId) }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'inventory', farmId] }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'plan-day', farmId] }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] }),
    ]);
  return {
    apply: useMutation({
      mutationFn: ({ lotId, ...body }: { lotId: string; templateId: string; startDate: string }) =>
        applyCarePlan(farmId, lotId, body),
      onSuccess: refresh,
    }),
    patch: useMutation({
      mutationFn: ({
        lotId,
        ...body
      }: {
        lotId: string;
        lengthDays: number;
        phases: CarePhase[];
      }) => patchCarePlan(farmId, lotId, body),
      onSuccess: refresh,
    }),
    remove: useMutation({
      mutationFn: (lotId: string) => removeCarePlan(farmId, lotId),
      onSuccess: refresh,
    }),
    /** One stretch of the lot's plan changed from today on (see editCarePlan). */
    edit: useMutation({
      mutationFn: ({ lotId, ...body }: CarePlanEdit & { lotId: string }) =>
        editCarePlan(farmId, lotId, body, keyFor({ lotId, ...body })),
      onSuccess: refresh,
    }),
  };
};
