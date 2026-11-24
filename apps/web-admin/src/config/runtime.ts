import type { FeatureFlags } from './features';

export interface RuntimeConfig {
  /** Absolute Core API base (e.g. https://api.example.com/api/v1). Empty means same-origin /api/v1. */
  apiBaseUrl?: string;
  tenantPortalUrl?: string;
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
