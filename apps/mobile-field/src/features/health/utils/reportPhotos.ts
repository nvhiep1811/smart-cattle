import * as Crypto from 'expo-crypto';
import { bindReportPhotos } from '@/api/health.api';
import { createUpload, getAttachment, putContent } from '@/api/support.api';
import type { Photo } from '@/features/scan';
import { compressPhoto } from '@/utils/compressPhoto';
import { EVIDENCE_PHOTO_PRESET, needsEvidenceCompression } from '@/utils/photoCompression';

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** One photo of a sent report: an intent for the report, the JPEG bytes, then polling until the scan marks it READY. */
async function upload(farmId: string, recordId: string, photo: Photo): Promise<string> {
  const jpeg = needsEvidenceCompression(photo, EVIDENCE_PHOTO_PRESET.maxEdge)
    ? await compressPhoto(photo, EVIDENCE_PHOTO_PRESET)
    : photo;
  const bytes = await (await fetch(jpeg.uri)).arrayBuffer();
  const meta = await createUpload(
    farmId,
    {
      purpose: 'HEALTH_RECORD_EVIDENCE',
      parentId: recordId,
      fileName: `bao-${Date.now()}.jpg`,
      declaredMediaType: 'image/jpeg',
      expectedBytes: bytes.byteLength,
    },
    Crypto.randomUUID(),
  );
  if (!meta.uploadPath || !meta.statusPath) throw new Error('Upload path missing');
  await putContent(farmId, meta.uploadPath, bytes, 'image/jpeg');
  for (let attempt = 0, delay = 800; attempt < 16; attempt++, delay = Math.min(delay * 1.6, 5000)) {
    const status = await getAttachment(farmId, meta.statusPath);
    if (status.state === 'READY' || status.state === 'BOUND') return meta.id;
    if (status.state === 'REJECTED' || status.state === 'DELETED')
      throw new Error('Photo rejected');
    await wait(delay);
  }
  throw new Error('Photo scan timed out');
}

/**
 * Uploads the report's photos and binds them, five at a time. Returns how many went up. Each photo waits for the
 * server's virus scan, so `onProgress` reports how many are through.
 */
export async function sendReportPhotos(
  farmId: string,
  recordId: string,
  photos: Photo[],
  onProgress?: (done: number) => void,
): Promise<number> {
  const ids: string[] = [];
  for (const p of photos) {
    onProgress?.(ids.length);
    ids.push(await upload(farmId, recordId, p));
  }
  onProgress?.(ids.length);
  for (let i = 0; i < ids.length; i += 5)
    await bindReportPhotos(farmId, recordId, ids.slice(i, i + 5));
  return ids.length;
}
