import type { FeatureFlags } from './features';

export type AuthTransport = 'bearer' | 'cookie';

export interface RuntimeConfig {
  /** Absolute Core API base (e.g. https://api.example.com/api/v1). Empty means same-origin /api/v1. */
  apiBaseUrl?: string;
  tenantPortalUrl?: string;
  /** Public landing website origin (e.g. https://smartcattle.id.vn). Empty means derived from host or same-origin. */
  websiteUrl?: string;
  /** Session transport mode: 'cookie' (default, HttpOnly SameSite=Strict same-origin cookies) or 'bearer'. */
  authTransport?: AuthTransport;
  supportEmail?: string;
  features?: Partial<FeatureFlags>;
}

declare global {
  interface Window {
    __SMARTCATTLE_CONFIG__?: RuntimeConfig;
  }
}

/** Values from public/runtime-config.js, editable on the server without rebuilding the bundle. */
export const runtimeConfig: RuntimeConfig = window.__SMARTCATTLE_CONFIG__ ?? {};

/** Core API base: gateway-rendered runtime value, then the build-time value, then same-origin. */
export const API_BASE_URL: string =
  runtimeConfig.apiBaseUrl || import.meta.env.VITE_API_URL || '/api/v1';

const rawAuthTransport = runtimeConfig.authTransport || import.meta.env.VITE_AUTH_TRANSPORT;

/** Active web auth transport; defaults to 'cookie', set 'bearer' at deploy time to roll back. */
export const AUTH_TRANSPORT: AuthTransport = rawAuthTransport === 'bearer' ? 'bearer' : 'cookie';

export const isCookieTransport = (): boolean => AUTH_TRANSPORT === 'cookie';
