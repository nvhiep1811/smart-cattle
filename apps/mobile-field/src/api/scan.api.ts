import * as Crypto from 'expo-crypto';
import { File } from 'expo-file-system';
import { Platform } from 'react-native';
import { api } from './client';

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

export function scanKey(): string {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}:${Crypto.randomUUID()}`;
}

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

export const saveDiagnosis = (farmId: string, previewId: string) =>
  api<{ id: string }>(`/diagnoses/${previewId}/save`, { method: 'POST', farmId });
