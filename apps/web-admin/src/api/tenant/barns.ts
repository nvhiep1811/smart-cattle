import type { components } from '@/api/generated/core';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (GET /barns/overview). Scoped by X-Farm-Id; owners and workers read it.
export type BarnOverview = components['schemas']['BarnOverview'];
export type BarnOverviewFarm = components['schemas']['BarnOverviewFarm'];
export type BarnSummary = components['schemas']['BarnSummary'];
export type BarnAttention = BarnSummary['attention'][number];

/** Health counts cover the last `days` days including today (server default 14). */
export const getBarnOverview = (farmId: string, days?: number) =>
  apiRequest<BarnOverview>('/barns/overview', { farmId, query: { days } });

export type Barn = components['schemas']['Barn'];
export type BarnLayout = components['schemas']['BarnLayout'];
export type BarnLayoutType = BarnLayout['layoutType'];
export type BarnPurpose = NonNullable<BarnLayout['purpose']>;
export type AreaNorm = components['schemas']['AreaNorm'];
export type BarnInput = components['schemas']['UpdateBarnRequest'];

/** Suggested floor area per head by barn purpose. */
export const listAreaNorms = (farmId: string) =>
  apiRequest<AreaNorm[]>('/barns/area-norms', { farmId });

/** Owner only. GROUP needs capacity; TIE_STALL and PEN derive it from rows × slots. */
export const createBarn = (farmId: string, body: BarnInput & { name: string }) =>
  apiRequest<Barn>('/barns', { method: 'POST', farmId, body });

/** Owner only. layout replaces the whole setup when sent. */
export const updateBarn = (farmId: string, id: string, body: BarnInput) =>
  apiRequest<Barn>(`/barns/${id}`, { method: 'PATCH', farmId, body });

/**
 * Owner only. Removes a barn created by mistake; 409 when anything ever referenced it (cattle, moves,
 * schedules, logs, expenses, field requests, worker assignments), which is then paused (INACTIVE) instead.
 */
export const deleteBarn = (farmId: string, id: string) =>
  apiRequest<Barn>(`/barns/${id}`, { method: 'DELETE', farmId });

// Slots (docs/api/barn-overview.md): tie-stall and pen barns number their places row by row from 1,
// so slot n sits in row floor((n - 1) / slotsPerRow). Group housing has none.
export type BarnSlots = components['schemas']['BarnSlots'];
export type SlotCattle = components['schemas']['SlotCattle'];
export type MovementInput = components['schemas']['CreateMovementRequest'];
export type Movement = components['schemas']['MovementRecord'];
export type SlotAssignment = components['schemas']['SlotAssignment'];

/** The barn and where each of its active cattle stands; owners and workers. */
export const getBarnSlots = (farmId: string, barnId: string) =>
  apiRequest<BarnSlots>(`/barns/${barnId}/slots`, { farmId });

/** Owner only. Omitting slotNo takes the lowest free slot of a tie-stall or pen barn. */
export const moveCattle = (
  farmId: string,
  cattleId: string,
  body: MovementInput,
  idempotencyKey: string,
) =>
  apiRequest<Movement>(`/cattle/${cattleId}/movements`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

export type GroupMoveInput = components['schemas']['CreateCattleGroupMovementRequest'];

/**
 * Owner only (#22): the owner moved several cows of one lot himself. All or nothing: same lot, a barn of that lot or an
 * empty one (it joins the lot), room for all; an emptied barn leaves the lot.
 */
export const moveCattleGroup = (farmId: string, body: GroupMoveInput, idempotencyKey: string) =>
  apiRequest<Movement[]>(`/cattle/movements`, { method: 'POST', farmId, body, idempotencyKey });

/** Owner only. Another free slot of the animal's own barn. */
export const changeCattleSlot = (
  farmId: string,
  cattleId: string,
  slotNo: number,
  idempotencyKey: string,
) =>
  apiRequest<SlotAssignment>(`/cattle/${cattleId}/slot`, {
    method: 'PUT',
    farmId,
    body: { slotNo },
    idempotencyKey,
  });
