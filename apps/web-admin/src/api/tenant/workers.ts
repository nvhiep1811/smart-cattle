import type { components as Invitations } from '@/api/generated/account-farm-onboarding';
import type { components as WorkerSchemas, operations } from '@/api/generated/farm-workers';
import type { components as EntitlementSchemas } from '@/api/generated/subscription-entitlements';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-farm-workers-v1.yaml (owner only, X-Farm-Id must equal {farmId}). A field worker
// signs in with their phone number; email is optional. They activate with a 24-hour code / QR the owner hands
// over, or a 24-hour email link, and set their own password.
type Schemas = WorkerSchemas['schemas'];
export type Worker = Schemas['Worker'];
export type WorkerState = Schemas['WorkerState'];
export type EmploymentType = Schemas['EmploymentType'];
export type Gender = Schemas['Gender'];
export type LeaveReason = Schemas['LeaveReason'];
export type Activation = Schemas['Activation'];
export type ActivationCode = Schemas['ActivationCode'];
export type PasswordResetCode = Schemas['PasswordResetCode'];
export type WorkerSummary = Schemas['WorkerSummary'];
export type WorkerDevice = Schemas['WorkerDevice'];
export type WorkerSyncEventKind = Schemas['WorkerSyncEventKind'];
export type WorkerSyncEvent = Schemas['WorkerSyncEvent'];
export type WorkerSyncHistory = Schemas['WorkerSyncHistory'];
export type WorkerProfileInput = Schemas['WorkerProfileInput'];
/** PATCH …/profile: the farm alias and version always, and the whole profile when it is replaced. */
export type WorkerProfileRequest = Schemas['WorkerProfileRequest'];
export type NewWorker = NonNullable<
  operations['createFarmWorker']['requestBody']
>['content']['application/json'];
export type OffboardInput = NonNullable<
  operations['offboardFarmWorker']['requestBody']
>['content']['application/json'];
export type Entitlements = EntitlementSchemas['schemas']['EntitlementView'];

const base = (farmId: string) => `/farms/${farmId}/workers`;

/** The farm's field workers, newest first as the server returns them (at most 50 per page). */
export const listWorkers = (farmId: string, page = 0, size = 50) =>
  apiRequest<PageResponse<Worker>>(base(farmId), { farmId, query: { page, size } });

export const getWorker = (farmId: string, id: string) =>
  apiRequest<Worker>(`${base(farmId)}/${id}`, { farmId });

/** Last 7 days of work, open tasks and phones of one worker. */
export const getWorkerSummary = (farmId: string, id: string) =>
  apiRequest<WorkerSummary>(`${base(farmId)}/${id}/summary`, { farmId });

/** Bound field devices and recent sync activity events (last 30 days). */
export const getWorkerSyncHistory = (farmId: string, id: string, limit = 30) =>
  apiRequest<WorkerSyncHistory>(`${base(farmId)}/${id}/sync-history`, {
    farmId,
    query: { limit },
  });

/** Creates a disabled account; with CODE activation the response carries the code once. */
export const createWorker = (farmId: string, body: NewWorker) =>
  apiRequest<Worker>(base(farmId), { method: 'POST', farmId, body });

/** Replaces the whole profile and the assigned barns. */
export const updateWorkerProfile = (farmId: string, id: string, body: WorkerProfileRequest) =>
  apiRequest<Worker>(`${base(farmId)}/${id}/profile`, { method: 'PATCH', farmId, body });

/** New 24-hour code / QR; any older link or code stops working (5 per 15 minutes). */
export const issueActivationCode = (farmId: string, id: string) =>
  apiRequest<ActivationCode>(`${base(farmId)}/${id}/activation-code`, { method: 'POST', farmId });

/**
 * A one-time code (24 hours) for an activated worker who forgot their password; they enter it in the field app.
 * A new code voids the previous one. 409 when the account is shared with another farm (they reset by email).
 */
export const issuePasswordResetCode = (farmId: string, id: string) =>
  apiRequest<PasswordResetCode>(`${base(farmId)}/${id}/password-reset-code`, {
    method: 'POST',
    farmId,
  });

/** Replaces the pending invitation with a new 24-hour email link (3 per 15 minutes). */
export const resendInvitation = (farmId: string, id: string) =>
  apiRequest<null>(`${base(farmId)}/${id}/invitation`, { method: 'POST', farmId });

/** Ends every session and unbinds every phone; the worker signs in again with their password. */
export const signOutWorker = (farmId: string, id: string) =>
  apiRequest<null>(`${base(farmId)}/${id}/sign-out`, { method: 'POST', farmId });

export const offboardWorker = (farmId: string, id: string, body: OffboardInput) =>
  apiRequest<Worker>(`${base(farmId)}/${id}/offboard`, { method: 'POST', farmId, body });

export type EmploymentInvitation = Invitations['schemas']['MembershipInvitationIssued'];

export const createRehireInvitation = (
  worker: Worker,
  startDate: string,
  reason: string,
  idempotencyKey: string,
) =>
  apiRequest<EmploymentInvitation>(`/farms/${worker.farmId}/worker-invitations`, {
    method: 'POST',
    farmId: worker.farmId,
    idempotencyKey,
    body: {
      channel: 'CODE',
      intent: 'REHIRE',
      username: worker.username,
      membershipId: worker.id,
      expectedVersion: worker.version,
      startDate,
      reason: reason.trim(),
      employmentType: worker.employmentType ?? 'PERMANENT',
      farmDisplayName: worker.farmDisplayName || undefined,
    } satisfies Invitations['schemas']['MembershipInvitationIssue'],
  });

export const revokeWorkerInvitation = (farmId: string, id: string) =>
  apiRequest<null>(`/farms/${farmId}/worker-invitations/${id}`, { method: 'DELETE', farmId });

/** Suspends or restores the worker's access to this farm; expectedVersion guards concurrent edits (409). */
export const setWorkerActive = (
  farmId: string,
  id: string,
  active: boolean,
  expectedVersion: number,
) =>
  apiRequest<Worker>(`${base(farmId)}/${id}/status`, {
    method: 'PATCH',
    farmId,
    body: { active, expectedVersion },
  });

/** Plan rights and usage; workerSeats counts active workers plus unexpired pending invitations. */
export const getEntitlements = (farmId: string) =>
  apiRequest<Entitlements>(`/farms/${farmId}/subscription/entitlements`, { farmId });
