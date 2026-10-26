import { runtimeConfig } from './runtime';

/**
 * Screens whose backend API is not available yet. Keep them `false` until the endpoint exists,
 * then enable here or per deployment in public/runtime-config.js — the UI shows
 * "Chưa khả dụng" instead of fake numbers while a flag is off.
 */
export interface FeatureFlags {
  /** Revenue, MRR, revenue by plan, recent payments for the admin dashboard. */
  adminRevenueStats: boolean;
  /** Customers by country / province with the region map. */
  adminRegionStats: boolean;
  /** Platform-wide user accounts list, lock/unlock. */
  adminUserAccounts: boolean;
  /** Turn a support conversation into a ticket. */
  conversationToTicket: boolean;
}

const defaults: FeatureFlags = {
  adminRevenueStats: false,
  adminRegionStats: false,
  adminUserAccounts: false,
  conversationToTicket: false,
};

export const features: FeatureFlags = { ...defaults, ...runtimeConfig.features };
