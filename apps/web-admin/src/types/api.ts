// Core API contracts — docs/api/openapi-core-v1.yaml (ApiResponse, AuthResponse, User).

export interface ApiResponse<T> {
  success: boolean;
  code: string;
  message: string;
  data: T;
}

export type PlatformRole = 'SUPER_ADMIN';
export type FarmRole = 'FARM_OWNER' | 'FIELD_WORKER';

export interface FarmMembershipSummary {
  farmId: string;
  role: FarmRole;
  status: 'ACTIVE' | 'DISABLED';
  /** The farm's own state; PENDING_ACTIVATION until its first payment (sent by the server's membership summary). */
  farmStatus?: 'ACTIVE' | 'PENDING_ACTIVATION' | 'SUSPENDED' | 'CLOSED';
}

export interface ApiUser {
  id: string;
  username: string;
  email: string;
  displayName?: string;
  platformRole: PlatformRole | null;
  hasPasskey: boolean;
  /** Language picked in the apps; absent until the person picks one. */
  locale?: 'vi' | 'en';
  memberships?: FarmMembershipSummary[];
}

export interface AuthResponse {
  token: string | null;
  refreshToken: string | null;
  tokenType: string;
  user: ApiUser;
}
