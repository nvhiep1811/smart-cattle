import type { FeatureFlags } from './features';

export interface RuntimeConfig {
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
