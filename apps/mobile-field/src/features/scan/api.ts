import * as Crypto from 'expo-crypto';
import { File } from 'expo-file-system';
import { Platform } from 'react-native';
import { api } from '@/api/http';
import { localStore } from '@/sync/localStore';

export type Cow = {
  id: string;
  code: string;
  breed: string | null;
  status: 'ACTIVE' | string;
  barnId: string | null;
};

type Page<T> = { items: T[]; page: { totalElements: number } };

export type VisionResult = {
  predictedLabel: 'LSD' | 'HEALTHY';
  confidence: number;
  modelVersion: string;
  diseaseName: string;
  description: string;
  isHealthy: boolean;
  processingTimeMs: number;
  disclaimer: string;
};

export type Preview = {
  id: string;
  cattleId: string;
  result: VisionResult;
  expiresAt: string;
  canSave: boolean;
};

export type Photo = { uri: string; width: number; height: number };

/**
 * Active cattle the worker can scan, newest first; `search` matches the ear tag.
 * Seamlessly falls back to local offline cache if network is unreachable in the pasture.
 */
export const listCattle = async (farmId: string, search?: string): Promise<Cow[]> => {
  try {
    const res = await api<Page<Cow>>('/cattle', {
      farmId,
      query: { status: 'ACTIVE', size: 50, search: search?.trim() || undefined },
    });
    return res.items;
  } catch (err) {
    const cached = localStore.listCattle(search);
    if (cached.length > 0) {
      return cached as Cow[];
    }
    throw err;
  }
};

/** The server keys a preview per month: "2026-10:<uuid>", so a retried upload never runs twice. */
export function scanKey(): string {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}:${Crypto.randomUUID()}`;
}

/** Sends the photo to the skin model through core; nothing is stored until `saveDiagnosis`. */
export async function previewDiagnosis(
  farmId: string,
  cattleId: string,
  photo: Photo,
  key: string,
): Promise<Preview> {
  const form = new FormData();
  if (Platform.OS === 'web') {
    form.append('image', await (await fetch(photo.uri)).blob(), 'scan.jpg');
  } else {
    // Expo's fetch (the global fetch since SDK 57) reads a file-system File, not React Native's
    // `{ uri, name, type }` descriptor, which fails before the request leaves the phone.
    form.append('image', new File(photo.uri), 'scan.jpg');
  }
  return api<Preview>('/diagnoses/preview', {
    method: 'POST',
    farmId,
    query: { cattleId },
    form,
    headers: { 'Idempotency-Key': key },
  });
}

/** Keeps the scan in the cow's health record (and its photo in farm storage). */
export const saveDiagnosis = (farmId: string, previewId: string) =>
  api<{ id: string }>(`/diagnoses/${previewId}/save`, { method: 'POST', farmId });
