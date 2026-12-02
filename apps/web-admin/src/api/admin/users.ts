import type { components, operations } from '@/api/generated/platform-accounts';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-platform-accounts-v1.yaml (SUPER_ADMIN only). Account metadata and the farms an account
// belongs to; no credentials and no farm business data.
export type PlatformAccount = components['schemas']['Account'];
export type AccountFarm = components['schemas']['AccountFarm'];
export type AccountStatusChange = NonNullable<
  operations['changePlatformAccountStatus']['requestBody']
>['content']['application/json'];

export const listAccounts = (
  params: {
    query?: string;
    enabled?: boolean;
    idleDays?: number;
    page?: number;
    size?: number;
  } = {},
) =>
  apiRequest<PageResponse<PlatformAccount>>('/admin/users', {
    query: {
      query: params.query || undefined,
      enabled: params.enabled,
      idleDays: params.idleDays,
      page: params.page ?? 0,
      size: params.size ?? 50,
    },
  });

export const getAccount = (id: string) => apiRequest<PlatformAccount>(`/admin/users/${id}`);

export const listAccountFarms = (id: string) =>
  apiRequest<AccountFarm[]>(`/admin/users/${id}/farms`);

/** Lock or unlock; signs the account out everywhere. Needs the version last read. */
export const changeAccountStatus = (id: string, body: AccountStatusChange) =>
  apiRequest<PlatformAccount>(`/admin/users/${id}/status`, { method: 'PATCH', body });
