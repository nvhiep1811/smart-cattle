import type { components } from '@/api/generated/platform-activity';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-platform-activity-v1.yaml (SUPER_ADMIN only). Account activity per day and channel,
// platform use, one farm's use, the farm network read in layers (summary → provinces → farm / person, or cards) and
// replayed "as of" a past business day, and the account/farm event log. Metadata only.
export type AccountActivityDay = components['schemas']['AccountActivityDay'];
export type ActivityStats = components['schemas']['ActivityStats'];
export type FarmUsage = components['schemas']['FarmUsage'];
export type NetworkSummary = components['schemas']['NetworkSummary'];
export type FarmLine = components['schemas']['FarmLine'];
export type ProvinceFarms = components['schemas']['ProvinceFarms'];
export type NetworkFarm = components['schemas']['NetworkFarm'];
export type NetworkMember = components['schemas']['NetworkMember'];
export type NetworkPerson = components['schemas']['NetworkPerson'];
export type UnattachedAccount = components['schemas']['UnattachedAccount'];
export type DirectoryEvent = components['schemas']['DirectoryEvent'];
export type EventGroup = 'ACCOUNTS' | 'FARMS' | 'PAYMENTS';

export const getAccountActivity = (id: string, days = 140) =>
  apiRequest<AccountActivityDay[]>(`/admin/users/${id}/activity`, { query: { days } });

/** [from, to) as ISO business dates, at most 92 days. */
export const getPlatformActivity = (from: string, to: string) =>
  apiRequest<ActivityStats>('/admin/stats/activity', { query: { from, to } });

export const getFarmUsage = (id: string) => apiRequest<FarmUsage>(`/admin/farms/${id}/usage`);

/** `asOf`: a business date (at most today); the network at the end of that day. Omitted = now. */
export const getNetworkSummary = (asOf?: string) =>
  apiRequest<NetworkSummary>('/admin/network/summary', { query: { asOf } });

/** Farms of up to 12 provinces, with their members. */
export const getProvinceFarms = (provinces: string[], asOf?: string) =>
  apiRequest<ProvinceFarms>('/admin/network/farms', {
    query: { provinces: provinces.join(','), asOf },
  });

export const getNetworkFarm = (id: string, asOf?: string) =>
  apiRequest<NetworkFarm>(`/admin/network/farms/${id}`, { query: { asOf } });

export const getNetworkPerson = (id: string, asOf?: string) =>
  apiRequest<NetworkPerson>(`/admin/network/people/${id}`, { query: { asOf } });

export const listFarmCards = (query: string, page = 0, size = 24) =>
  apiRequest<PageResponse<NetworkFarm>>('/admin/network/cards', {
    query: { query: query || undefined, page, size },
  });

export const listDirectoryEvents = (params: {
  userId?: string;
  farmId?: string;
  group?: EventGroup;
  page?: number;
  size?: number;
}) =>
  apiRequest<PageResponse<DirectoryEvent>>('/admin/directory/events', {
    query: {
      userId: params.userId,
      farmId: params.farmId,
      group: params.group,
      page: params.page ?? 0,
      size: params.size ?? 30,
    },
  });
