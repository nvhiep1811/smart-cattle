import { File } from 'expo-file-system';
import { Platform } from 'react-native';
import { API_URL } from '@/config';
import { api } from './client';
import { ApiError } from './errors';
import type { Signal, Triage } from './readings.api';

/**
 * One skin photo of a cow, of its set of five: an AI scan (the image's label, not a diagnosis, the model's confidence in
 * it 0–100, and its reasons) or a plain photo kept as taken (label, confidence and needsReview null).
 */
export interface IntakeScan {
  id: string;
  kind: 'AI' | 'PHOTO';
  label: 'LSD' | 'HEALTHY' | null;
  confidence: number | null;
  needsReview: boolean | null;
  reasons: string[];
  takenAt: string;
  /** The side a plain photo shows; for an AI close-up, the side photo it is pinned on and where (V200). */
  angle?: 'LEFT' | 'FRONT' | 'RIGHT' | 'REAR' | null;
  side?: 'LEFT' | 'FRONT' | 'RIGHT' | 'REAR' | null;
  pinX?: number | null;
  pinY?: number | null;
}

/**
 * One cow of an intake: its tag and what was recorded for it. A cow the owner left to arrive with its own tag (tagOpen)
 * gets its tag here: the number read off it (ON_COW), or a free stock tag when it has none (STOCK); null until then.
 */
export interface IntakeLine {
  position: number;
  earTagCode: string | null;
  tagSource: 'STOCK' | 'ON_COW';
  tagOpen: boolean;
  weightKg: number | null;
  temperature: number | null;
  healthy: boolean | null;
  signs: string[];
  otherSigns: string[];
  barnId: string | null;
  barnName: string | null;
  isolation: boolean;
  recordedAt: string | null;
  recordedByName: string | null;
  cattleId: string | null;
  scans: IntakeScan[];
  /** The signs of illness the server sees in the cow (V199): its condition when no sign is ticked; no Khoẻ with any. */
  signals: Signal[];
}

/** A barn a cow may go into: the order's, or an isolation barn. */
export interface IntakeBarn {
  id: string;
  name: string;
  isolation: boolean;
  free: number;
}

export interface IntakeOrder {
  id: string;
  workTaskId: string;
  breed: string;
  barnId: string | null;
  barnName: string | null;
  lotName: string | null;
  newLotName: string | null;
  source: string | null;
  barns: IntakeBarn[];
  lines: IntakeLine[];
}

/** What is recorded for one cow; barnId omitted puts it into the order's barn. */
export interface LineRecord {
  weightKg: number;
  temperature: number;
  healthy: boolean;
  signs: string[];
  otherSigns: string[];
  barnId?: string | null;
}

export const getIntake = (farmId: string, taskId: string) =>
  api<IntakeOrder>(`/work-tasks/${taskId}/intake`, { farmId });

export const recordIntakeLine = (
  farmId: string,
  taskId: string,
  position: number,
  body: LineRecord,
) =>
  api<IntakeLine>(`/work-tasks/${taskId}/intake/lines/${position}`, {
    method: 'PUT',
    farmId,
    body,
  });

export async function scanIntakeCow(
  farmId: string,
  taskId: string,
  position: number,
  photo: { uri: string },
  key: string,
): Promise<IntakeScan> {
  const form = new FormData();
  if (Platform.OS === 'web') {
    form.append('image', await (await fetch(photo.uri)).blob(), 'skin.jpg');
  } else {
    form.append('image', new File(photo.uri), 'skin.jpg');
  }
  return api<IntakeScan>(`/work-tasks/${taskId}/intake/lines/${position}/scans`, {
    method: 'POST',
    farmId,
    form,
    headers: { 'Idempotency-Key': key },
  });
}

/** Where on the cow a close-up the AI suspects was taken: a side photographed, a spot on it (x, y from 0 to 1). */
export const placeIntakeCloseUp = (
  farmId: string,
  taskId: string,
  position: number,
  scanId: string,
  at: { side: string; pin: { x: number; y: number } },
) =>
  api<IntakeScan>(`/work-tasks/${taskId}/intake/lines/${position}/scans/${scanId}/place`, {
    method: 'PUT',
    farmId,
    body: { side: at.side, pinX: at.pin.x, pinY: at.pin.y },
  });

/** A plain photo of one side of the whole cow (not scanned, not metered), once a side. */
export async function photographIntakeCow(
  farmId: string,
  taskId: string,
  position: number,
  photo: { uri: string },
  angle: string,
  key: string,
): Promise<IntakeScan> {
  const form = new FormData();
  if (Platform.OS === 'web') {
    form.append('image', await (await fetch(photo.uri)).blob(), 'skin.jpg');
  } else {
    form.append('image', new File(photo.uri), 'skin.jpg');
  }
  form.append('angle', angle);
  return api<IntakeScan>(`/work-tasks/${taskId}/intake/lines/${position}/photos`, {
    method: 'POST',
    farmId,
    form,
    headers: { 'Idempotency-Key': key },
  });
}

/** How a cow came in by an intake: what was recorded and its skin photos (AI scans and plain ones). */
export interface CattleIntake {
  cattleId: string;
  workTaskId: string;
  weightKg: number | null;
  temperature: number | null;
  healthy: boolean | null;
  recordedAt: string | null;
  recordedByName: string | null;
  scans: IntakeScan[];
}

/** The cow's intake, or null when it came in another way (typed in, or before intakes). */
export const getCattleIntake = async (farmId: string, cattleId: string) => {
  try {
    return await api<CattleIntake>(`/cattle/${cattleId}/intake-record`, { farmId });
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) return null;
    throw e;
  }
};

/** The tag of a cow left to arrive with its own: the number read off it, or a free stock tag. */
export const setIntakeTag = (
  farmId: string,
  taskId: string,
  position: number,
  body: { source: 'ON_COW' | 'STOCK'; code: string },
) =>
  api<IntakeLine>(`/work-tasks/${taskId}/intake/lines/${position}/tag`, {
    method: 'PUT',
    farmId,
    body,
  });

/** The farm's free ear tags, in code order: the one to give a cow that came without a tag. */
export const freeEarTags = async (farmId: string) =>
  (
    await api<{ items: { id: string; code: string }[] }>('/ear-tags', {
      farmId,
      query: { status: 'FREE' },
    })
  ).items.map((t) => t.code);

/** What the cow being typed shows, judged by the server with its AI scans (POST …/lines/{position}/triage). */
export interface IntakeTriageBody {
  temperature: number | null;
  signs: string[];
  otherSigns: string[];
}

export const triageIntakeCow = (
  farmId: string,
  taskId: string,
  position: number,
  body: IntakeTriageBody,
) =>
  api<Triage>(`/work-tasks/${taskId}/intake/lines/${position}/triage`, {
    method: 'POST',
    farmId,
    body,
  });

export const removeIntakeScan = (
  farmId: string,
  taskId: string,
  position: number,
  scanId: string,
) =>
  api<null>(`/work-tasks/${taskId}/intake/lines/${position}/scans/${scanId}`, {
    method: 'DELETE',
    farmId,
  });

/** The scan's photo, read with the person's token. */
export const intakeScanImageUrl = (scanId: string, edge?: 160 | 480) =>
  `${API_URL}/intake-scans/${scanId}/image${edge ? `?w=${edge}` : ''}`;

/** A purchase paper of an intake (tủ hồ sơ của lô): its kind, its pages in order; the lot's once the intake is accepted. */
export type PaperKind = 'INVOICE' | 'CONTRACT' | 'QUARANTINE' | 'OTHER';
export interface IntakePaper {
  id: string;
  name: string;
  kind: PaperKind;
  intakeTaskId: string;
  lotId: string | null;
  createdBy: string;
  createdAt: string;
  pages: { attachmentId: string; position: number; downloadPath: string }[];
}

export const getIntakePapers = (farmId: string, taskId: string) =>
  api<IntakePaper[]>(`/work-tasks/${taskId}/intake/documents`, { farmId });

export const keepIntakePaper = (
  farmId: string,
  taskId: string,
  body: { name: string; kind: PaperKind; attachmentIds: string[] },
  key: string,
) =>
  api<IntakePaper>(`/work-tasks/${taskId}/intake/documents`, {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

/** A paper set aside while the intake is open (kept for the record, out of the list). */
export const setAsideIntakePaper = (farmId: string, taskId: string, paperId: string) =>
  api<IntakePaper[]>(`/work-tasks/${taskId}/intake/documents/${paperId}`, {
    method: 'DELETE',
    farmId,
  });

/** A page of a paper kept, read with the person's token. */
export const paperPageUrl = (downloadPath: string) =>
  `${API_URL}${downloadPath.replace(/^\/api\/v\d+/, '')}`;
