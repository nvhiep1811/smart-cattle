import { Platform } from 'react-native';
import { File } from 'expo-file-system';
import { api } from './client';

// "Cập nhật thông số": a worker's own readings of one cow, sent to the owner and kept out of the cow's record until
// accepted. Contract: docs/api/openapi-task-acceptance-v1.yaml (/work-tasks/readings).

export interface ReadingsBody {
  cattleId: string;
  temperature: number | null;
  weightKg: number | null;
  /** Khoẻ: true, never with signs; null otherwise (the server tells "not healthy" from the signs). */
  healthy: true | null;
  signs: string[];
  otherSigns: string[];
  note: string | null;
  /** The cow's two AI close-ups, each pinned on the photo of its side (a triage reads the scans, pins or not). */
  closeUps: { previewId: string; side?: string; pinX?: number; pinY?: number }[];
  /** The caller's photos of the cow's four sides, sent before (uploadSidePhoto). */
  sidePhotoIds: string[];
  /** The returned readings work these are sent again for, or the re-check given. */
  taskId: string | null;
  /** Work given for some cows or a lot (Cập nhật thông số, Kiểm tra đàn) these readings are this cow's of. */
  forTaskId?: string | null;
  /** Urgent readings only: sent at once (the cow is separated now) or held with a reason. */
  choice?: 'SEND' | 'HOLD' | null;
  reason?: string | null;
  /** 1 when the photo of where the cow was separated still comes: the work waits for it, then is handed in. */
  photos?: number;
  /** Sent at once (SEND) only: where the cow was taken first, into a barn or kept apart in place. */
  separation?: { mode: 'MOVED' | 'IN_PLACE'; toBarnId?: string | null } | null;
}

/** One thing the server saw: FEVER, WARM, AI, SIGN, OTHER_SIGN, WEIGHT_DROP; strong alone makes it urgent. */
export type Signal = { key: string; strength: 'STRONG' | 'WEAK'; value: string };

export type Triage = { urgency: 'NORMAL' | 'URGENT'; signals: Signal[] };

/** The scan sent with readings: PENDING with the owner, ACCEPTED in the record, REJECTED sent back. */
export type SkinScan = {
  id: string;
  cattleId: string;
  cattleCode: string;
  label: 'LSD' | 'HEALTHY';
  diseaseName: string;
  confidence: number;
  analyzedAt: string;
  state: 'PENDING' | 'ACCEPTED' | 'REJECTED';
};

export type Readings = {
  cattleId: string;
  cattleCode: string;
  temperature: number | null;
  weightKg: number | null;
  lastWeightKg: number | null;
  /** true Khoẻ, false showing signs, null not assessed. */
  healthy: boolean | null;
  signs: string[];
  signLabels: string[];
  otherSigns: string[];
  note: string | null;
  measuredAt: string | null;
  state: 'PENDING' | 'ACCEPTED' | 'REJECTED';
  scan: SkinScan | null;
  urgency: 'NORMAL' | 'URGENT';
  signals: Signal[];
  choice: 'SEND' | 'HOLD' | null;
  reason: string | null;
  scans: SkinScan[];
  /** A re-check: the work it settles; once accepted, what it found. */
  recheckOf: string | null;
  recheckTaskId: string | null;
  recheckOutcome: 'SICK' | 'HEALTHY' | null;
  /** Urgent readings sent at once: where the cow was taken (MOVED into barnName, or IN_PLACE). */
  separated?: { mode: 'MOVED' | 'IN_PLACE'; barnName: string | null } | null;
};

/** What the server makes of readings before they are sent (nothing is saved). */
export const triageReadings = (farmId: string, body: ReadingsBody) =>
  api<Triage>('/work-tasks/readings/triage', { method: 'POST', farmId, body });

export type PointLine = {
  id: string;
  kind: string;
  points: number;
  reason: string;
  workTaskId: string;
  taskTitle: string;
  cattleCode: string | null;
  day: string;
  at: string;
  reversesId?: string | null;
  dueAt?: string | null;
  handedInAt?: string | null;
  taskStatus?: string | null;
  taskDescription?: string | null;
};

export type MemberPoints = {
  membershipId: string;
  name: string;
  total: number;
  lines: PointLine[];
};

/** My points this month (yyyy-MM); a worker only ever sees their own. */
export const workerPoints = (farmId: string, month: string) =>
  api<MemberPoints[]>('/worker-points', { farmId, query: { month } });

/** Hands the readings in as the worker's own work; the answer is its spec. */
export const sendReadings = (farmId: string, body: ReadingsBody, key: string) =>
  api<{ workTaskId: string }>('/work-tasks/readings', {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

export const taskReadings = (farmId: string, taskId: string) =>
  api<Readings>(`/work-tasks/${taskId}/readings`, { farmId });

/** A photo of one side of the cow, sent before its readings (they carry its id); kept a day, else let go. */
export async function uploadSidePhoto(
  farmId: string,
  cattleId: string,
  side: string,
  photo: { uri: string },
  key: string,
) {
  const form = new FormData();
  if (Platform.OS === 'web') {
    form.append('image', await (await fetch(photo.uri)).blob(), 'side.jpg');
  } else {
    form.append('image', new File(photo.uri), 'side.jpg');
  }
  form.append('cattleId', cattleId);
  form.append('angle', side);
  return api<{ id: string; cattleId: string; angle: string; takenAt: string }>(
    '/work-tasks/readings/side-photos',
    {
      method: 'POST',
      farmId,
      form,
      headers: { 'Idempotency-Key': key },
    },
  );
}

/** A side photo taken again before the readings are sent: the one before goes. */
export const dropSidePhoto = (farmId: string, id: string) =>
  api<null>(`/work-tasks/readings/side-photos/${id}`, { method: 'DELETE', farmId });
