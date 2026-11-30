import { readPhoto } from '../imageLine';
import type { components } from '@/api/generated/task-acceptance';
import { fetchWithAuth } from '@/api/apiClient';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-task-acceptance-v1.yaml. Nhập bò given as one work task, one line per cow: a free ear tag of
// the stock, or the tag the cow arrives with (its number known now, or read off it on arrival); the people doing it record
// each cow and scan its skin; the cows join the herd when the owner accepts it.
export type IntakeOrder = components['schemas']['IntakeOrder'];
export type IntakeLine = components['schemas']['IntakeLine'];
export type IntakeScan = components['schemas']['IntakeScan'];
export type CattleIntake = components['schemas']['CattleIntake'];

export interface NewIntake {
  breed: string;
  careTemplateId?: string | null;
  ageMonths: number;
  /** Free tags of the stock, held for the intake. */
  earTagCodes: string[];
  /** Tags cows arrive with whose numbers are known; new to the farm. */
  ownTagCodes?: string[];
  /** Cows arriving with tags read off them on arrival. */
  ownTagsUnknown?: number;
  barnId: string;
  /** More empty barns when barnId cannot hold them all: filled after it, in order; one lot. */
  moreBarnIds?: string[];
  source?: string | null;
  /** What one cow costs (0 for cows given free): each cow's purchase price, counted in the lot's profit. */
  pricePerHead: number;
  scheduledAt: string;
  busyUntil: string;
  dueAt?: string | null;
  assignedMembershipId: string;
  helperMembershipIds?: string[];
  note?: string | null;
}

/** Owner only: the intake task with its lines; its tags of the stock are held for it. */
export const giveIntake = (farmId: string, body: NewIntake, idempotencyKey: string) =>
  apiRequest<IntakeOrder>('/intake-orders', { method: 'POST', farmId, body, idempotencyKey });

/** The intake of a task (the owner, or the people doing it). */
export const getTaskIntake = (farmId: string, taskId: string) =>
  apiRequest<IntakeOrder>(`/work-tasks/${taskId}/intake`, { farmId });

/** How a cow came into the herd by an intake; 404 when it did not. */
export const getCattleIntake = (farmId: string, cattleId: string) =>
  apiRequest<CattleIntake>(`/cattle/${cattleId}/intake-record`, { farmId });

/** An intake scan's photo as an object URL; the caller revokes it. */
export const fetchIntakeScanImage = (farmId: string, scanId: string, edge?: 160 | 480) =>
  readPhoto(() =>
    fetchWithAuth(`/intake-scans/${scanId}/image${edge ? `?w=${edge}` : ''}`, {
      headers: { 'X-Farm-Id': farmId },
    }),
  );
