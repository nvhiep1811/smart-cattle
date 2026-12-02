import { keepPreviousData, useQueries, useQuery } from '@tanstack/react-query';
import {
  getAccountActivity,
  getFarmUsage,
  getNetworkFarm,
  getNetworkPerson,
  getNetworkSummary,
  getPlatformActivity,
  getProvinceFarms,
  listDirectoryEvents,
  listFarmCards,
  type EventGroup,
} from '@/api/admin/activity';

const activityKeys = {
  all: ['admin', 'activity'] as const,
  account: (id: string) => [...activityKeys.all, 'account', id] as const,
  platform: (from: string, to: string) => [...activityKeys.all, 'platform', from, to] as const,
  farm: (id: string) => [...activityKeys.all, 'farm', id] as const,
  summary: (asOf: string) => [...activityKeys.all, 'summary', asOf] as const,
  provinces: (codes: string, asOf: string) =>
    [...activityKeys.all, 'provinces', codes, asOf] as const,
  networkFarm: (id: string, asOf: string) =>
    [...activityKeys.all, 'networkFarm', id, asOf] as const,
  person: (id: string, asOf: string) => [...activityKeys.all, 'person', id, asOf] as const,
  cards: (query: string, page: number) => [...activityKeys.all, 'cards', query, page] as const,
  events: (userId: string, farmId: string, group: string, page: number, size: number) =>
    [...activityKeys.all, 'events', userId, farmId, group, page, size] as const,
};

/** A past state never changes; the present is kept a minute. */
const staleFor = (asOf?: string) => (asOf ? Infinity : 60_000);

/** The 20 weeks of an account's active days (140 days, today included). */
export const useAccountActivity = (id: string | undefined) =>
  useQuery({
    queryKey: activityKeys.account(id ?? ''),
    queryFn: () => getAccountActivity(id!, 140),
    enabled: !!id,
  });

export const usePlatformActivity = (from: string, to: string) =>
  useQuery({
    queryKey: activityKeys.platform(from, to),
    queryFn: () => getPlatformActivity(from, to),
    placeholderData: keepPreviousData,
  });

export const useFarmUsage = (id: string | undefined) =>
  useQuery({
    queryKey: activityKeys.farm(id ?? ''),
    queryFn: () => getFarmUsage(id!),
    enabled: !!id,
  });

/** The network in numbers; the replay keeps showing the previous month while the next loads. */
export const useNetworkSummary = (asOf?: string) =>
  useQuery({
    queryKey: activityKeys.summary(asOf ?? ''),
    queryFn: () => getNetworkSummary(asOf),
    staleTime: staleFor(asOf),
    placeholderData: keepPreviousData,
  });

/** Farms of the given provinces, 12 provinces per request, merged; empty while none are asked for. */
export const useProvinceFarms = (codes: string[], asOf?: string) => {
  const chunks: string[][] = [];
  const sorted = [...codes].sort();
  for (let i = 0; i < sorted.length; i += 12) chunks.push(sorted.slice(i, i + 12));
  return useQueries({
    queries: chunks.map((chunk) => ({
      queryKey: activityKeys.provinces(chunk.join(','), asOf ?? ''),
      queryFn: () => getProvinceFarms(chunk, asOf),
      staleTime: staleFor(asOf),
      placeholderData: keepPreviousData,
    })),
    combine: (results) => ({
      farms: results.flatMap((r) => r.data?.farms ?? []),
      truncated: results.some((r) => r.data?.truncated),
      isLoading: results.some((r) => r.isLoading),
    }),
  });
};

export const useNetworkFarm = (id: string | undefined, asOf?: string) =>
  useQuery({
    queryKey: activityKeys.networkFarm(id ?? '', asOf ?? ''),
    queryFn: () => getNetworkFarm(id!, asOf),
    enabled: !!id,
    staleTime: staleFor(asOf),
  });

export const useNetworkPerson = (id: string | undefined, asOf?: string) =>
  useQuery({
    queryKey: activityKeys.person(id ?? '', asOf ?? ''),
    queryFn: () => getNetworkPerson(id!, asOf),
    enabled: !!id,
    staleTime: staleFor(asOf),
    placeholderData: keepPreviousData,
  });

export const useFarmCards = (query: string, page: number) =>
  useQuery({
    queryKey: activityKeys.cards(query, page),
    queryFn: () => listFarmCards(query, page, 24),
    placeholderData: keepPreviousData,
  });

export const useDirectoryEvents = (params: {
  userId?: string;
  farmId?: string;
  group?: EventGroup;
  page?: number;
  size?: number;
}) =>
  useQuery({
    queryKey: activityKeys.events(
      params.userId ?? '',
      params.farmId ?? '',
      params.group ?? '',
      params.page ?? 0,
      params.size ?? 30,
    ),
    queryFn: () => listDirectoryEvents(params),
    placeholderData: keepPreviousData,
  });

export { activityKeys };
