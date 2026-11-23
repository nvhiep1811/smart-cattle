import type { components as Core } from '@/api/generated/core';
import type { components as Workers } from '@/api/generated/farm-workers';
import type { components as Finance } from '@/api/generated/finance';
import type { components as Summary } from '@/api/generated/financial-summary';
import type { components as Sales } from '@/api/generated/sale-transactions';
import { apiRequest, type PageResponse } from '@/api/http';
import { allPages } from '@/api/tenant/herd';
import type { WorkTask } from '@/api/tenant/workTasks';

// Contracts: openapi-financial-summary-v1 (GET /reports/summary), openapi-finance-v1 (GET /expense-records),
// openapi-sale-transactions-v1 (GET /sale-transactions, /{id}), openapi-core-v1 (GET /diagnoses, /work-tasks),
// openapi-farm-workers-v1 (GET /farms/{farmId}/work-schedule). Owner only, except the work list and schedule.
export type FinancialSummary = Summary['schemas']['Summary'];
export type Expense = Finance['schemas']['Expense'];
export type Sale = Sales['schemas']['Sale'];
export type SaleLine = Sales['schemas']['Line'];
export type Diagnosis = Core['schemas']['DiagnosisRecord'];
export type WorkSchedule = Workers['schemas']['WorkSchedule'];

/** Revenue, expenses and their difference over [from, to) (dates); not profit. */
export const getFinancialSummary = (farmId: string, from: string, to: string) =>
  apiRequest<FinancialSummary>('/reports/summary', { farmId, query: { from, to } });

/** Every expense record, voided ones too (the caller keeps ACTIVE). */
export const listExpenses = (farmId: string) => allPages<Expense>('/expense-records', farmId);

/** Every confirmed sale; the list leaves out the lines. */
export const listSales = (farmId: string) => allPages<Sale>('/sale-transactions', farmId);

/** One sale with its lines (which cows, at what price). */
export const getSale = (farmId: string, id: string) =>
  apiRequest<Sale>(`/sale-transactions/${id}`, { farmId });

/** Every saved skin scan of the farm, newest first. */
export const listDiagnoses = (farmId: string) => allPages<Diagnosis>('/diagnoses', farmId);

/** Every task scheduled in [from, to) (farm-local date-times), cancelled ones included. */
export const listWorkBetween = async (farmId: string, from: string, to: string) => {
  const all: WorkTask[] = [];
  for (let page = 0; page < 20; page++) {
    const res = await apiRequest<PageResponse<WorkTask>>('/work-tasks', {
      farmId,
      // The server caps a page at 50 rows.
      query: { from, to, page, size: 50 },
    });
    all.push(...res.items);
    if (res.items.length < 50) break;
  }
  return all;
};

/** The farm's working hours and breaks. */
export const getWorkSchedule = (farmId: string) =>
  apiRequest<WorkSchedule>(`/farms/${farmId}/work-schedule`, { farmId });
