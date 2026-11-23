import { runtimeConfig } from './runtime';

/**
 * Screens whose backend API is not available yet. Keep them `false` until the endpoint exists,
 * then enable here or per deployment in public/runtime-config.js — the UI shows
 * "Chưa khả dụng" instead of fake numbers while a flag is off.
 */
export interface FeatureFlags {
  /** Turn a support conversation into a ticket. */
  conversationToTicket: boolean;
}

const defaults: FeatureFlags = {
  conversationToTicket: false,
};

export const features: FeatureFlags = { ...defaults, ...runtimeConfig.features };
