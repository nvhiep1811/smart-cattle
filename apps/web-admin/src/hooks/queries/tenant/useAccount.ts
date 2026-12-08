import { keepPreviousData, useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  cancelScheduledChange,
  getAccountOverview,
  listPayments,
  quoteSubscription,
  scheduleChange,
} from '@/api/tenant/account';

export const accountKeys = {
  all: ['tenant', 'account'] as const,
  overview: (farmId: string) => [...accountKeys.all, 'overview', farmId] as const,
  quote: (farmId: string, planId: string, cows: number) =>
    [...accountKeys.all, 'quote', farmId, planId, cows] as const,
};

/** The owner's plan, totals over every farm, and each farm's own use. */
export const useAccountOverview = (farmId: string | null) =>
  useQuery({
    queryKey: accountKeys.overview(farmId ?? ''),
    queryFn: () => getAccountOverview(farmId!),
    enabled: !!farmId,
    staleTime: 30_000,
  });

/** What a plan would cost for a herd size, and what is payable today. Reading it changes nothing. */
export const usePlanQuote = (farmId: string | null, planId: string | null, cows: number | null) =>
  useQuery({
    queryKey: accountKeys.quote(farmId ?? '', planId ?? '', cows ?? 0),
    queryFn: () => quoteSubscription(farmId!, { planId: planId!, cows: cows! }),
    enabled: !!farmId && !!planId && cows !== null && cows > 0,
    placeholderData: keepPreviousData,
    staleTime: 30_000,
    retry: false,
  });

/** One quote per plan for the same herd size, so a price list can show every plan side by side. */
export const usePlanQuotes = (farmId: string | null, planIds: string[], cows: number | null) =>
  useQueries({
    queries: planIds.map((planId) => ({
      queryKey: accountKeys.quote(farmId ?? '', planId, cows ?? 0),
      queryFn: () => quoteSubscription(farmId!, { planId, cows: cows! }),
      enabled: !!farmId && cows !== null && cows > 0,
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
  /** null while unknown (loading, or a plan the quote cannot read): the page then stays open and the server decides. */
  fcrReport: boolean | null;
  lotProfit: boolean | null;
}

/**
 * What the owner's current plan includes, from the quote of the plan they already have at the herd size they hold (the
 * overview carries no capability flags). Keep every reader on this hook so it can move to the overview later.
 */
export const useOwnerCapabilities = (farmId: string | null, enabled = true): OwnerCapabilities => {
  const overview = useAccountOverview(enabled ? farmId : null).data;
  const quote = usePlanQuote(
    enabled ? farmId : null,
    overview?.plan.id ?? null,
    overview?.plan.cows ?? null,
  ).data;
  return {
    fcrReport: quote ? quote.quote.fcrReport : null,
    lotProfit: quote ? quote.quote.lotProfit : null,
  };
};

/** Save (or replace) the cheaper plan chosen for the next renewal; every account view is refreshed after. */
export const useScheduleChange = (farmId: string | null) => {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: { planId: string; cows: number }) => scheduleChange(farmId!, body),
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
