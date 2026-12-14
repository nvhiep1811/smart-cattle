import {
  keepPreviousData,
  useMutation,
  useQueries,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query';
import {
  cancelScheduledChange,
  getAccountCapabilities,
  getAccountOverview,
  listPayments,
  quoteSubscription,
  scheduleChange,
  type QuoteOrScheduleBody,
} from '@/api/tenant/account';

export const accountKeys = {
  all: ['tenant', 'account'] as const,
  overview: (farmId: string) => [...accountKeys.all, 'overview', farmId] as const,
  capabilities: (farmId: string) => [...accountKeys.all, 'capabilities', farmId] as const,
  quote: (
    farmId: string,
    planId: string,
    cows: number | null,
    billingPeriodMonths: number | null = null,
  ) => [...accountKeys.all, 'quote', farmId, planId, cows ?? 0, billingPeriodMonths ?? 0] as const,
};

/** The owner's plan, totals over every farm, and each farm's own use. */
export const useAccountOverview = (farmId: string | null) =>
  useQuery({
    queryKey: accountKeys.overview(farmId ?? ''),
    queryFn: () => getAccountOverview(farmId!),
    enabled: !!farmId,
    staleTime: 30_000,
  });

/** What a plan would cost for a herd size or fixed billing period, and what is payable today. Reading it changes nothing. */
export const usePlanQuote = (
  farmId: string | null,
  planId: string | null,
  cows: number | null,
  billingPeriodMonths: 1 | 12 | null = null,
) =>
  useQuery({
    queryKey: accountKeys.quote(farmId ?? '', planId ?? '', cows, billingPeriodMonths),
    queryFn: () =>
      quoteSubscription(
        farmId!,
        billingPeriodMonths != null
          ? { planId: planId!, billingPeriodMonths }
          : { planId: planId!, cows: cows! },
      ),
    enabled: !!farmId && !!planId && (billingPeriodMonths != null || (cows !== null && cows > 0)),
    placeholderData: keepPreviousData,
    staleTime: 30_000,
    retry: false,
  });

/** Each offer keeps its own pricing model while the catalogue is being migrated. */
export const usePlanQuotes = (farmId: string | null, selections: QuoteOrScheduleBody[]) =>
  useQueries({
    queries: selections.map((selection) => ({
      queryKey: accountKeys.quote(
        farmId ?? '',
        selection.planId,
        selection.cows ?? null,
        selection.billingPeriodMonths,
      ),
      queryFn: () => quoteSubscription(farmId!, selection),
      enabled: !!farmId && (selection.billingPeriodMonths != null || (selection.cows ?? 0) > 0),
      staleTime: 30_000,
      retry: false,
    })),
  });

export const usePayments = (farmId: string | null) =>
  useQuery({
    queryKey: [...accountKeys.all, 'payments', farmId ?? ''] as const,
    queryFn: () => listPayments(farmId!),
    enabled: !!farmId,
    staleTime: 30_000,
  });

export interface OwnerCapabilities {
  /** null while unknown (loading): the page then stays open and the server decides. */
  fcrReport: boolean | null;
  lotProfit: boolean | null;
  supportPriority?: boolean | null;
}

/** Server-resolved reporting and priority capabilities from GET /account/capabilities (works for both v3 and v4 plans). */
export const useOwnerCapabilities = (farmId: string | null, enabled = true): OwnerCapabilities => {
  const { data } = useQuery({
    queryKey: accountKeys.capabilities(farmId ?? ''),
    queryFn: () => getAccountCapabilities(farmId!),
    enabled: enabled && !!farmId,
    staleTime: 30_000,
  });
  return {
    fcrReport: data ? data.fcrReport : null,
    lotProfit: data ? data.lotProfit : null,
    supportPriority: data ? (data.supportPriority ?? false) : null,
  };
};

/** Save (or replace) the cheaper plan chosen for the next renewal; every account view is refreshed after. */
export const useScheduleChange = (farmId: string | null) => {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: QuoteOrScheduleBody) => scheduleChange(farmId!, body),
    onSuccess: () => client.invalidateQueries({ queryKey: accountKeys.all }),
  });
};

/** Drop the plan chosen for the next renewal, so the account renews (or upgrades) as it is. */
export const useCancelScheduledChange = (farmId: string | null) => {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => cancelScheduledChange(farmId!),
    onSuccess: () => client.invalidateQueries({ queryKey: accountKeys.all }),
  });
};
