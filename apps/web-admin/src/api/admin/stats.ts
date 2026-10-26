import { apiRequest, type PageResponse } from '@/api/http';

/*
 * Admin dashboard statistics.
 *
 * These endpoints do NOT exist in Core API yet — they are the contract proposed to the backend
 * teammate. Until `features.adminRevenueStats` / `features.adminRegionStats` are enabled the
 * hooks in hooks/queries/admin/useDashboard.ts serve labelled sample data instead of calling them.
 *
 *   GET /admin/stats/revenue?from=YYYY-MM-DD&to=YYYY-MM-DD      → RevenueStats
 *   GET /admin/stats/regions?scope=world|vn&from=…&to=…        → RegionStats
 *   GET /admin/payments?page=0&size=5                           → PageResponse<PaymentRow>
 *
 * Money is integer VND, dates are ISO LocalDate, instants are UTC ISO strings.
 */

export interface MonthlyRevenue {
  /** First day of the month, YYYY-MM-01 */
  month: string;
  amount: number;
}

export interface PlanRevenue {
  planCode: string;
  planName: string;
  amount: number;
}

export interface RevenueStats {
  currency: 'VND';
  currentMonth: { month: string; amount: number };
  previousMonth: { month: string; amount: number };
  /** Monthly recurring revenue from subscriptions active today. */
  mrr: number;
  activeSubscriptions: number;
  payingFarms: number;
  totalFarms: number;
  /** Paid orders whose PayOS result still needs reconciliation. */
  pendingReconciliation: number;
  byMonth: MonthlyRevenue[];
  byPlan: PlanRevenue[];
}

export type RegionScope = 'world' | 'vn';

export interface RegionStat {
  /** ISO 3166-1 alpha-2 for countries, province code for Vietnam */
  code: string;
  name: string;
  farms: number;
  revenue: number;
}

export interface RegionStats {
  scope: RegionScope;
  items: RegionStat[];
  totalCustomers: number;
  newCustomers: number;
  domestic: number;
  international: number;
  byPlan: { planName: string; farms: number }[];
}

export type PaymentStatus = 'APPLIED' | 'PENDING' | 'RECONCILIATION_REQUIRED';

export interface PaymentRow {
  orderCode: string;
  farmName: string;
  planName: string;
  amount: number;
  status: PaymentStatus;
  createdAt: string;
}

export const getRevenueStats = (from: string, to: string) =>
  apiRequest<RevenueStats>('/admin/stats/revenue', { query: { from, to } });

export const getRegionStats = (scope: RegionScope, from: string, to: string) =>
  apiRequest<RegionStats>('/admin/stats/regions', { query: { scope, from, to } });

export const listRecentPayments = (size = 5) =>
  apiRequest<PageResponse<PaymentRow>>('/admin/payments', { query: { page: 0, size } });
